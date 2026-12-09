using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;

namespace WiFiShare.Core.Http;

public sealed class HttpError : Exception
{
    public int Status { get; }
    public string Code { get; }
    public HttpError(int status, string code, string message) : base(message) { Status = status; Code = code; }
}

/// <summary>
/// Servidor HTTP/1.1 mínimo sobre TcpListener (no requiere permisos de administrador ni reservas
/// de URL como HttpListener). Keep-alive, Content-Length o chunked, cuerpos en streaming.
/// </summary>
public sealed class HttpServer
{
    public delegate void Handler(HttpRequest req, HttpResponse res);
    private readonly Handler _handler;
    private TcpListener? _listener;
    private volatile bool _running;
    private readonly HashSet<TcpClient> _open = new();
    public int Port { get; private set; }

    public HttpServer(Handler handler) => _handler = handler;

    public int Start(int preferred, int max)
    {
        Exception? last = null;
        for (int p = preferred; p <= max; p++)
        {
            try
            {
                var l = new TcpListener(IPAddress.Any, p);
                l.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ExclusiveAddressUse, false);
                l.Start(64);
                _listener = l; Port = p; break;
            }
            catch (Exception e) { last = e; }
        }
        if (_listener == null) throw last ?? new IOException("sin puerto libre");
        _running = true;
        new Thread(AcceptLoop) { IsBackground = true, Name = "ws-http-accept" }.Start();
        Log.I("HttpServer", "escuchando en el puerto " + Port);
        return Port;
    }

    public void Stop()
    {
        _running = false;
        try { _listener?.Stop(); } catch { }
        lock (_open) { foreach (var c in _open) try { c.Close(); } catch { } _open.Clear(); }
    }

    private void AcceptLoop()
    {
        while (_running)
        {
            try
            {
                var c = _listener!.AcceptTcpClient();
                var ep = (IPEndPoint)c.Client.RemoteEndPoint!;
                if (!Protocol.IsLocalAddress(ep.Address)) { Log.W("HttpServer", "rechazada " + ep.Address); c.Close(); continue; }
                ThreadPool.UnsafeQueueUserWorkItem(_ => Serve(c, ep.Address), null);
            }
            catch (Exception e) { if (_running) Log.W("HttpServer", "accept: " + e.Message); }
        }
    }

    private void Serve(TcpClient c, IPAddress remote)
    {
        lock (_open) _open.Add(c);
        try
        {
            c.NoDelay = true;
            c.ReceiveTimeout = Protocol.SocketTimeoutMs;
            c.SendTimeout = Protocol.SocketTimeoutMs;
            var ns = c.GetStream();
            var input = new BufferedStream(ns, 64 * 1024);
            var output = new BufferedStream(ns, 64 * 1024);
            while (_running)
            {
                var req = HttpRequest.Parse(input, remote.IsIPv4MappedToIPv6 ? remote.MapToIPv4() : remote);
                if (req == null) break;
                var res = new HttpResponse(output, req);
                bool keepAlive = req.KeepAlive;
                try
                {
                    if (string.Equals(req.Header("expect"), "100-continue", StringComparison.OrdinalIgnoreCase))
                    {
                        output.Write(Encoding.ASCII.GetBytes("HTTP/1.1 100 Continue\r\n\r\n"));
                        output.Flush();
                    }
                    _handler(req, res);
                }
                catch (HttpError e)
                {
                    if (!res.Committed) res.Error(e.Status, e.Code, e.Message); else keepAlive = false;
                }
                catch (IOException) { break; }
                catch (SocketException) { break; }
                catch (Exception e)
                {
                    Log.E("HttpServer", req.Method + " " + req.Path, e);
                    if (!res.Committed) res.Error(500, "internal", e.Message); else keepAlive = false;
                }
                if (!res.Committed) res.Error(404, "not_found", "ruta desconocida");
                output.Flush();
                if (!keepAlive || res.CloseAfter || !req.Body.Drain(1024 * 1024)) break;
            }
        }
        catch (Exception) { }
        finally
        {
            lock (_open) _open.Remove(c);
            try { c.Close(); } catch { }
        }
    }
}

public sealed class HttpRequest
{
    public string Method = "", Path = "", RawTarget = "", Version = "";
    public readonly Dictionary<string, string> Headers = new(StringComparer.OrdinalIgnoreCase);
    public readonly Dictionary<string, string> Query = new();
    public IPAddress Remote = IPAddress.None;
    public RequestBody Body = RequestBody.Empty;
    public string? AuthedDevice, AuthNonce;

    public string? Header(string n) => Headers.TryGetValue(n, out var v) ? v : null;
    public string? Q(string k) => Query.TryGetValue(k, out var v) ? v : null;

