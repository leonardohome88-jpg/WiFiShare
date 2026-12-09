using System.Security.Cryptography;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using WiFiShare.Core.Http;

namespace WiFiShare.Core.Transfer;

public interface ITransferHost
{
    PeerStore Peers { get; }
    WsClient Client { get; }
    IReceiveStorage Storage { get; }
    string DeviceName { get; }
    int ChunkSize { get; }
    bool AutoAccept(string peerId);
    void OnIncomingOffer(Transfer t);
    void OnTransferChanged(Transfer t);
    void OnTransferFinished(Transfer t);
}

/// <summary>Motor de transferencia por bloques cifrados, con reanudación y SHA-256 (PROTOCOL.md §7).</summary>
public sealed class TransferManager
{
    private readonly ITransferHost _host;
    private readonly Dictionary<string, Transfer> _transfers = new();
    private readonly Dictionary<string, long> _lastNotify = new();
    private SemaphoreSlim _sendSlots;
    private int _maxConcurrent;
    private readonly SemaphoreSlim _uploadSlots;

    private sealed class CancelledException : IOException { public CancelledException() : base("cancelada") { } }
    private sealed class InterruptedException : IOException { public InterruptedException(string m) : base(m) { } }

    public TransferManager(ITransferHost host, int maxConcurrent)
    {
        _host = host;
        _maxConcurrent = Math.Clamp(maxConcurrent, 1, 4);
        _sendSlots = new SemaphoreSlim(_maxConcurrent);
        _uploadSlots = new SemaphoreSlim(Math.Max(2, _maxConcurrent * 2));
        CleanStalePartials();
    }

    public void SetMaxConcurrent(int n)
    {
        n = Math.Clamp(n, 1, 4);
        if (n == _maxConcurrent) return;
        if (n > _maxConcurrent) _sendSlots.Release(n - _maxConcurrent);
        else for (int i = 0; i < _maxConcurrent - n; i++) _ = _sendSlots.WaitAsync();
        _maxConcurrent = n;
    }

    public List<Transfer> List() { lock (_transfers) return _transfers.Values.ToList(); }
    public Transfer? Get(string id) { lock (_transfers) return _transfers.GetValueOrDefault(id); }

    public void ClearFinished()
    {
        lock (_transfers) foreach (var t in _transfers.Values.Where(t => t.State.IsFinal()).ToList()) _transfers.Remove(t.Id);
    }

    private void Changed(Transfer t, bool force)
    {
        long now = Environment.TickCount64;
        lock (_lastNotify)
        {
            if (!force && _lastNotify.TryGetValue(t.Id, out var last) && now - last < 250) return;
            _lastNotify[t.Id] = now;
        }
        _host.OnTransferChanged(t);
    }

    private void Finish(Transfer t, TransferState st, string? error)
    {
        lock (t)
        {
            if (t.State.IsFinal()) return;
            t.State = st; t.Error = error; t.FinishedAt = Protocol.NowMs();
        }
        Changed(t, true);
        _host.OnTransferFinished(t);
    }

    // ============================== SALIENTES ==============================

    public Transfer Send(Peer peer, IList<ISendSource> sources)
    {
        var t = new Transfer(Guid.NewGuid().ToString(), true, peer.DeviceId, peer.Name);
        int i = 0;
        foreach (var s in sources)
        {
            var f = new FileEntry
            {
                FileId = "f" + i++, Name = FileUtil.SanitizeName(s.Name), RelPath = s.RelPath, Size = s.Size,
                Mime = string.IsNullOrEmpty(s.Mime) ? FileUtil.GuessMime(s.Name) : s.Mime, MTime = s.MTime, Source = s,
            };
            t.Files.Add(f);
            t.TotalBytes += f.Size;
        }
        t.State = TransferState.WaitingAccept;
        lock (_transfers) _transfers[t.Id] = t;
        Changed(t, true);
        _ = Task.Run(() => RunOutgoingSlot(t));
        return t;
    }

    public bool Retry(string id)
    {
        var t = Get(id);
        if (t == null || !t.Outgoing) return false;
        lock (t)
        {
            if (t.State is not (TransferState.Interrupted or TransferState.Failed)) return false;
            t.State = TransferState.WaitingAccept; t.Error = null; t.FinishedAt = 0; t.CancelRequested = false;
            t.Cts = new CancellationTokenSource();
            foreach (var f in t.Files) if (f.State == FileState.Failed) f.State = FileState.Waiting;
        }
        Changed(t, true);
        _ = Task.Run(() => RunOutgoingSlot(t));
        return true;
    }

