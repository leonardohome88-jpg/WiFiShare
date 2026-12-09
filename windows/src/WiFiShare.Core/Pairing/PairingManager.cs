using System.Text.Json.Nodes;
using WiFiShare.Core.Http;

namespace WiFiShare.Core.Pairing;

public enum PairingState { Connecting, AwaitingReveal, Pending, Accepted, Paired, Rejected, Expired, Failed, Cancelled }

public sealed class PairingSession
{
    public string Id { get; }
    public bool Incoming { get; }
    public volatile PairingState State = PairingState.Connecting;
    public string? PeerDeviceId, PeerName, PeerPlatform, PeerModel, PeerPubKey, PeerFingerprint, PeerHost, Sas, Error;
    public int PeerPort;
    public volatile bool ViaQr, LocalConfirmed;
    public readonly long CreatedAt = Protocol.NowMs();
    internal byte[]? Z, NonceA, NonceB, Commit, MasterKey;
    internal readonly SemaphoreSlim Signal = new(0);

    public PairingSession(string id, bool incoming) { Id = id; Incoming = incoming; }
    public bool Finished => State is PairingState.Paired or PairingState.Rejected or PairingState.Expired or PairingState.Failed or PairingState.Cancelled;
    public string SasDisplay => Sas == null ? "" : Sas[..3] + " " + Sas[3..];
}

public interface IPairingHost
{
    Identity Identity { get; }
    PeerStore Peers { get; }
    string DeviceName { get; }
    string Platform { get; }
    string Model { get; }
    int HttpPort { get; }
    string? Password { get; }
    bool AcceptsPairing { get; }
    void OnPairingChanged(PairingSession s);
    void OnPaired(Peer p);
}

/// <summary>Vinculación ECDH + SAS con compromiso de nonce (PROTOCOL.md §5). Mismo algoritmo que Android.</summary>
public sealed class PairingManager
{
    private readonly IPairingHost _host;
    private readonly Dictionary<string, PairingSession> _sessions = new();
    private readonly Dictionary<string, long> _qrTokens = new();
    private readonly List<long> _recent = new();
    private readonly object _lock = new();

    public PairingManager(IPairingHost host) => _host = host;

    public string NewQrToken()
    {
        lock (_lock) { Cleanup(); var tk = Codec.B64Url(WsCrypto.Random(12)); _qrTokens[tk] = Protocol.NowMs() + Protocol.QrTokenTtlMs; return tk; }
    }

    public string QrPayload(IEnumerable<string> hosts, string token) =>
        $"wifishare://pair?v=1&h={string.Join(",", hosts)}&p={_host.HttpPort}&id={_host.Identity.DeviceId}" +
        $"&fp={_host.Identity.Fingerprint}&tk={token}&n={Codec.UrlEncode(_host.DeviceName)}";

    private bool ConsumeQrToken(string? tk)
    {
        if (string.IsNullOrEmpty(tk)) return false;
        lock (_lock) return _qrTokens.Remove(tk, out var exp) && exp > Protocol.NowMs();
    }

    private void Cleanup()
    {
        long now = Protocol.NowMs();
        foreach (var k in _qrTokens.Where(kv => kv.Value < now).Select(kv => kv.Key).ToList()) _qrTokens.Remove(k);
        foreach (var s in _sessions.Values.ToList())
        {
            if (now - s.CreatedAt > Protocol.PairingTtlMs + 60000) _sessions.Remove(s.Id);
            else if (!s.Finished && now - s.CreatedAt > Protocol.PairingTtlMs) { s.State = PairingState.Expired; _host.OnPairingChanged(s); }
        }
    }

    public List<PairingSession> Active() { lock (_lock) { Cleanup(); return _sessions.Values.Where(s => !s.Finished).ToList(); } }

    // ======================= lado servidor (B) =======================