    public bool KeepAlive
    {
        get
        {
            var c = Header("connection");
            if (Version == "HTTP/1.0") return string.Equals(c, "keep-alive", StringComparison.OrdinalIgnoreCase);
            return !string.Equals(c, "close", StringComparison.OrdinalIgnoreCase);
        }
    }

    public byte[] ReadBody(int max)
    {
        using var ms = new MemoryStream();
        var buf = new byte[8192];
        int n;
        while ((n = Body.Read(buf, 0, buf.Length)) > 0)
        {
            ms.Write(buf, 0, n);
            if (ms.Length > max) throw new HttpError(413, "too_large", "cuerpo demasiado grande");
        }
        return ms.ToArray();
    }

    public JsonObject ReadJson(int max = Protocol.MaxJson)
    {
        try { return JsonNode.Parse(ReadBody(max))!.AsObject(); }
        catch (HttpError) { throw; }
        catch (Exception) { throw new HttpError(400, "bad_json", "JSON inválido"); }
    }

    internal static string? ReadLine(Stream s, int max)
    {
        var sb = new StringBuilder();
        var bytes = new List<byte>(128);
        int c;
        while ((c = s.ReadByte()) >= 0)
        {
            if (c == '\n') break;
            if (c != '\r') bytes.Add((byte)c);
            if (bytes.Count > max) throw new IOException("línea demasiado larga");
        }
        if (c < 0 && bytes.Count == 0) return null;
        return Encoding.UTF8.GetString(bytes.ToArray());
    }

    internal static HttpRequest? Parse(Stream s, IPAddress remote)
    {
        string? line = ReadLine(s, 8192);
        while (line != null && line.Length == 0) line = ReadLine(s, 8192);
        if (line == null) return null;
        var parts = line.Split(' ');
        if (parts.Length != 3) throw new IOException("línea de petición inválida");
        var r = new HttpRequest { Method = parts[0].ToUpperInvariant(), RawTarget = parts[1], Version = parts[2], Remote = remote };
        int total = 0;
        while (true)
        {
            var h = ReadLine(s, 8192) ?? throw new EndOfStreamException();
            if (h.Length == 0) break;
            total += h.Length;
            if (total > 16 * 1024) throw new IOException("cabeceras demasiado grandes");
            int c = h.IndexOf(':');
            if (c <= 0) continue;
            r.Headers[h[..c].Trim()] = h[(c + 1)..].Trim();
        }
        int qm = r.RawTarget.IndexOf('?');
        r.Path = Uri.UnescapeDataString(qm < 0 ? r.RawTarget : r.RawTarget[..qm]);
        if (qm >= 0)
            foreach (var kv in r.RawTarget[(qm + 1)..].Split('&'))
            {
                if (kv.Length == 0) continue;
                int e = kv.IndexOf('=');
                if (e < 0) r.Query[Uri.UnescapeDataString(kv)] = "";
                else r.Query[Uri.UnescapeDataString(kv[..e])] = Uri.UnescapeDataString(kv[(e + 1)..].Replace('+', ' '));
            }
        var te = r.Header("transfer-encoding");
        if (te != null && te.Contains("chunked", StringComparison.OrdinalIgnoreCase)) r.Body = new RequestBody(new ChunkedReadStream(s), -1);
        else
        {
            long len = 0;
            var cl = r.Header("content-length");
            if (cl != null && (!long.TryParse(cl, out len) || len < 0)) throw new IOException("content-length inválido");
            r.Body = new RequestBody(s, len);
        }
        return r;
    }
}

/// <summary>Cuerpo limitado a su longitud (o decodificado de chunked).</summary>
public sealed class RequestBody : Stream
{
    public static readonly RequestBody Empty = new(Stream.Null, 0);
    private readonly Stream _in;
    private long _remaining;
    private bool _eof;

    public RequestBody(Stream input, long length) { _in = input; _remaining = length; _eof = length == 0; }
    public static RequestBody Of(byte[] data) => new(new MemoryStream(data), data.Length);

    public override int Read(byte[] buffer, int offset, int count)
    {
        if (_eof || count == 0) return _eof ? 0 : 0;
        if (_remaining >= 0) count = (int)Math.Min(count, _remaining);
        int n = _in.Read(buffer, offset, count);
        if (n <= 0)
        {
            if (_remaining > 0) throw new EndOfStreamException("cuerpo truncado");
            _eof = true; return 0;
        }
        if (_remaining >= 0) { _remaining -= n; if (_remaining == 0) _eof = true; }
        return n;
    }

    internal bool Drain(long max)
    {
        try
        {
            var buf = new byte[8192]; long total = 0; int n;
            while (!_eof && (n = Read(buf, 0, buf.Length)) > 0) { total += n; if (total > max) return false; }
            return true;
        }
        catch { return false; }
    }