    public void Cancel(string id)
    {
        var t = Get(id);
        if (t == null || t.State.IsFinal()) return;
        t.CancelRequested = true;
        try { t.Cts.Cancel(); } catch { }
        if (t.Outgoing)
        {
            if (t.State == TransferState.Interrupted) { _ = NotifyRemoteCancel(t); Finish(t, TransferState.Cancelled, null); }
        }
        else
        {
            bool askRemote = t.State != TransferState.AskingUser;
            Finish(t, askRemote ? TransferState.Cancelled : TransferState.Rejected, null);
            DeleteParts(t);
            if (askRemote) _ = NotifyRemoteCancel(t);
        }
    }

    private async Task NotifyRemoteCancel(Transfer t)
    {
        try
        {
            var p = _host.Peers.Get(t.PeerId);
            if (p != null) await _host.Client.SignedAsync(p, HttpMethod.Post, $"/api/v1/transfers/{t.Id}/cancel", new JsonObject());
        }
        catch (Exception e) { Log.D("Transfer", "aviso de cancelación: " + e.Message); }
    }

    private async Task RunOutgoingSlot(Transfer t)
    {
        await _sendSlots.WaitAsync();
        try { await RunOutgoing(t); } finally { _sendSlots.Release(); }
    }

    private Peer PeerOf(Transfer t) => _host.Peers.Get(t.PeerId) ?? throw new IOException("El dispositivo ya no está vinculado");

    private async Task RunOutgoing(Transfer t)
    {
        try
        {
            if (t.StartedAt == 0) t.StartedAt = Protocol.NowMs();
            if (!await OfferAndWait(t)) return;
            t.State = TransferState.Running;
            Changed(t, true);
            foreach (var f in t.Files)
            {
                if (f.Finished) continue;
                await SendFileWithRetries(t, f);
            }
            Finish(t, TransferState.Completed, null);
        }
        catch (Exception e) when (e is CancelledException || (e is OperationCanceledException && t.CancelRequested))
        {
            await NotifyRemoteCancel(t);
            Finish(t, TransferState.Cancelled, null);
        }
        catch (InterruptedException e)
        {
            lock (t) { t.State = TransferState.Interrupted; t.Error = e.Message; }
            Changed(t, true);
        }
        catch (Exception e)
        {
            Log.E("Transfer", "envío " + t.Id, e);
            Finish(t, TransferState.Failed, e.Message);
        }
    }

    private async Task<bool> OfferAndWait(Transfer t)
    {
        var files = new JsonArray();
        foreach (var f in t.Files)
            files.Add(new JsonObject { ["fileId"] = f.FileId, ["name"] = f.Name, ["relPath"] = f.RelPath, ["size"] = f.Size, ["mime"] = f.Mime, ["mtime"] = f.MTime });
        var offer = new JsonObject { ["transferId"] = t.Id, ["senderName"] = _host.DeviceName, ["totalSize"] = t.TotalBytes, ["files"] = files };
        ApiResult r;
        for (int attempt = 0; ; attempt++)
        {
            if (t.CancelRequested) throw new CancelledException();
            try { r = await _host.Client.SignedAsync(PeerOf(t), HttpMethod.Post, "/api/v1/transfers", (JsonObject)offer.DeepClone()); break; }
            catch (IOException e)
            {
                if (attempt >= 2) throw new InterruptedException($"No se pudo contactar con {t.PeerName}: {e.Message}");
                await Task.Delay(1500);
            }
        }
        if (!r.Ok)
        {
            if (r.Status == 401) throw new IOException("El otro dispositivo ya no reconoce el vínculo. Vuelve a vincular.");
            throw new ApiException(r);
        }
        var st = (string?)r.Json["status"];
        long deadline = Protocol.NowMs() + 10 * 60 * 1000L;
        while (st != "accepted" && st != "completed")
        {
            if (st == "rejected") { Finish(t, TransferState.Rejected, "El receptor rechazó la transferencia"); return false; }
            if (st == "cancelled") { Finish(t, TransferState.Cancelled, "El receptor canceló"); return false; }
            if (t.CancelRequested) throw new CancelledException();
            if (Protocol.NowMs() > deadline) { Finish(t, TransferState.Failed, "El receptor no respondió"); return false; }
            await Task.Delay(1000);
            try { st = (string?)(await _host.Client.SignedOkAsync(PeerOf(t), HttpMethod.Get, "/api/v1/transfers/" + t.Id, null))["status"]; }
            catch (IOException e) { Log.D("Transfer", "sondeo: " + e.Message); }
        }
        return true;
    }

