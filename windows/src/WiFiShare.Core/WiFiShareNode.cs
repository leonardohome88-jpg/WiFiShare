using System.Text.Json.Nodes;
using WiFiShare.Core.Discovery;
using WiFiShare.Core.Http;
using WiFiShare.Core.Library;
using WiFiShare.Core.Pairing;
using WiFiShare.Core.Transfer;

namespace WiFiShare.Core;

public sealed class NodeConfig
{
    public volatile string DeviceName = Environment.MachineName;
    public volatile string Platform = "windows";
    public volatile string Model = "";
    public volatile string AppVersion = "1.0.0";
    public volatile string? Password;
    public volatile bool AutoAcceptPaired;
    public volatile bool AcceptPairing = true;
    public volatile bool LibraryEnabled = true;
    public volatile int ChunkSize = Protocol.DefaultChunk;
    public volatile int MaxConcurrent = 2;
    public volatile int PreferredPort = Protocol.HttpPort;
    public volatile int DiscoveryPort = Protocol.DiscoveryPort;
}

/// <summary>Nodo WiFi Share (.NET): servidor, descubrimiento, vinculación, transferencias y biblioteca.</summary>
public sealed class WiFiShareNode : IPairingHost, ITransferHost
{
    public NodeConfig Config { get; }
    public Identity Identity { get; }
    public PeerStore Peers { get; }
    public WsClient Client { get; }
    public PairingManager Pairing { get; }
    public TransferManager Transfers { get; }
    public IReceiveStorage Storage { get; }
    public ILibrary? Library { get; set; }
    private readonly HttpServer _server;
    private DiscoveryService? _discovery;
    private readonly Dictionary<string, long> _nonces = new();
    private volatile bool _running;
    private Timer? _watchdog;

    public event Action? DevicesChanged;
    public event Action<PairingSession>? PairingChanged;
    public event Action<Peer>? Paired;
    public event Action<Transfer.Transfer>? IncomingOffer;
    public event Action<Transfer.Transfer>? TransferChanged;
    public event Action<Transfer.Transfer>? TransferFinished;

    public WiFiShareNode(string dataDir, NodeConfig config, IReceiveStorage storage, ILibrary? library)
    {
        Config = config;
        Storage = storage;
        Library = library;
        Directory.CreateDirectory(dataDir);
        Identity = Identity.LoadOrCreate(Path.Combine(dataDir, "identity.json"));
        Peers = new PeerStore(Path.Combine(dataDir, "peers.json"));
        Client = new WsClient(Identity);
        Pairing = new PairingManager(this);
        Transfers = new TransferManager(this, config.MaxConcurrent);
        _server = new HttpServer(Route);
    }

    public int Port => _server.Port;
    public bool Running => _running;

    public void Start()
    {
        if (_running) return;
        _server.Start(Config.PreferredPort, Config.PreferredPort + 9);
        _discovery = new DiscoveryService(Identity.DeviceId, () => new JsonObject
        {
            ["id"] = Identity.DeviceId, ["name"] = Config.DeviceName, ["platform"] = Config.Platform,
            ["port"] = _server.Port, ["fp"] = Identity.Fingerprint,
        }, Config.DiscoveryPort);
        _discovery.DevicesChanged += () =>
        {
            foreach (var d in _discovery.Devices()) Peers.Touch(d.DeviceId, d.Host, d.Port, null);
            DevicesChanged?.Invoke();
        };
        try { _discovery.Start(); }
        catch (Exception e) { Log.W("Node", "descubrimiento no disponible: " + e.Message + " (usa IP manual)"); }
        _running = true;
        _watchdog = new Timer(_ => { Transfers.Watchdog(); Pairing.Active(); }, null, 15000, 15000);
    }

    public void Stop()
    {
        _running = false;
        _watchdog?.Dispose();
        _discovery?.Stop();
        _server.Stop();
    }

    public List<DiscoveredDevice> Discovered() => _discovery?.Devices() ?? new();
    public void Scan() => _discovery?.Scan();

    // --------------------------------------------------------- API de alto nivel

    public Transfer.Transfer SendFiles(string peerId, IList<ISendSource> sources)
    {
        var p = Peers.Get(peerId) ?? throw new ArgumentException("dispositivo no vinculado");
        return Transfers.Send(p, sources);
    }