    public void HandleRequest(HttpRequest req, HttpResponse res)
    {
        if (!_host.AcceptsPairing) throw new HttpError(403, "pairing_disabled", "La vinculación está desactivada");
        lock (_lock)
        {
            long now = Protocol.NowMs();
            _recent.RemoveAll(t => now - t > 60000);
            if (_recent.Count >= 5) throw new HttpError(429, "rate_limited", "Demasiadas solicitudes de vinculación");
            _recent.Add(now);
        }
        var b = req.ReadJson(64 * 1024);
        var pub = (string?)b["pubKey"] ?? throw new HttpError(400, "bad_request", "falta pubKey");
        byte[] spki;
        try { spki = Codec.UnB64(pub); } catch { throw new HttpError(400, "bad_request", "pubKey inválida"); }
        var devId = WsCrypto.DeviceIdOf(spki);
        if (devId != (string?)b["deviceId"]) throw new HttpError(400, "bad_identity", "deviceId no corresponde a la clave");
        if (devId == _host.Identity.DeviceId) throw new HttpError(400, "self", "No puedes vincularte contigo mismo");
        if (_host.Peers.IsBlocked(devId)) throw new HttpError(403, "blocked", "Dispositivo bloqueado");
        var pw = _host.Password;
        if (!string.IsNullOrEmpty(pw))
        {
            var expected = WsCrypto.PasswordProof(pw, pub, _host.Identity.PubKeyB64);
            if (!WsCrypto.Equal(Codec.Utf8(expected), Codec.Utf8((string?)b["passwordProof"] ?? "")))
                throw new HttpError(403, "bad_password", "Contraseña incorrecta");
        }
        var s = new PairingSession(Codec.B64Url(WsCrypto.Random(16)), true)
        {
            PeerDeviceId = devId, PeerPubKey = pub, PeerFingerprint = WsCrypto.FingerprintOf(spki),
            PeerName = Trim((string?)b["name"] ?? "Dispositivo", 64), PeerPlatform = Trim((string?)b["platform"] ?? "?", 16),
            PeerModel = Trim((string?)b["model"] ?? "", 64), PeerHost = req.Remote.ToString(),
            PeerPort = (int?)b["port"] ?? Protocol.HttpPort,
        };
        s.Commit = Codec.UnB64((string?)b["commit"] ?? "");
        if (s.Commit.Length != 32) throw new HttpError(400, "bad_commit", "compromiso inválido");
        s.ViaQr = ConsumeQrToken((string?)b["qrToken"]);
        s.NonceB = WsCrypto.Random(16);
        try { s.Z = _host.Identity.EcdhZ(pub); } catch { throw new HttpError(400, "bad_key", "clave pública inválida"); }
        s.State = PairingState.AwaitingReveal;
        lock (_lock) _sessions[s.Id] = s;
        var r = SelfJson();
        r["pairingId"] = s.Id; r["nonce"] = Codec.B64(s.NonceB); r["status"] = "pending";
        res.Json(200, r);
    }

    public void HandleReveal(string id, HttpRequest req, HttpResponse res)
    {
        var s = Session(id);
        var b = req.ReadJson(4096);
        var nonceA = Codec.UnB64((string?)b["nonce"] ?? "");
        lock (s)
        {
            if (s.State != PairingState.AwaitingReveal) throw new HttpError(409, "bad_state", "estado inválido");
            if (!WsCrypto.Equal(WsCrypto.Sha256(nonceA), s.Commit!))
            {
                s.State = PairingState.Failed; s.Error = "Compromiso no válido";
                _host.OnPairingChanged(s);
                throw new HttpError(400, "bad_commit", "el nonce no coincide con el compromiso");
            }
            s.NonceA = nonceA;
            s.Sas = WsCrypto.Sas(s.Z!, s.NonceA, s.NonceB!);
            s.MasterKey = WsCrypto.MasterKey(s.Z!, s.PeerDeviceId!, _host.Identity.DeviceId);
            s.State = s.ViaQr ? PairingState.Accepted : PairingState.Pending;
        }
        _host.OnPairingChanged(s);
        res.Json(200, StatusJson(s));
    }

    public void HandleStatus(string id, HttpResponse res)
    {
        lock (_lock) Cleanup();
        res.Json(200, StatusJson(Session(id)));
    }

    public void HandleFinish(string id, HttpRequest req, HttpResponse res)
    {
        var s = Session(id);
        var b = req.ReadJson(4096);
        lock (s)
        {
            if (s.State != PairingState.Accepted) throw new HttpError(409, "bad_state", "La vinculación no fue aceptada");
            var expected = WsCrypto.Hmac(s.MasterKey!, Codec.Utf8("WS1-CONFIRM-A\n" + s.Id));
            byte[] got; try { got = Codec.UnB64((string?)b["proof"] ?? ""); } catch { got = Array.Empty<byte>(); }
            if (!WsCrypto.Equal(expected, got))
            {
                s.State = PairingState.Failed; s.Error = "Prueba de clave inválida";
                _host.OnPairingChanged(s);
                throw new HttpError(403, "bad_proof", "prueba inválida");
            }
            s.State = PairingState.Paired;
        }
        var p = _host.Peers.Add(s.PeerDeviceId!, s.PeerName!, s.PeerPlatform!, s.PeerModel!, s.PeerPubKey!, s.MasterKey!, s.PeerHost, s.PeerPort);
        _host.OnPairingChanged(s);
        _host.OnPaired(p);
        res.Json(200, new JsonObject { ["status"] = "paired" });
    }