    private async Task SendFileWithRetries(Transfer t, FileEntry f)
    {
        int failures = 0;
        bool corruptRetried = false;
        while (true)
        {
            if (t.CancelRequested) throw new CancelledException();
            try
            {
                var sr = await _host.Client.SignedAsync(PeerOf(t), HttpMethod.Get, "/api/v1/transfers/" + t.Id, null);
                if (sr.Status == 404)
                {
                    t.State = TransferState.WaitingAccept; Changed(t, true);
                    if (!await OfferAndWait(t)) throw new CancelledException();
                    t.State = TransferState.Running;
                    continue;
                }
                if (!sr.Ok) throw new ApiException(sr);
                var tst = (string?)sr.Json["status"];
                if (tst is "cancelled" or "rejected") { Finish(t, TransferState.Cancelled, "El receptor canceló"); throw new CancelledException(); }
                int chunk = (int?)sr.Json["chunkSize"] ?? Protocol.DefaultChunk;
                if (chunk < Protocol.MinChunk || chunk > Protocol.MaxChunk) throw new IOException("tamaño de bloque inválido");
                long offset = 0; string fstate = "waiting";
                foreach (var n in sr.Json["files"]?.AsArray() ?? new JsonArray())
                    if ((string?)n!["fileId"] == f.FileId) { offset = (long?)n["offset"] ?? 0; fstate = (string?)n["state"] ?? ""; }
                if (fstate is "verified" or "duplicate")
                {
                    f.State = fstate == "verified" ? FileState.Verified : FileState.Duplicate;
                    f.Done = f.Size; Changed(t, true); return;
                }
                if (offset < 0 || offset > f.Size || offset % chunk != 0) offset = 0;
                var result = await UploadFile(t, f, offset, chunk);
                if (result is "verified" or "duplicate")
                {
                    f.State = result == "verified" ? FileState.Verified : FileState.Duplicate;
                    f.Done = f.Size; Changed(t, true); return;
                }
                if (result == "corrupt")
                {
                    if (corruptRetried) throw new IOException("Error de integridad en " + f.Name);
                    corruptRetried = true; f.Done = 0; continue;
                }
                if (result == "busy") { await Task.Delay(2000); continue; }
                throw new IOException("respuesta inesperada: " + result);
            }
            catch (CancelledException) { throw; }
            catch (OperationCanceledException) when (t.CancelRequested) { throw new CancelledException(); }
            catch (ApiException e)
            {
                if (e.Status == 410) { Finish(t, TransferState.Cancelled, "El receptor canceló"); throw new CancelledException(); }
                if (e.Status is 401 or 403) throw;
                failures = await Backoff(t, f, failures, e);
            }
            catch (IOException e)
            {
                if (t.CancelRequested) throw new CancelledException();
                failures = await Backoff(t, f, failures, e);
            }
        }
    }

    private async Task<int> Backoff(Transfer t, FileEntry f, int failures, Exception e)
    {
        failures++;
        Log.W("Transfer", $"fallo enviando {f.Name} (intento {failures}): {e.Message}");
        if (failures > Protocol.MaxRetries) throw new InterruptedException($"Conexión perdida con {t.PeerName}. Puedes reintentar para reanudar.");
        t.State = TransferState.Retrying;
        t.Error = $"Reconectando… ({failures}/{Protocol.MaxRetries})";
        Changed(t, true);
        long end = Environment.TickCount64 + (1000L << (failures - 1));
        while (Environment.TickCount64 < end)
        {
            if (t.CancelRequested) throw new CancelledException();
            await Task.Delay(200);
        }
        t.State = TransferState.Running; t.Error = null;
        return failures;
    }