    public async Task<bool> PingAsync(string peerId)
    {
        var p = Peers.Get(peerId);
        if (p == null) return false;
        try
        {
            var o = await Client.SignedOkAsync(p, HttpMethod.Post, "/api/v1/ping", new JsonObject());
            if (o["name"] != null && p.Host != null) Peers.Touch(p.DeviceId, p.Host, p.Port, (string?)o["name"]);
            return true;
        }
        catch { return false; }
    }

    public async Task UnpairAsync(string peerId, bool block)
    {
        var p = Peers.Get(peerId);
        if (p != null) try { await Client.SignedAsync(p, HttpMethod.Post, "/api/v1/unpair", new JsonObject(), 5000); } catch { }
        if (block) Peers.Block(peerId, p?.Name ?? peerId); else Peers.Remove(peerId);
        DevicesChanged?.Invoke();
    }

    public async Task<List<MediaItem>> RemoteLibraryAsync(string peerId, string kind)
    {
        var p = Peers.Get(peerId) ?? throw new ArgumentException("dispositivo no vinculado");
        var output = new List<MediaItem>();
        int offset = 0;
        while (true)
        {
            var o = await Client.SignedOkAsync(p, HttpMethod.Get, $"/api/v1/library?kind={kind}&offset={offset}&limit=500", null);
            var arr = o["items"]?.AsArray();
            if (arr == null || arr.Count == 0) break;
            foreach (var n in arr) output.Add(MediaItem.FromJson(n!.AsObject()));
            offset += arr.Count;
            if (offset >= ((int?)o["total"] ?? 0) || offset >= 20000) break;
        }
        return output;
    }

    public async Task<byte[]?> RemoteThumbnailAsync(string peerId, string itemId)
    {
        var p = Peers.Get(peerId);
        if (p == null) return null;
        try { return await Client.GetBytesAsync(p, $"/api/v1/library/{Codec.UrlEncode(itemId)}/thumb"); }
        catch { return null; }
    }

    public string StreamUrl(string peerId, string itemId)
    {
        var p = Peers.Get(peerId) ?? throw new ArgumentException("dispositivo no vinculado");
        return Client.StreamUrl(p, itemId, 6 * 3600 * 1000L);
    }

    // --------------------------------------------------------- enrutado

    private void Route(HttpRequest req, HttpResponse res)
    {
        var p = req.Path; var m = req.Method;
        if (!p.StartsWith("/api/v1/")) throw new HttpError(404, "not_found", "ruta desconocida");
        var s = p[8..].Split('/');
        if (m == "GET" && p == "/api/v1/info") { Info(res); return; }
        if (s[0] == "pair")
        {
            if (m == "POST" && s.Length == 2 && s[1] == "request") { Pairing.HandleRequest(req, res); return; }
            if (s.Length == 2 && m == "GET") { Pairing.HandleStatus(s[1], res); return; }
            if (s.Length == 3 && m == "POST")
            {
                if (s[2] == "reveal") { Pairing.HandleReveal(s[1], req, res); return; }
                if (s[2] == "finish") { Pairing.HandleFinish(s[1], req, res); return; }
                if (s[2] == "cancel") { Pairing.HandleCancel(s[1], res); return; }
            }
            throw new HttpError(404, "not_found", "ruta desconocida");
        }
        if (s[0] == "stream" && s.Length == 2 && (m == "GET" || m == "HEAD")) { Stream(s[1], req, res); return; }

        var peer = Authenticate(req, res);
        if (m == "POST" && s[0] == "ping")
        {
            res.Json(200, new JsonObject { ["ok"] = true, ["name"] = Config.DeviceName, ["deviceId"] = Identity.DeviceId });
            return;
        }
        if (m == "POST" && s[0] == "unpair")
        {
            Peers.Remove(peer.DeviceId);
            res.Json(200, new JsonObject { ["ok"] = true });
            DevicesChanged?.Invoke();
            return;
        }
        if (s[0] == "transfers")
        {
            if (s.Length == 1 && m == "POST") { Transfers.HandleOffer(peer, req, res); return; }
            if (s.Length == 2 && m == "GET") { Transfers.HandleStatus(peer, s[1], res); return; }
            if (s.Length == 3 && m == "POST" && s[2] == "cancel") { Transfers.HandleCancel(peer, s[1], res); return; }
            if (s.Length == 4 && m == "PUT" && s[2] == "files") { Transfers.HandlePut(peer, s[1], s[3], req, res); return; }
            if (s.Length == 5 && m == "POST" && s[2] == "files" && s[4] == "complete") { Transfers.HandleComplete(peer, s[1], s[3], req, res); return; }
        }
        if (s[0] == "library" && m == "GET")
        {
            var lib = Library;
            if (lib == null || !Config.LibraryEnabled) throw new HttpError(403, "library_disabled", "Biblioteca no compartida");
            if (s.Length == 1)
            {
                var kind = req.Q("kind") ?? "all";
                if (kind is not ("all" or "video" or "image")) kind = "all";
                int offset = int.TryParse(req.Q("offset"), out var o) ? Math.Max(0, o) : 0;
                int limit = int.TryParse(req.Q("limit"), out var l) ? Math.Clamp(l, 1, 500) : 200;
                var arr = new JsonArray();
                var items = lib.List(kind, offset, limit, out var total);
                foreach (var i in items) arr.Add(i.ToJson());
                res.Json(200, new JsonObject { ["total"] = total, ["items"] = arr });
                return;
            }
            if (s.Length == 3 && s[2] == "thumb")
            {
                var jpg = lib.Thumbnail(s[1]) ?? throw new HttpError(404, "no_thumb", "sin miniatura");
                res.Header("Cache-Control", "private, max-age=3600").Bytes(200, "image/jpeg", jpg);
                return;
            }
        }
        throw new HttpError(404, "not_found", "ruta desconocida");
    }