    public void HandleCancel(string id, HttpResponse res)
    {
        var s = Session(id);
        if (!s.Finished) { s.State = PairingState.Cancelled; _host.OnPairingChanged(s); }
        res.Json(200, new JsonObject { ["status"] = "cancelled" });
    }

    public void Respond(string id, bool accept)
    {
        PairingSession? s;
        lock (_lock) _sessions.TryGetValue(id, out s);
        if (s == null) return;
        lock (s)
        {
            if (s.State != PairingState.Pending) return;
            s.State = accept ? PairingState.Accepted : PairingState.Rejected;
            s.LocalConfirmed = accept;
        }
        _host.OnPairingChanged(s);
    }

    private static JsonObject StatusJson(PairingSession s)
    {
        string st = s.State switch
        {
            PairingState.Accepted => "accepted", PairingState.Paired => "paired", PairingState.Rejected => "rejected",
            PairingState.Expired => "expired", PairingState.Cancelled => "cancelled", PairingState.Failed => "failed", _ => "pending",
        };
        var o = new JsonObject { ["status"] = st };
        if (s.State is PairingState.Accepted or PairingState.Paired)
            o["proof"] = Codec.B64(WsCrypto.Hmac(s.MasterKey!, Codec.Utf8("WS1-CONFIRM-B\n" + s.Id)));
        return o;
    }

    private PairingSession Session(string id)
    {
        PairingSession? s;
        lock (_lock) _sessions.TryGetValue(id, out s);
        if (s == null || !s.Incoming) throw new HttpError(404, "unknown_pairing", "vinculación desconocida");
        return s;
    }

    private JsonObject SelfJson() => new()
    {
        ["deviceId"] = _host.Identity.DeviceId, ["name"] = _host.DeviceName, ["platform"] = _host.Platform,
        ["model"] = _host.Model, ["pubKey"] = _host.Identity.PubKeyB64, ["port"] = _host.HttpPort,
    };

    private static string Trim(string s, int max) => s.Length > max ? s[..max] : s;

    // ======================= lado cliente (A) =======================

    public PairingSession PairOutgoing(string host, int port, string? expectedFp, string? qrToken, string? password)
    {
        var s = new PairingSession("out-" + Codec.B64Url(WsCrypto.Random(9)), false) { PeerHost = host, PeerPort = port };
        lock (_lock) _sessions[s.Id] = s;
        _ = Task.Run(() => RunOutgoing(s, expectedFp, qrToken, password));
        return s;
    }

    public void ConfirmOutgoing(PairingSession s, bool ok)
    {
        if (ok) s.LocalConfirmed = true;
        else if (!s.Finished) s.State = PairingState.Cancelled;
        s.Signal.Release();
        _host.OnPairingChanged(s);
    }

    private void Fail(PairingSession s, PairingState st, string msg)
    {
        s.State = st; s.Error = msg;
        Log.I("Pairing", $"vinculación saliente: {st} {msg}");
        _host.OnPairingChanged(s);
    }