    private async Task<string> UploadFile(Transfer t, FileEntry f, long offset, int chunk)
    {
        var peer = PeerOf(t);
        var salt = WsCrypto.Random(16);
        using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        long sent = offset;
        f.State = FileState.Running; f.Done = offset; t.CurrentFile = f.Name;
        Changed(t, true);
        await using (var input = f.Source!.Open())
        {
            var buf = new byte[chunk];
            long skip = offset;
            while (skip > 0)
            {
                int n = input.Read(buf, 0, (int)Math.Min(buf.Length, skip));
                if (n <= 0) throw new IOException("El archivo de origen cambió de tamaño");
                sha.AppendData(buf, 0, n);
                skip -= n;
            }
            using var cipher = new ChunkCipher(WsCrypto.FileKey(peer.MasterKey, salt, t.Id, f.FileId), t.Id, f.FileId);
            var path = $"/api/v1/transfers/{t.Id}/files/{f.FileId}?offset={offset}";
            var r = await _host.Client.PutStreamAsync(peer, path, Codec.B64Url(salt), chunk, async output =>
            {
                var plain = new byte[chunk];
                var sealedBuf = new byte[chunk + Protocol.GcmTag];
                var lenBuf = new byte[4];
                long index = offset / chunk;
                while (true)
                {
                    if (t.CancelRequested) throw new CancelledException();
                    int len = Fill(input, plain, chunk);
                    if (len <= 0) break;
                    if (sent + len > f.Size) throw new IOException("El archivo de origen creció durante el envío");
                    sha.AppendData(plain, 0, len);
                    int cl = cipher.Seal(index++, plain, len, sealedBuf);
                    System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(lenBuf, cl);
                    await output.WriteAsync(lenBuf, t.Cts.Token);
                    await output.WriteAsync(sealedBuf.AsMemory(0, cl), t.Cts.Token);
                    sent += len;
                    Interlocked.Exchange(ref f.Done, sent);
                    t.Meter.Add(len);
                    t.LastActivity = Protocol.NowMs();
                    Changed(t, false);
                    if (len < chunk) break;
                }
                if (sent != f.Size) throw new IOException("El archivo de origen cambió de tamaño");
                System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(lenBuf, 0);
                await output.WriteAsync(lenBuf, t.Cts.Token);
                await output.FlushAsync(t.Cts.Token);
            }, t.Cts.Token);
            if (r.Status == 503) return "busy";
            if (!r.Ok) throw new ApiException(r);
        }
        var res = await _host.Client.SignedOkAsync(peer, HttpMethod.Post, $"/api/v1/transfers/{t.Id}/files/{f.FileId}/complete",
            new JsonObject { ["sha256"] = Codec.Hex(sha.GetHashAndReset()) });
        return (string?)res["state"] ?? "";
    }


    private static int Fill(Stream s, byte[] buf, int len)
    {
        int total = 0;
        while (total < len)
        {
            int n = s.Read(buf, total, len - total);
            if (n <= 0) break;
            total += n;
        }
        return total;
    }

    // ============================== ENTRANTES ==============================

    public void Accept(string id)
    {
        var t = Get(id);
        if (t == null || t.Outgoing) return;
        lock (t) { if (t.State != TransferState.AskingUser) return; t.State = TransferState.Running; t.StartedAt = Protocol.NowMs(); }
        Changed(t, true);
    }

    public void Reject(string id)
    {
        var t = Get(id);
        if (t == null || t.Outgoing || t.State != TransferState.AskingUser) return;
        Finish(t, TransferState.Rejected, null);
    }

    private static string PartName(string sender, FileEntry f) =>
        WsCrypto.Sha256Hex(Codec.Utf8($"{sender}|{f.RelPath}|{f.Size}|{f.MTime}")) + ".wspart";

    private static readonly Regex TidRx = new("^[A-Za-z0-9-]{8,64}$"), FidRx = new("^[A-Za-z0-9_-]{1,32}$");