    private void Info(HttpResponse res) => res.Json(200, new JsonObject
    {
        ["protocol"] = Protocol.Name, ["deviceId"] = Identity.DeviceId, ["name"] = Config.DeviceName,
        ["platform"] = Config.Platform, ["model"] = Config.Model, ["appVersion"] = Config.AppVersion,
        ["port"] = _server.Port, ["pubKey"] = Identity.PubKeyB64, ["fingerprint"] = Identity.Fingerprint,
        ["requiresPassword"] = !string.IsNullOrEmpty(Config.Password), ["acceptsPairing"] = Config.AcceptPairing,
    });

    private Peer Authenticate(HttpRequest req, HttpResponse res)
    {
        string? dev = req.Header(Protocol.HDevice), time = req.Header(Protocol.HTime), nonce = req.Header(Protocol.HNonce), sig = req.Header(Protocol.HSig);
        if (dev == null || time == null || nonce == null || sig == null) throw new HttpError(401, "unauthenticated", "Falta autenticación");
        if (Peers.IsBlocked(dev)) throw new HttpError(403, "blocked", "Dispositivo bloqueado");
        var peer = Peers.Get(dev) ?? throw new HttpError(401, "not_paired", "Dispositivo no vinculado");
        if (!long.TryParse(time, out var t)) throw new HttpError(401, "bad_time", "hora inválida");
        if (Math.Abs(Protocol.NowMs() - t) > Protocol.ClockSkewMs) throw new HttpError(401, "clock_skew", "La hora de los dispositivos difiere demasiado");
        string bodyHash;
        if (req.Method == "PUT") bodyHash = "STREAM";
        else
        {
            var body = req.ReadBody(Protocol.MaxJson);
            bodyHash = WsCrypto.Sha256Hex(body);
            req.Body = RequestBody.Of(body);
        }
        var expected = WsCrypto.Hmac(peer.AuthKey, Codec.Utf8(Protocol.RequestCanonical(req.Method, req.RawTarget, time, nonce, bodyHash)));
        byte[] got; try { got = Codec.UnB64(sig); } catch { got = Array.Empty<byte>(); }
        if (!WsCrypto.Equal(expected, got)) throw new HttpError(401, "bad_signature", "Firma inválida");
        lock (_nonces)
        {
            long now = Protocol.NowMs();
            if (_nonces.Count > 20000 || _nonces.Count % 512 == 0)
                foreach (var k in _nonces.Where(kv => now - kv.Value > 2 * Protocol.ClockSkewMs).Select(kv => kv.Key).ToList()) _nonces.Remove(k);
            if (!_nonces.TryAdd(dev + nonce, now)) throw new HttpError(401, "replay", "Petición repetida");
        }
        req.AuthedDevice = dev; req.AuthNonce = nonce;
        res.Signer = (status, body) => Codec.B64(WsCrypto.Hmac(peer.AuthKey, Codec.Utf8(Protocol.ResponseCanonical(nonce, status, WsCrypto.Sha256Hex(body)))));
        Peers.Touch(dev, req.Remote.ToString(), peer.Port, null);
        return peer;
    }

