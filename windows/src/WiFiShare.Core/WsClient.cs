using System.Net;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json.Nodes;

namespace WiFiShare.Core;

public sealed class ApiResult
{
    public int Status { get; init; }
    public JsonObject Json { get; init; } = new();
    public bool Ok => Status >= 200 && Status < 300;
    public string ErrorCode => (string?)Json["error"] ?? "http_" + Status;
    public string ErrorMessage => (string?)Json["message"] ?? ErrorCode;
}

public sealed class ApiException : IOException
{
    public int Status { get; }
    public string Code { get; }
    public ApiException(ApiResult r) : base(r.ErrorMessage) { Status = r.Status; Code = r.ErrorCode; }
}

/// <summary>Cliente del protocolo: peticiones abiertas, firmadas (HMAC) y subidas en streaming.</summary>
public sealed class WsClient
{
    private readonly Identity _me;
    private static readonly HttpClient Http = new(new SocketsHttpHandler
    {
        UseProxy = false,
        ConnectTimeout = TimeSpan.FromSeconds(6),
        PooledConnectionIdleTimeout = TimeSpan.FromSeconds(30),
        AutomaticDecompression = DecompressionMethods.None,
        AllowAutoRedirect = false,
    }) { Timeout = Timeout.InfiniteTimeSpan };

    public WsClient(Identity me) => _me = me;

    public static string BaseUrl(string host, int port)
    {
        if (host.Contains(':') && !host.StartsWith('[')) host = "[" + host + "]";
        return $"http://{host}:{port}";
    }

    private static async Task<ApiResult> ToResult(HttpResponseMessage resp, byte[] body)
    {
        await Task.CompletedTask;
        JsonObject json;
        try { json = body.Length == 0 ? new JsonObject() : JsonNode.Parse(body)!.AsObject(); }
        catch { throw new IOException("respuesta JSON inválida"); }
        return new ApiResult { Status = (int)resp.StatusCode, Json = json };
    }

    // ---------------- sin firma ----------------

    public static async Task<JsonObject> InfoAsync(string host, int port)
    {
        var r = await PlainAsync(host, port, HttpMethod.Get, "/api/v1/info", null);
        if (!r.Ok) throw new ApiException(r);
        return r.Json;
    }

    public static async Task<ApiResult> PlainAsync(string host, int port, HttpMethod method, string path, JsonObject? body, int timeoutMs = 15000)
    {
        using var cts = new CancellationTokenSource(timeoutMs);
        using var req = new HttpRequestMessage(method, BaseUrl(host, port) + path);
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        if (body != null) req.Content = new ByteArrayContent(Encoding.UTF8.GetBytes(body.ToJsonString()))
            { Headers = { ContentType = new MediaTypeHeaderValue("application/json") { CharSet = "utf-8" } } };
        try
        {
            using var resp = await Http.SendAsync(req, cts.Token);
            var b = await resp.Content.ReadAsByteArrayAsync(cts.Token);
            return await ToResult(resp, b);
        }
        catch (OperationCanceledException) { throw new IOException("tiempo de espera agotado"); }
        catch (HttpRequestException e) { throw new IOException(e.Message, e); }
    }

    // ---------------- firmadas ----------------

    private string Sign(HttpRequestMessage req, Peer peer, string method, string pathAndQuery, string bodyHash)
    {
        var time = Protocol.NowMs().ToString();
        var nonce = Codec.B64Url(WsCrypto.Random(16));
        var sig = Codec.B64(WsCrypto.Hmac(peer.AuthKey, Codec.Utf8(Protocol.RequestCanonical(method, pathAndQuery, time, nonce, bodyHash))));
        req.Headers.TryAddWithoutValidation(Protocol.HDevice, _me.DeviceId);
        req.Headers.TryAddWithoutValidation(Protocol.HTime, time);
        req.Headers.TryAddWithoutValidation(Protocol.HNonce, nonce);
        req.Headers.TryAddWithoutValidation(Protocol.HSig, sig);
        return nonce;
    }

    private static string HostOf(Peer p) => p.Host ?? throw new IOException("Dispositivo no disponible en la red");

    private static void VerifyResponse(Peer peer, HttpResponseMessage resp, string nonce, byte[] body)
    {
        int st = (int)resp.StatusCode;
        if (st < 200 || st >= 300) return;
        if (!resp.Headers.TryGetValues(Protocol.HSig, out var vals)) throw new IOException("respuesta sin firma");
        var expected = WsCrypto.Hmac(peer.AuthKey, Codec.Utf8(Protocol.ResponseCanonical(nonce, st, WsCrypto.Sha256Hex(body))));
        byte[] got;
        try { got = Codec.UnB64(vals.First()); } catch { got = Array.Empty<byte>(); }
        if (!WsCrypto.Equal(expected, got)) throw new IOException("firma de respuesta inválida");
    }