    public void HandleOffer(Peer peer, HttpRequest req, HttpResponse res)
    {
        var b = req.ReadJson();
        var tid = (string?)b["transferId"] ?? "";
        if (!TidRx.IsMatch(tid)) throw new HttpError(400, "bad_id", "transferId inválido");
        var existing = Get(tid);
        if (existing != null)
        {
            if (existing.Outgoing || existing.PeerId != peer.DeviceId) throw new HttpError(409, "conflict", "id duplicado");
            if (existing.State == TransferState.Interrupted) { existing.State = TransferState.Running; Changed(existing, true); }
            res.Json(200, new JsonObject { ["transferId"] = tid, ["status"] = StatusOf(existing) });
            return;
        }
        var t = new Transfer(tid, false, peer.DeviceId, peer.Name) { ChunkSize = _host.ChunkSize };
        var arr = b["files"]?.AsArray() ?? throw new HttpError(400, "bad_offer", "sin archivos");
        if (arr.Count == 0 || arr.Count > 100000) throw new HttpError(400, "bad_offer", "lista de archivos inválida");
        var ids = new HashSet<string>();
        Directory.CreateDirectory(_host.Storage.PartialDir);
        foreach (var n in arr)
        {
            var o = n!.AsObject();
            var fid = (string?)o["fileId"] ?? "";
            if (!FidRx.IsMatch(fid) || !ids.Add(fid)) throw new HttpError(400, "bad_offer", "fileId inválido");
            var segs = FileUtil.SanitizeRelPath((string?)o["relPath"] ?? (string?)o["name"]);
            var f = new FileEntry
            {
                FileId = fid, Name = FileUtil.SanitizeName(segs[^1]), RelPath = string.Join("/", segs),
                Size = (long?)o["size"] ?? -1, MTime = (long?)o["mtime"] ?? 0,
            };
            f.Mime = (string?)o["mime"] ?? FileUtil.GuessMime(f.Name);
            if (f.Size < 0) throw new HttpError(400, "bad_offer", "tamaño inválido");
            f.PartPath = Path.Combine(_host.Storage.PartialDir, PartName(peer.DeviceId, f));
            t.Files.Add(f);
            t.TotalBytes += f.Size;
        }
        if (_host.AutoAccept(peer.DeviceId)) { t.State = TransferState.Running; t.StartedAt = Protocol.NowMs(); }
        else t.State = TransferState.AskingUser;
        lock (_transfers) _transfers[tid] = t;
        Changed(t, true);
        _host.OnIncomingOffer(t);
        res.Json(200, new JsonObject { ["transferId"] = tid, ["status"] = StatusOf(t) });
    }

    private static string StatusOf(Transfer t) => t.State switch
    {
        TransferState.AskingUser => "pending",
        TransferState.Rejected => "rejected",
        TransferState.Cancelled or TransferState.Failed => "cancelled",
        TransferState.Completed => "completed",
        _ => "accepted",
    };

    private Transfer Incoming(Peer peer, string tid)
    {
        var t = Get(tid);
        if (t == null || t.Outgoing || t.PeerId != peer.DeviceId) throw new HttpError(404, "unknown_transfer", "transferencia desconocida");
        return t;
    }

    public void HandleStatus(Peer peer, string tid, HttpResponse res)
    {
        var t = Incoming(peer, tid);
        var arr = new JsonArray();
        foreach (var f in t.Files)
        {
            long off = 0;
            if (!f.Finished && f.PartPath != null && File.Exists(f.PartPath)) off = new FileInfo(f.PartPath).Length / t.ChunkSize * t.ChunkSize;
            if (off > f.Size) off = 0;
            string st = f.State switch
            {
                FileState.Verified => "verified", FileState.Duplicate => "duplicate", FileState.Failed => "corrupt",
                _ => off > 0 ? "partial" : "waiting",
            };
            arr.Add(new JsonObject { ["fileId"] = f.FileId, ["offset"] = f.Finished ? f.Size : off, ["state"] = st });
        }
        res.Json(200, new JsonObject { ["transferId"] = tid, ["status"] = StatusOf(t), ["chunkSize"] = t.ChunkSize, ["files"] = arr });
    }

    private static FileEntry FileOf(Transfer t, string fid) =>
        t.Files.FirstOrDefault(f => f.FileId == fid) ?? throw new HttpError(404, "unknown_file", "archivo desconocido");