    private void Stream(string id, HttpRequest req, HttpResponse res)
    {
        string? dev = req.Q("d"), exp = req.Q("e"), tok = req.Q("t");
        if (dev == null || exp == null || tok == null) throw new HttpError(401, "unauthenticated", "token requerido");
        var peer = Peers.Get(dev);
        if (peer == null || Peers.IsBlocked(dev)) throw new HttpError(401, "not_paired", "Dispositivo no vinculado");
        if (!long.TryParse(exp, out var e)) throw new HttpError(401, "bad_token", "token inválido");
        if (e < Protocol.NowMs() || e > Protocol.NowMs() + Protocol.StreamTokenMaxMs + 60000) throw new HttpError(401, "expired", "token caducado");
        if (!WsCrypto.Equal(Codec.Utf8(Protocol.StreamToken(peer.AuthKey, id, e)), Codec.Utf8(tok))) throw new HttpError(401, "bad_token", "token inválido");
        var lib = Library;
        if (lib == null || !Config.LibraryEnabled) throw new HttpError(403, "library_disabled", "Biblioteca no compartida");
        var c = lib.Open(id) ?? throw new HttpError(404, "not_found", "elemento no encontrado");
        long len = c.Length, start = 0, end = len - 1;
        int status = 200;
        var range = req.Header("range");
        if (range != null && range.StartsWith("bytes=") && !range.Contains(','))
        {
            var r = range[6..].Trim();
            int dash = r.IndexOf('-');
            try
            {
                if (dash == 0) start = Math.Max(0, len - long.Parse(r[1..]));
                else
                {
                    start = long.Parse(r[..dash]);
                    if (dash < r.Length - 1) end = Math.Min(end, long.Parse(r[(dash + 1)..]));
                }
            }
            catch (FormatException) { throw new HttpError(416, "bad_range", "rango inválido"); }
            if (start > end || start >= len) { res.Header("Content-Range", "bytes */" + len); throw new HttpError(416, "bad_range", "rango fuera del archivo"); }
            status = 206;
            res.Header("Content-Range", $"bytes {start}-{end}/{len}");
        }
        res.Header("Accept-Ranges", "bytes");
        res.Header("Content-Disposition", $"inline; filename=\"{c.Name.Replace("\"", "")}\"");
        using var input = req.Method == "HEAD" ? null : c.OpenAt(start);
        res.Stream(status, c.Mime, end - start + 1, input);
    }

    // --------------------------------------------------------- IPairingHost / ITransferHost

    string IPairingHost.DeviceName => Config.DeviceName;
    string IPairingHost.Platform => Config.Platform;
    string IPairingHost.Model => Config.Model;
    int IPairingHost.HttpPort => _server.Port;
    string? IPairingHost.Password => Config.Password;
    bool IPairingHost.AcceptsPairing => Config.AcceptPairing;
    void IPairingHost.OnPairingChanged(PairingSession s) => PairingChanged?.Invoke(s);
    void IPairingHost.OnPaired(Peer p) => Paired?.Invoke(p);

    string ITransferHost.DeviceName => Config.DeviceName;
    int ITransferHost.ChunkSize => Config.ChunkSize;
    bool ITransferHost.AutoAccept(string peerId) => Config.AutoAcceptPaired;
    void ITransferHost.OnIncomingOffer(Transfer.Transfer t) => IncomingOffer?.Invoke(t);
    void ITransferHost.OnTransferChanged(Transfer.Transfer t) => TransferChanged?.Invoke(t);
    void ITransferHost.OnTransferFinished(Transfer.Transfer t) => TransferFinished?.Invoke(t);
}