    public async Task<ApiResult> SignedAsync(Peer peer, HttpMethod method, string pathAndQuery, JsonObject? body, int timeoutMs = 20000)
    {
        var b = body == null ? Array.Empty<byte>() : Encoding.UTF8.GetBytes(body.ToJsonString());
        using var cts = new CancellationTokenSource(timeoutMs);
        using var req = new HttpRequestMessage(method, BaseUrl(HostOf(peer), peer.Port) + pathAndQuery);
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        var nonce = Sign(req, peer, method.Method, pathAndQuery, WsCrypto.Sha256Hex(b));
        if (body != null) req.Content = new ByteArrayContent(b)
            { Headers = { ContentType = new MediaTypeHeaderValue("application/json") { CharSet = "utf-8" } } };
        try
        {
            using var resp = await Http.SendAsync(req, cts.Token);
            var rb = await resp.Content.ReadAsByteArrayAsync(cts.Token);
            VerifyResponse(peer, resp, nonce, rb);
            return await ToResult(resp, rb);
        }
        catch (OperationCanceledException) { throw new IOException("tiempo de espera agotado"); }
        catch (HttpRequestException e) { throw new IOException(e.Message, e); }
    }

    public async Task<JsonObject> SignedOkAsync(Peer peer, HttpMethod method, string path, JsonObject? body)
    {
        var r = await SignedAsync(peer, method, path, body);
        if (!r.Ok) throw new ApiException(r);
        return r.Json;
    }

    /// <summary>Contenido que escribe las tramas cifradas directamente en el socket (chunked).</summary>
    private sealed class StreamingContent : HttpContent
    {
        private readonly Func<Stream, Task> _writer;
        public StreamingContent(Func<Stream, Task> writer) { _writer = writer; Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream"); }
        protected override Task SerializeToStreamAsync(Stream stream, TransportContext? context) => _writer(stream);
        protected override bool TryComputeLength(out long length) { length = -1; return false; }
    }

    public async Task<ApiResult> PutStreamAsync(Peer peer, string pathAndQuery, string saltB64, int chunk, Func<Stream, Task> writer, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Put, BaseUrl(HostOf(peer), peer.Port) + pathAndQuery);
        var nonce = Sign(req, peer, "PUT", pathAndQuery, "STREAM");
        req.Headers.TryAddWithoutValidation(Protocol.HSalt, saltB64);
        req.Headers.TryAddWithoutValidation(Protocol.HChunk, chunk.ToString());
        req.Headers.TransferEncodingChunked = true;
        req.Content = new StreamingContent(writer);
        try
        {
            using var resp = await Http.SendAsync(req, HttpCompletionOption.ResponseContentRead, ct);
            var rb = await resp.Content.ReadAsByteArrayAsync(CancellationToken.None);
            VerifyResponse(peer, resp, nonce, rb);
            return await ToResult(resp, rb);
        }
        catch (HttpRequestException e) when (e.InnerException is OperationCanceledException oce) { throw oce; }
        catch (HttpRequestException e) { throw new IOException(e.Message, e); }
    }

    public async Task<byte[]> GetBytesAsync(Peer peer, string pathAndQuery, int max = 4 * 1024 * 1024)
    {
        using var cts = new CancellationTokenSource(20000);
        using var req = new HttpRequestMessage(HttpMethod.Get, BaseUrl(HostOf(peer), peer.Port) + pathAndQuery);
        Sign(req, peer, "GET", pathAndQuery, WsCrypto.Sha256Hex(Array.Empty<byte>()));
        try
        {
            using var resp = await Http.SendAsync(req, cts.Token);
            if ((int)resp.StatusCode != 200) throw new IOException("HTTP " + (int)resp.StatusCode);
            var b = await resp.Content.ReadAsByteArrayAsync(cts.Token);
            if (b.Length > max) throw new IOException("respuesta demasiado grande");
            return b;
        }
        catch (OperationCanceledException) { throw new IOException("tiempo de espera agotado"); }
        catch (HttpRequestException e) { throw new IOException(e.Message, e); }
    }

    /// <summary>URL de streaming con token HMAC para el reproductor del sistema.</summary>
    public string StreamUrl(Peer peer, string itemId, long validMs)
    {
        long exp = Protocol.NowMs() + Math.Min(validMs, Protocol.StreamTokenMaxMs);
        return BaseUrl(HostOf(peer), peer.Port) + "/api/v1/stream/" + Codec.UrlEncode(itemId)
               + $"?d={_me.DeviceId}&e={exp}&t={Protocol.StreamToken(peer.AuthKey, itemId, exp)}";
    }
}