    public void HandlePut(Peer peer, string tid, string fid, HttpRequest req, HttpResponse res)
    {
        var t = Incoming(peer, tid);
        if (t.State is TransferState.Cancelled or TransferState.Rejected) throw new HttpError(410, "cancelled", "transferencia cancelada");
        if (t.State == TransferState.AskingUser) throw new HttpError(409, "not_accepted", "aún no aceptada");
        var f = FileOf(t, fid);
        if (f.Finished) throw new HttpError(409, "done", "archivo ya recibido");
        int chunk = t.ChunkSize;
        if (!int.TryParse(req.Header(Protocol.HChunk), out var ch) || ch != chunk) throw new HttpError(400, "bad_chunk", "tamaño de bloque distinto");
        var saltS = req.Header(Protocol.HSalt) ?? throw new HttpError(400, "no_salt", "falta la sal");
        byte[] salt;
        try { salt = Codec.UnB64(saltS); } catch { throw new HttpError(400, "bad_salt", "sal inválida"); }
        if (salt.Length != 16) throw new HttpError(400, "bad_salt", "sal inválida");
        if (!long.TryParse(req.Q("offset"), out var offset)) throw new HttpError(400, "bad_offset", "offset inválido");
        if (!_uploadSlots.Wait(0)) throw new HttpError(503, "busy", "receptor ocupado");
        lock (f)
        {
            if (f.Busy) { _uploadSlots.Release(); throw new HttpError(409, "busy_file", "subida en curso"); }
            f.Busy = true;
        }
        FileStream? fs = null;
        try
        {
            long have = File.Exists(f.PartPath) ? new FileInfo(f.PartPath!).Length : 0;
            if (offset < 0 || offset > have || offset % chunk != 0 || offset > f.Size)
                throw new HttpError(409, "bad_offset", "offset no válido; consulta el estado");
            fs = new FileStream(f.PartPath!, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.Read, 1 << 16);
            fs.SetLength(offset);
            using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            if (offset > 0)
            {
                fs.Position = 0;
                var buf = new byte[1 << 16];
                long left = offset;
                while (left > 0)
                {
                    int n = fs.Read(buf, 0, (int)Math.Min(buf.Length, left));
                    if (n <= 0) throw new IOException("parcial truncado");
                    sha.AppendData(buf, 0, n);
                    left -= n;
                }
            }
            fs.Position = offset;
            if (offset > 0) Log.I("Transfer", $"reanudando {f.Name} desde el byte {offset}");
            if (t.State == TransferState.Interrupted) t.State = TransferState.Running;
            f.State = FileState.Running; f.Done = offset; t.CurrentFile = f.Name;
            Changed(t, true);
            using var cipher = new ChunkCipher(WsCrypto.FileKey(peer.MasterKey, salt, t.Id, f.FileId), t.Id, f.FileId);
            var sealedBuf = new byte[chunk + Protocol.GcmTag];
            var plain = new byte[chunk + Protocol.GcmTag];
            long pos = offset, index = offset / chunk;
            bool ended = false;
            while (true)
            {
                if (t.State == TransferState.Cancelled) { res.CloseConnection(); throw new HttpError(410, "cancelled", "cancelada por el receptor"); }
                long L = Codec.ReadU32OrEof(req.Body);
                if (L < 0) break;
                if (L == 0) { ended = true; break; }
                long expect = Math.Min(chunk, f.Size - pos) + Protocol.GcmTag;
                if (pos >= f.Size || L != expect) throw new HttpError(400, "bad_frame", "trama de tamaño inesperado");
                Codec.ReadFully(req.Body, sealedBuf, 0, (int)L);
                int n;
                try { n = cipher.Open(index, sealedBuf, (int)L, plain); }
                catch (CryptographicException) { throw new HttpError(400, "auth_failed", "bloque alterado o clave incorrecta"); }
                fs.Write(plain, 0, n);
                sha.AppendData(plain, 0, n);
                pos += n; index++;
                f.Done = pos;
                t.Meter.Add(n);
                t.LastActivity = Protocol.NowMs();
                Changed(t, false);
            }
            fs.Flush(true);
            if (ended && pos == f.Size) { f.UploadedHash = Codec.Hex(sha.GetHashAndReset()); f.State = FileState.Uploaded; }
            Changed(t, true);
            res.Json(200, new JsonObject { ["fileId"] = fid, ["received"] = pos, ["state"] = f.State == FileState.Uploaded ? "uploaded" : "partial" });
        }
        catch (IOException)
        {
            if (t.State == TransferState.Running) { t.State = TransferState.Interrupted; Changed(t, true); }
            throw;
        }
        finally
        {
            fs?.Dispose();
            lock (f) f.Busy = false;
            if (t.State is TransferState.Cancelled or TransferState.Rejected) try { File.Delete(f.PartPath!); } catch { }
            _uploadSlots.Release();
        }
    }