    private async Task RunOutgoing(PairingSession s, string? expectedFp, string? qrToken, string? password)
    {
        string? remoteId = null;
        string host = s.PeerHost!; int port = s.PeerPort;
        try
        {
            var info = await WsClient.InfoAsync(host, port);
            if ((string?)info["protocol"] != Protocol.Name) { Fail(s, PairingState.Failed, "Versión de protocolo incompatible"); return; }
            var pubB = (string)info["pubKey"]!;
            var spkiB = Codec.UnB64(pubB);
            s.PeerFingerprint = WsCrypto.FingerprintOf(spkiB);
            s.PeerDeviceId = WsCrypto.DeviceIdOf(spkiB);
            s.PeerName = (string?)info["name"]; s.PeerPlatform = (string?)info["platform"]; s.PeerModel = (string?)info["model"];
            if (expectedFp != null && !string.Equals(expectedFp, s.PeerFingerprint, StringComparison.OrdinalIgnoreCase))
            { Fail(s, PairingState.Failed, "La huella del dispositivo no coincide con el código QR"); return; }
            s.ViaQr = expectedFp != null && qrToken != null;
            if ((bool?)info["requiresPassword"] == true && string.IsNullOrEmpty(password)) { Fail(s, PairingState.Failed, "password_required"); return; }
            var me = _host.Identity;
            s.NonceA = WsCrypto.Random(16);
            var req = SelfJson();
            req["commit"] = Codec.B64(WsCrypto.Sha256(s.NonceA));
            if (qrToken != null) req["qrToken"] = qrToken;
            if (!string.IsNullOrEmpty(password)) req["passwordProof"] = WsCrypto.PasswordProof(password, me.PubKeyB64, pubB);
            var r = await WsClient.PlainAsync(host, port, HttpMethod.Post, "/api/v1/pair/request", req);
            if (!r.Ok) { Fail(s, PairingState.Failed, r.ErrorMessage); return; }
            if ((string?)r.Json["pubKey"] != pubB) { Fail(s, PairingState.Failed, "Clave inconsistente"); return; }
            remoteId = (string)r.Json["pairingId"]!;
            s.NonceB = Codec.UnB64((string)r.Json["nonce"]!);
            s.Z = me.EcdhZ(pubB);
            s.MasterKey = WsCrypto.MasterKey(s.Z, me.DeviceId, s.PeerDeviceId);
            s.Sas = WsCrypto.Sas(s.Z, s.NonceA, s.NonceB);
            r = await WsClient.PlainAsync(host, port, HttpMethod.Post, $"/api/v1/pair/{remoteId}/reveal", new JsonObject { ["nonce"] = Codec.B64(s.NonceA) });
            if (!r.Ok) { Fail(s, PairingState.Failed, r.ErrorMessage); return; }
            s.State = PairingState.Pending;
            if (s.ViaQr) s.LocalConfirmed = true;
            _host.OnPairingChanged(s);

            bool accepted = false;
            long deadline = Protocol.NowMs() + Protocol.PairingTtlMs;
            while (true)
            {
                if (s.State == PairingState.Cancelled)
                {
                    await WsClient.PlainAsync(host, port, HttpMethod.Post, $"/api/v1/pair/{remoteId}/cancel", new JsonObject());
                    _host.OnPairingChanged(s);
                    return;
                }
                if (Protocol.NowMs() > deadline) { Fail(s, PairingState.Expired, "Tiempo de espera agotado"); return; }
                if (!accepted)
                {
                    r = await WsClient.PlainAsync(host, port, HttpMethod.Get, $"/api/v1/pair/{remoteId}", null);
                    var st = (string?)r.Json["status"] ?? "";
                    if (st == "rejected") { Fail(s, PairingState.Rejected, "El otro dispositivo rechazó la vinculación"); return; }
                    if (st is "expired" or "cancelled" or "failed" || !r.Ok)
                    { Fail(s, PairingState.Failed, "La vinculación terminó: " + (st.Length > 0 ? st : r.ErrorMessage)); return; }
                    if (st == "accepted")
                    {
                        var expected = WsCrypto.Hmac(s.MasterKey, Codec.Utf8("WS1-CONFIRM-B\n" + remoteId));
                        if (!WsCrypto.Equal(expected, Codec.UnB64((string?)r.Json["proof"] ?? "")))
                        { Fail(s, PairingState.Failed, "Prueba de clave inválida (posible ataque)"); return; }
                        accepted = true;
                        s.State = PairingState.Accepted;
                        _host.OnPairingChanged(s);
                    }
                }
                if (accepted && s.LocalConfirmed) break;
                await s.Signal.WaitAsync(accepted ? 500 : 1000);
            }
            r = await WsClient.PlainAsync(host, port, HttpMethod.Post, $"/api/v1/pair/{remoteId}/finish",
                new JsonObject { ["proof"] = Codec.B64(WsCrypto.Hmac(s.MasterKey, Codec.Utf8("WS1-CONFIRM-A\n" + remoteId))) });
            if (!r.Ok) { Fail(s, PairingState.Failed, r.ErrorMessage); return; }
            var p = _host.Peers.Add(s.PeerDeviceId, s.PeerName ?? "", s.PeerPlatform ?? "", s.PeerModel ?? "", pubB, s.MasterKey, host, port);
            s.State = PairingState.Paired;
            _host.OnPairingChanged(s);
            _host.OnPaired(p);
        }
        catch (Exception e)
        {
            Log.E("Pairing", "vinculación saliente", e);
            if (remoteId != null)
                try { await WsClient.PlainAsync(host, port, HttpMethod.Post, $"/api/v1/pair/{remoteId}/cancel", new JsonObject()); } catch { }
            Fail(s, PairingState.Failed, e.Message);
        }
    }

    /// <summary>Analiza "wifishare://pair?..." (QR o enlace pegado).</summary>
    public static Dictionary<string, string>? ParseQr(string? text)
    {
        const string prefix = "wifishare://pair?";
        if (text == null || !text.StartsWith(prefix)) return null;
        var m = new Dictionary<string, string>();
        foreach (var kv in text[prefix.Length..].Split('&'))
        {
            int e = kv.IndexOf('=');
            if (e > 0) m[kv[..e]] = Uri.UnescapeDataString(kv[(e + 1)..]);
        }
        return m.ContainsKey("h") && m.ContainsKey("fp") ? m : null;
    }
}