    public override bool CanRead => true;
    public override bool CanSeek => false;
    public override bool CanWrite => false;
    public override long Length => throw new NotSupportedException();
    public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
    public override void Flush() { }
    public override long Seek(long o, SeekOrigin s) => throw new NotSupportedException();
    public override void SetLength(long v) => throw new NotSupportedException();
    public override void Write(byte[] b, int o, int c) => throw new NotSupportedException();
}

internal sealed class ChunkedReadStream : Stream
{
    private readonly Stream _in;
    private long _left;
    private bool _done;
    public ChunkedReadStream(Stream s) => _in = s;

    public override int Read(byte[] buffer, int offset, int count)
    {
        if (_done) return 0;
        if (_left == 0)
        {
            var line = HttpRequest.ReadLine(_in, 1024) ?? throw new EndOfStreamException("chunk truncado");
            int semi = line.IndexOf(';');
            var hex = (semi >= 0 ? line[..semi] : line).Trim();
            if (!long.TryParse(hex, System.Globalization.NumberStyles.HexNumber, null, out _left)) throw new IOException("chunk inválido");
            if (_left == 0)
            {
                string? t;
                do { t = HttpRequest.ReadLine(_in, 8192); } while (!string.IsNullOrEmpty(t));
                _done = true; return 0;
            }
        }
        int n = _in.Read(buffer, offset, (int)Math.Min(count, _left));
        if (n <= 0) throw new EndOfStreamException("chunk truncado");
        _left -= n;
        if (_left == 0) HttpRequest.ReadLine(_in, 16);
        return n;
    }

    public override bool CanRead => true;
    public override bool CanSeek => false;
    public override bool CanWrite => false;
    public override long Length => throw new NotSupportedException();
    public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
    public override void Flush() { }
    public override long Seek(long o, SeekOrigin s) => throw new NotSupportedException();
    public override void SetLength(long v) => throw new NotSupportedException();
    public override void Write(byte[] b, int o, int c) => throw new NotSupportedException();
}

public sealed class HttpResponse
{
    private readonly Stream _out;
    private readonly HttpRequest _req;
    private readonly Dictionary<string, string> _headers = new();
    public bool Committed { get; private set; }
    public bool CloseAfter { get; private set; }
    /// <summary>Firmante de respuestas JSON para peticiones autenticadas.</summary>
    public Func<int, byte[], string>? Signer;

    internal HttpResponse(Stream output, HttpRequest req) { _out = output; _req = req; }

    public HttpResponse Header(string k, string v) { _headers[k] = v; return this; }
    public void CloseConnection() => CloseAfter = true;

    public void Json(int status, JsonNode body)
    {
        var b = Encoding.UTF8.GetBytes(body.ToJsonString());
        if (Signer != null) _headers[Protocol.HSig] = Signer(status, b);
        Bytes(status, "application/json; charset=utf-8", b);
    }

    public void Error(int status, string code, string message) =>
        Json(status, new JsonObject { ["error"] = code, ["message"] = message });

    public void Bytes(int status, string contentType, byte[] body)
    {
        WriteHead(status, contentType, body.Length);
        if (_req.Method != "HEAD") _out.Write(body);
        _out.Flush();
    }

    public void Stream(int status, string contentType, long length, Stream? input)
    {
        WriteHead(status, contentType, length);
        if (_req.Method != "HEAD" && input != null)
        {
            var buf = new byte[64 * 1024];
            long left = length;
            while (left > 0)
            {
                int n = input.Read(buf, 0, (int)Math.Min(buf.Length, left));
                if (n <= 0) { CloseAfter = true; break; }
                _out.Write(buf, 0, n);
                left -= n;
            }
        }
        _out.Flush();
    }

    private void WriteHead(int status, string contentType, long length)
    {
        if (Committed) throw new InvalidOperationException("respuesta ya enviada");
        Committed = true;
        var sb = new StringBuilder(256);
        sb.Append("HTTP/1.1 ").Append(status).Append(' ').Append(Reason(status)).Append("\r\n");
        sb.Append("Content-Type: ").Append(contentType).Append("\r\n");
        sb.Append("Content-Length: ").Append(length).Append("\r\n");
        sb.Append("Server: WiFiShare\r\n");
        if (CloseAfter || !_req.KeepAlive) sb.Append("Connection: close\r\n");
        foreach (var h in _headers) sb.Append(h.Key).Append(": ").Append(h.Value).Append("\r\n");
        sb.Append("\r\n");
        _out.Write(Encoding.UTF8.GetBytes(sb.ToString()));
    }

    private static string Reason(int s) => s switch
    {
        200 => "OK", 206 => "Partial Content", 400 => "Bad Request", 401 => "Unauthorized", 403 => "Forbidden",
        404 => "Not Found", 409 => "Conflict", 410 => "Gone", 413 => "Payload Too Large", 416 => "Range Not Satisfiable",
        429 => "Too Many Requests", 503 => "Service Unavailable", _ => s < 400 ? "OK" : "Error",
    };
}