    public void HandleComplete(Peer peer, string tid, string fid, HttpRequest req, HttpResponse res)
    {
        var t = Incoming(peer, tid);
        var f = FileOf(t, fid);
        var b = req.ReadJson(4096);
        var sha = ((string?)b["sha256"] ?? "").ToLowerInvariant();
        var output = new JsonObject { ["fileId"] = fid };
        lock (f)
        {
            if (f.Finished)
            {
                output["state"] = f.State == FileState.Verified ? "verified" : "duplicate"; output["savedAs"] = f.SavedPath;
                res.Json(200, output); return;
            }
            if (f.State != FileState.Uploaded) throw new HttpError(409, "incomplete", "archivo incompleto");
            if (sha != f.UploadedHash)
            {
                Log.W("Transfer", "hash distinto en " + f.Name);
                File.Delete(f.PartPath!);
                f.State = FileState.Waiting; f.Done = 0;
                Changed(t, true);
                output["state"] = "corrupt"; res.Json(200, output); return;
            }
            var segs = f.RelPath.Split('/');
            var dir = _host.Storage.DestinationDir(segs[..^1], f.Name, f.Mime, t.PeerName);
            Directory.CreateDirectory(dir);
            var same = Path.Combine(dir, f.Name);
            if (File.Exists(same) && new FileInfo(same).Length == f.Size && FileUtil.HashFile(same) == sha)
            {
                File.Delete(f.PartPath!);
                f.SavedPath = same; f.State = FileState.Duplicate;
            }
            else
            {
                var target = FileUtil.UniqueFile(dir, f.Name);
                File.Move(f.PartPath!, target);
                if (f.MTime > 0) try { File.SetLastWriteTimeUtc(target, DateTimeOffset.FromUnixTimeMilliseconds(f.MTime).UtcDateTime); } catch { }
                f.SavedPath = target; f.State = FileState.Verified;
                try { _host.Storage.OnSaved(target, f.Mime); } catch (Exception e) { Log.W("Transfer", "OnSaved: " + e.Message); }
            }
            f.Done = f.Size;
        }
        output["state"] = f.State == FileState.Verified ? "verified" : "duplicate"; output["savedAs"] = f.SavedPath;
        res.Json(200, output);
        if (t.Files.All(e => e.Finished)) Finish(t, TransferState.Completed, null); else Changed(t, true);
    }

    public void HandleCancel(Peer peer, string tid, HttpResponse res)
    {
        var t = Get(tid);
        if (t == null || t.PeerId != peer.DeviceId) throw new HttpError(404, "unknown_transfer", "transferencia desconocida");
        t.CancelRequested = true;
        if (t.Outgoing)
        {
            try { t.Cts.Cancel(); } catch { }
            if (t.State is TransferState.Interrupted or TransferState.WaitingAccept) Finish(t, TransferState.Cancelled, "El receptor canceló");
        }
        else { Finish(t, TransferState.Cancelled, "El emisor canceló"); DeleteParts(t); }
        res.Json(200, new JsonObject { ["status"] = "cancelled" });
    }

    private void DeleteParts(Transfer t)
    {
        if (t.Outgoing) return;
        foreach (var f in t.Files)
            if (!f.Finished && f.PartPath != null && !f.Busy) try { File.Delete(f.PartPath); } catch { }
    }

    public void Watchdog()
    {
        long now = Protocol.NowMs();
        foreach (var t in List())
        {
            if (!t.Outgoing && t.State == TransferState.Running && now - t.LastActivity > 90000 && !t.Files.Any(f => f.Busy))
            { t.State = TransferState.Interrupted; t.Error = "Esperando a que el emisor reanude"; Changed(t, true); }
            if (!t.Outgoing && t.State == TransferState.AskingUser && now - t.CreatedAt > 10 * 60 * 1000L) Finish(t, TransferState.Rejected, "Sin respuesta");
        }
    }

    private void CleanStalePartials()
    {
        try
        {
            var dir = _host.Storage.PartialDir;
            if (!Directory.Exists(dir)) return;
            foreach (var f in Directory.EnumerateFiles(dir, "*.wspart"))
                if (File.GetLastWriteTimeUtc(f) < DateTime.UtcNow.AddDays(-7)) File.Delete(f);
        }
        catch { }
    }
}
