package com.wifishare.core.transfer;

import com.wifishare.core.Codec;
import com.wifishare.core.Crypto;
import com.wifishare.core.FileUtil;
import com.wifishare.core.Log;
import com.wifishare.core.PeerStore;
import com.wifishare.core.Protocol;
import com.wifishare.core.WsClient;
import com.wifishare.core.http.HttpRequest;
import com.wifishare.core.http.HttpResponse;
import com.wifishare.core.http.HttpServer.HttpError;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Motor de transferencia por bloques cifrados con reanudación y verificación SHA-256 (PROTOCOL.md §7). */
public final class TransferManager {
    private static final String TAG = "Transfer";

    public interface Host {
        PeerStore peers();
        WsClient client();
        ReceiveStorage storage();
        String deviceName();
        int chunkSize();
        boolean autoAccept(String peerId);
        void onIncomingOffer(Transfer t);
        void onTransferChanged(Transfer t);
        void onTransferFinished(Transfer t);
    }

    private final Host host;
    private final Map<String, Transfer> transfers = new LinkedHashMap<String, Transfer>();
    private final ThreadPoolExecutor sendPool;
    private final Semaphore uploadSlots;
    private final Map<String, Long> lastNotify = new LinkedHashMap<String, Long>();

    public TransferManager(Host host, int maxConcurrent) {
        this.host = host;
        int n = Math.max(1, Math.min(4, maxConcurrent));
        this.sendPool = new ThreadPoolExecutor(n, n, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(),
                new java.util.concurrent.ThreadFactory() {
                    int c;
                    @Override public synchronized Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "ws-send-" + (++c));
                        t.setDaemon(true);
                        t.setPriority(Thread.NORM_PRIORITY - 1);
                        return t;
                    }
                });
        this.sendPool.allowCoreThreadTimeOut(true);
        this.uploadSlots = new Semaphore(Math.max(2, n * 2));
        cleanStalePartials();
    }

    /** Ajusta el número de transferencias salientes simultáneas (1–4). */
    public void setMaxConcurrent(int n) {
        n = Math.max(1, Math.min(4, n));
        if (n > sendPool.getMaximumPoolSize()) { sendPool.setMaximumPoolSize(n); sendPool.setCorePoolSize(n); }
        else { sendPool.setCorePoolSize(n); sendPool.setMaximumPoolSize(n); }
    }

    public List<Transfer> list() {
        synchronized (transfers) { return new ArrayList<Transfer>(transfers.values()); }
    }

    public Transfer get(String id) {
        synchronized (transfers) { return transfers.get(id); }
    }

    /** Quita de la lista las transferencias terminadas (siguen en el historial). */
    public void clearFinished() {
        synchronized (transfers) {
            List<String> rm = new ArrayList<String>();
            for (Transfer t : transfers.values()) if (t.state.isFinal()) rm.add(t.id);
            for (String id : rm) transfers.remove(id);
        }
    }

    private void changed(Transfer t, boolean force) {
        long now = System.currentTimeMillis();
        synchronized (lastNotify) {
            Long last = lastNotify.get(t.id);
            if (!force && last != null && now - last < 250) return;
            lastNotify.put(t.id, now);
        }
        host.onTransferChanged(t);
    }

    private void finish(Transfer t, Transfer.State st, String error) {
        synchronized (t) {
            if (t.state.isFinal()) return;
            t.state = st;
            t.error = error;
            t.finishedAt = System.currentTimeMillis();
        }
        changed(t, true);
        host.onTransferFinished(t);
    }

    // ======================================================================
    //                              SALIENTES
    // ======================================================================

    public Transfer send(PeerStore.Peer peer, List<Transfer.Source> sources) {
        final Transfer t = new Transfer(UUID.randomUUID().toString(), true, peer.deviceId, peer.name);
        int i = 0;
        for (Transfer.Source s : sources) {
            Transfer.FileEntry f = new Transfer.FileEntry();
            f.fileId = "f" + (i++);
            f.name = FileUtil.sanitizeName(s.name());
            f.relPath = s.relPath() == null ? f.name : s.relPath();
            f.size = s.size();
            f.mime = s.mime() == null ? FileUtil.guessMime(f.name) : s.mime();
            f.mtime = s.mtime();
            f.source = s;
            t.files.add(f);
            t.totalBytes += f.size;
        }
        t.state = Transfer.State.WAITING_ACCEPT;
        synchronized (transfers) { transfers.put(t.id, t); }
        changed(t, true);
        sendPool.execute(new Runnable() { @Override public void run() { runOutgoing(t); } });
        return t;
    }

    /** Reintenta una transferencia interrumpida o fallida, reanudando desde donde quedó. */
    public boolean retry(String id) {
        final Transfer t = get(id);
        if (t == null || !t.outgoing) return false;
        synchronized (t) {
            if (t.state != Transfer.State.INTERRUPTED && t.state != Transfer.State.FAILED) return false;
            t.state = Transfer.State.WAITING_ACCEPT;
            t.error = null;
            t.finishedAt = 0;
            t.cancelRequested = false;
            for (Transfer.FileEntry f : t.files) if (f.state == Transfer.FileState.FAILED) f.state = Transfer.FileState.WAITING;
        }
        changed(t, true);
        sendPool.execute(new Runnable() { @Override public void run() { runOutgoing(t); } });
        return true;
    }

    public void cancel(String id) {
        final Transfer t = get(id);
        if (t == null || t.state.isFinal()) return;
        t.cancelRequested = true;
        if (t.outgoing) {
            if (t.state == Transfer.State.INTERRUPTED) {
                notifyRemoteCancel(t);
                finish(t, Transfer.State.CANCELLED, null);
            }
            // si está activa, el hilo emisor lo detecta y avisa al receptor
        } else {
            boolean askRemote = true;
            synchronized (t) { if (t.state == Transfer.State.ASKING_USER) askRemote = false; }
            finish(t, askRemote ? Transfer.State.CANCELLED : Transfer.State.REJECTED, null);
            deleteParts(t);
            if (askRemote) {
                new Thread(new Runnable() { @Override public void run() { notifyRemoteCancel(t); } }).start();
            }
        }
    }

    private void notifyRemoteCancel(Transfer t) {
        try {
            PeerStore.Peer p = host.peers().get(t.peerId);
            if (p != null) {
                WsClient.Result r = host.client().signed(p, "POST", "/api/v1/transfers/" + t.id + "/cancel", new JSONObject());
                if (!r.ok()) Log.w(TAG, "aviso de cancelación rechazado: " + r.status + " " + r.errorMessage());
            }
        } catch (Exception e) { Log.d(TAG, "aviso de cancelación: " + e); }
    }

    private static final class Cancelled extends IOException { Cancelled() { super("cancelada"); } }

    private void runOutgoing(Transfer t) {
        try {
            if (t.startedAt == 0) t.startedAt = System.currentTimeMillis();
            if (!offerAndWait(t)) return;
            t.state = Transfer.State.RUNNING;
            changed(t, true);
            for (Transfer.FileEntry f : t.files) {
                if (f.finished()) continue;
                sendFileWithRetries(t, f);
            }
            finish(t, Transfer.State.COMPLETED, null);
        } catch (Cancelled c) {
            notifyRemoteCancel(t);
            finish(t, Transfer.State.CANCELLED, null);
        } catch (Interrupted e) {
            synchronized (t) { t.state = Transfer.State.INTERRUPTED; t.error = e.getMessage(); }
            changed(t, true);
        } catch (Exception e) {
            Log.e(TAG, "envío " + t.id, e);
            finish(t, Transfer.State.FAILED, e.getMessage());
        }
    }

    private static final class Interrupted extends IOException { Interrupted(String m) { super(m); } }

    private PeerStore.Peer peerOf(Transfer t) throws IOException {
        PeerStore.Peer p = host.peers().get(t.peerId);
        if (p == null) throw new IOException("El dispositivo ya no está vinculado");
        return p;
    }

    /** Envía la oferta y espera a que el receptor la acepte. Devuelve false si terminó (rechazo/cancelación). */
    private boolean offerAndWait(Transfer t) throws Exception {
        JSONObject offer = new JSONObject();
        offer.put("transferId", t.id).put("senderName", host.deviceName()).put("totalSize", t.totalBytes);
        JSONArray arr = new JSONArray();
        for (Transfer.FileEntry f : t.files)
            arr.put(new JSONObject().put("fileId", f.fileId).put("name", f.name).put("relPath", f.relPath)
                    .put("size", f.size).put("mime", f.mime).put("mtime", f.mtime));
        offer.put("files", arr);
        WsClient.Result r = null;
        for (int attempt = 0; ; attempt++) {
            if (t.cancelRequested) throw new Cancelled();
            try {
                r = host.client().signed(peerOf(t), "POST", "/api/v1/transfers", offer);
                break;
            } catch (IOException e) {
                if (attempt >= 2) throw new Interrupted("No se pudo contactar con " + t.peerName + ": " + e.getMessage());
                Thread.sleep(1500);
            }
        }
        if (!r.ok()) {
            if (r.status == 401) throw new IOException("El otro dispositivo ya no reconoce el vínculo. Vuelve a vincular.");
            throw new WsClient.ApiException(r);
        }
        String st = r.json.optString("status");
        long deadline = System.currentTimeMillis() + 10 * 60 * 1000L;
        while (!"accepted".equals(st) && !"completed".equals(st)) {
            if ("rejected".equals(st)) { finish(t, Transfer.State.REJECTED, "El receptor rechazó la transferencia"); return false; }
            if ("cancelled".equals(st)) { finish(t, Transfer.State.CANCELLED, "El receptor canceló"); return false; }
            if (t.cancelRequested) throw new Cancelled();
            if (System.currentTimeMillis() > deadline) { finish(t, Transfer.State.FAILED, "El receptor no respondió"); return false; }
            Thread.sleep(1000);
            try {
                st = host.client().signedOk(peerOf(t), "GET", "/api/v1/transfers/" + t.id, null).optString("status");
            } catch (IOException e) { Log.d(TAG, "sondeo: " + e); }
        }
        return true;
    }

    private void sendFileWithRetries(Transfer t, Transfer.FileEntry f) throws Exception {
        int failures = 0;
        boolean corruptRetried = false;
        while (true) {
            if (t.cancelRequested) throw new Cancelled();
            try {
                JSONObject st;
                WsClient.Result sr = host.client().signed(peerOf(t), "GET", "/api/v1/transfers/" + t.id, null);
                if (sr.status == 404) { // el receptor se reinició: se vuelve a ofrecer y se reanuda por los parciales
                    t.state = Transfer.State.WAITING_ACCEPT;
                    changed(t, true);
                    if (!offerAndWait(t)) throw new Cancelled();
                    t.state = Transfer.State.RUNNING;
                    continue;
                }
                if (!sr.ok()) throw new WsClient.ApiException(sr);
                st = sr.json;
                String tst = st.optString("status");
                if ("cancelled".equals(tst) || "rejected".equals(tst)) {
                    finish(t, Transfer.State.CANCELLED, "El receptor canceló");
                    throw new Cancelled();
                }
                int chunk = st.optInt("chunkSize", Protocol.DEFAULT_CHUNK);
                if (chunk < Protocol.MIN_CHUNK || chunk > Protocol.MAX_CHUNK) throw new IOException("tamaño de bloque inválido");
                long offset = 0;
                String fstate = "waiting";
                JSONArray fs = st.optJSONArray("files");
                if (fs != null) for (int i = 0; i < fs.length(); i++) {
                    JSONObject o = fs.getJSONObject(i);
                    if (f.fileId.equals(o.optString("fileId"))) { offset = o.optLong("offset"); fstate = o.optString("state"); }
                }
                if ("verified".equals(fstate) || "duplicate".equals(fstate)) {
                    f.state = "verified".equals(fstate) ? Transfer.FileState.VERIFIED : Transfer.FileState.DUPLICATE;
                    f.done = f.size;
                    changed(t, true);
                    return;
                }
                if (offset < 0 || offset > f.size || offset % chunk != 0) offset = 0;
                String result = uploadFile(t, f, offset, chunk);
                if ("verified".equals(result) || "duplicate".equals(result)) {
                    f.state = "verified".equals(result) ? Transfer.FileState.VERIFIED : Transfer.FileState.DUPLICATE;
                    f.done = f.size;
                    changed(t, true);
                    return;
                }
                if ("corrupt".equals(result)) {
                    if (corruptRetried) throw new IOException("Error de integridad en " + f.name);
                    corruptRetried = true;
                    f.done = 0;
                    continue;
                }
                if ("busy".equals(result)) { Thread.sleep(2000); continue; }
                throw new IOException("respuesta inesperada: " + result);
            } catch (Cancelled c) {
                throw c;
            } catch (WsClient.ApiException e) {
                if (e.status == 410) { finish(t, Transfer.State.CANCELLED, "El receptor canceló"); throw new Cancelled(); }
                if (e.status == 401 || e.status == 403) throw e;
                failures = backoff(t, f, failures, e);
            } catch (IOException e) {
                if (t.cancelRequested) throw new Cancelled();
                failures = backoff(t, f, failures, e);
            }
        }
    }

    private int backoff(Transfer t, Transfer.FileEntry f, int failures, Exception e) throws Exception {
        failures++;
        Log.w(TAG, "fallo enviando " + f.name + " (intento " + failures + "): " + e.getMessage());
        if (failures > Protocol.MAX_RETRIES)
            throw new Interrupted("Conexión perdida con " + t.peerName + ". Puedes reintentar para reanudar.");
        t.state = Transfer.State.RETRYING;
        t.error = "Reconectando… (" + failures + "/" + Protocol.MAX_RETRIES + ")";
        changed(t, true);
        long wait = 1000L << (failures - 1);
        long end = System.currentTimeMillis() + wait;
        while (System.currentTimeMillis() < end) {
            if (t.cancelRequested) throw new Cancelled();
            Thread.sleep(200);
        }
        t.state = Transfer.State.RUNNING;
        t.error = null;
        return failures;
    }

    /** Sube un archivo desde {@code offset}; devuelve el estado de la verificación. */
    private String uploadFile(final Transfer t, final Transfer.FileEntry f, final long offset, final int chunk) throws Exception {
        final PeerStore.Peer peer = peerOf(t);
        final byte[] salt = Crypto.random(16);
        final MessageDigest md = Crypto.sha256();
        final long[] sent = {offset};
        f.state = Transfer.FileState.RUNNING;
        f.done = offset;
        t.currentFile = f.name;
        changed(t, true);
        final InputStream in = f.source.open();
        try {
            // Prefijo ya recibido: se vuelve a leer localmente solo para el hash.
            byte[] buf = new byte[chunk];
            long skip = offset;
            while (skip > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, skip));
                if (n < 0) throw new IOException("El archivo de origen cambió de tamaño");
                md.update(buf, 0, n);
                skip -= n;
            }
            final Crypto.ChunkCipher cipher = new Crypto.ChunkCipher(
                    Crypto.fileKey(peer.masterKey(), salt, t.id, f.fileId), t.id, f.fileId);
            String path = "/api/v1/transfers/" + t.id + "/files/" + f.fileId + "?offset=" + offset;
            WsClient.Result r = host.client().putStream(peer, path, Codec.b64url(salt), chunk, new WsClient.BodyWriter() {
                @Override public void write(OutputStream out) throws IOException {
                    byte[] plain = new byte[chunk];
                    byte[] sealed = new byte[chunk + Protocol.GCM_TAG];
                    long index = offset / chunk;
                    while (true) {
                        if (t.cancelRequested) throw new Cancelled();
                        int len = fill(in, plain, chunk);
                        if (len <= 0) break;
                        if (sent[0] + len > f.size) throw new IOException("El archivo de origen creció durante el envío");
                        md.update(plain, 0, len);
                        int cl;
                        try { cl = cipher.seal(index++, plain, len, sealed); }
                        catch (java.security.GeneralSecurityException e) { throw new IOException(e.toString()); }
                        Codec.writeU32(out, cl);
                        out.write(sealed, 0, cl);
                        sent[0] += len;
                        f.done = sent[0];
                        t.meter.add(len);
                        t.lastActivity = System.currentTimeMillis();
                        changed(t, false);
                        if (len < chunk) break;
                    }
                    if (sent[0] != f.size) throw new IOException("El archivo de origen cambió de tamaño");
                    Codec.writeU32(out, 0);
                }
            });
            if (r.status == 503) return "busy";
            if (!r.ok()) throw new WsClient.ApiException(r);
        } finally { FileUtil.closeQuietly(in); }
        JSONObject res = host.client().signedOk(peer, "POST",
                "/api/v1/transfers/" + t.id + "/files/" + f.fileId + "/complete",
                new JSONObject().put("sha256", Codec.hex(md.digest())));
        return res.optString("state");
    }

    private static int fill(InputStream in, byte[] buf, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, total, len - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    // ======================================================================
    //                              ENTRANTES
    // ======================================================================

    public void accept(String id) {
        Transfer t = get(id);
        if (t == null || t.outgoing) return;
        synchronized (t) {
            if (t.state != Transfer.State.ASKING_USER) return;
            t.state = Transfer.State.RUNNING;
            t.startedAt = System.currentTimeMillis();
        }
        changed(t, true);
    }

    public void reject(String id) {
        Transfer t = get(id);
        if (t == null || t.outgoing) return;
        synchronized (t) { if (t.state != Transfer.State.ASKING_USER) return; }
        finish(t, Transfer.State.REJECTED, null);
    }

    private String partName(String sender, Transfer.FileEntry f) {
        return Crypto.sha256Hex(Codec.utf8(sender + "|" + f.relPath + "|" + f.size + "|" + f.mtime)) + ".wspart";
    }

    public void handleOffer(PeerStore.Peer peer, HttpRequest req, HttpResponse res) throws Exception {
        JSONObject b = new JSONObject(new String(req.readBody(Protocol.MAX_JSON), Codec.UTF8));
        String tid = b.getString("transferId");
        if (!tid.matches("[A-Za-z0-9-]{8,64}")) throw new HttpError(400, "bad_id", "transferId inválido");
        Transfer existing = get(tid);
        if (existing != null) {
            if (existing.outgoing || !existing.peerId.equals(peer.deviceId)) throw new HttpError(409, "conflict", "id duplicado");
            if (existing.state == Transfer.State.INTERRUPTED) { existing.state = Transfer.State.RUNNING; changed(existing, true); }
            res.json(200, new JSONObject().put("transferId", tid).put("status", statusOf(existing)));
            return;
        }
        Transfer t = new Transfer(tid, false, peer.deviceId, peer.name);
        t.chunkSize = host.chunkSize();
        JSONArray arr = b.getJSONArray("files");
        if (arr.length() == 0 || arr.length() > 100000) throw new HttpError(400, "bad_offer", "lista de archivos inválida");
        java.util.HashSet<String> ids = new java.util.HashSet<String>();
        File partDir = host.storage().partialDir();
        if (!partDir.exists()) partDir.mkdirs();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Transfer.FileEntry f = new Transfer.FileEntry();
            f.fileId = o.getString("fileId");
            if (!f.fileId.matches("[A-Za-z0-9_-]{1,32}") || !ids.add(f.fileId)) throw new HttpError(400, "bad_offer", "fileId inválido");
            String[] segs = FileUtil.sanitizeRelPath(o.optString("relPath", o.optString("name")));
            f.name = FileUtil.sanitizeName(segs[segs.length - 1]);
            f.relPath = Codec.join("/", java.util.Arrays.asList(segs));
            f.size = o.getLong("size");
            if (f.size < 0) throw new HttpError(400, "bad_offer", "tamaño inválido");
            f.mime = o.optString("mime", FileUtil.guessMime(f.name));
            f.mtime = o.optLong("mtime", 0);
            f.part = new File(partDir, partName(peer.deviceId, f));
            t.files.add(f);
            t.totalBytes += f.size;
        }
        if (host.autoAccept(peer.deviceId)) {
            t.state = Transfer.State.RUNNING;
            t.startedAt = System.currentTimeMillis();
        } else t.state = Transfer.State.ASKING_USER;
        synchronized (transfers) { transfers.put(tid, t); }
        changed(t, true);
        host.onIncomingOffer(t);
        res.json(200, new JSONObject().put("transferId", tid).put("status", statusOf(t)));
    }

    private static String statusOf(Transfer t) {
        switch (t.state) {
            case ASKING_USER: return "pending";
            case REJECTED: return "rejected";
            case CANCELLED: case FAILED: return "cancelled";
            case COMPLETED: return "completed";
            default: return "accepted";
        }
    }

    private Transfer incoming(PeerStore.Peer peer, String tid) throws HttpError {
        Transfer t = get(tid);
        if (t == null || t.outgoing || !t.peerId.equals(peer.deviceId)) throw new HttpError(404, "unknown_transfer", "transferencia desconocida");
        return t;
    }

    public void handleStatus(PeerStore.Peer peer, String tid, HttpResponse res) throws Exception {
        Transfer t = incoming(peer, tid);
        JSONObject o = new JSONObject().put("transferId", tid).put("status", statusOf(t)).put("chunkSize", t.chunkSize);
        JSONArray arr = new JSONArray();
        for (Transfer.FileEntry f : t.files) {
            long off = 0;
            if (!f.finished() && f.part != null && f.part.exists()) off = (f.part.length() / t.chunkSize) * t.chunkSize;
            if (off > f.size) off = 0;
            String st;
            switch (f.state) {
                case VERIFIED: st = "verified"; break;
                case DUPLICATE: st = "duplicate"; break;
                case FAILED: st = "corrupt"; break;
                default: st = off > 0 ? "partial" : "waiting";
            }
            arr.put(new JSONObject().put("fileId", f.fileId).put("offset", f.finished() ? f.size : off).put("state", st));
        }
        o.put("files", arr);
        res.json(200, o);
    }

    private Transfer.FileEntry fileOf(Transfer t, String fid) throws HttpError {
        for (Transfer.FileEntry f : t.files) if (f.fileId.equals(fid)) return f;
        throw new HttpError(404, "unknown_file", "archivo desconocido");
    }

    public void handlePut(PeerStore.Peer peer, String tid, String fid, HttpRequest req, HttpResponse res) throws Exception {
        Transfer t = incoming(peer, tid);
        if (t.state == Transfer.State.CANCELLED || t.state == Transfer.State.REJECTED) throw new HttpError(410, "cancelled", "transferencia cancelada");
        if (t.state == Transfer.State.ASKING_USER) throw new HttpError(409, "not_accepted", "aún no aceptada");
        Transfer.FileEntry f = fileOf(t, fid);
        if (f.finished()) throw new HttpError(409, "done", "archivo ya recibido");
        int chunk = t.chunkSize;
        String ch = req.header(Protocol.H_CHUNK);
        if (ch == null || Integer.parseInt(ch) != chunk) throw new HttpError(400, "bad_chunk", "tamaño de bloque distinto");
        String saltS = req.header(Protocol.H_SALT);
        if (saltS == null) throw new HttpError(400, "no_salt", "falta la sal");
        byte[] salt = Codec.unb64(saltS);
        if (salt.length != 16) throw new HttpError(400, "bad_salt", "sal inválida");
        long offset;
        try { offset = Long.parseLong(req.q("offset")); } catch (Exception e) { throw new HttpError(400, "bad_offset", "offset inválido"); }
        if (!uploadSlots.tryAcquire()) throw new HttpError(503, "busy", "receptor ocupado");
        synchronized (f) {
            if (f.busy) { uploadSlots.release(); throw new HttpError(409, "busy_file", "subida en curso"); }
            f.busy = true;
        }
        RandomAccessFile raf = null;
        try {
            long have = f.part.exists() ? f.part.length() : 0;
            if (offset < 0 || offset > have || offset % chunk != 0 || offset > f.size)
                throw new HttpError(409, "bad_offset", "offset no válido; consulta el estado");
            raf = new RandomAccessFile(f.part, "rw");
            raf.setLength(offset);
            MessageDigest md = Crypto.sha256();
            if (offset > 0) {
                raf.seek(0);
                byte[] buf = new byte[64 * 1024];
                long left = offset;
                while (left > 0) {
                    int n = raf.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) throw new IOException("parcial truncado");
                    md.update(buf, 0, n);
                    left -= n;
                }
            }
            raf.seek(offset);
            if (offset > 0) Log.i(TAG, "reanudando " + f.name + " desde el byte " + offset);
            if (t.state == Transfer.State.INTERRUPTED) t.state = Transfer.State.RUNNING;
            f.state = Transfer.FileState.RUNNING;
            f.done = offset;
            t.currentFile = f.name;
            changed(t, true);
            Crypto.ChunkCipher cipher = new Crypto.ChunkCipher(Crypto.fileKey(peer.masterKey(), salt, t.id, f.fileId), t.id, f.fileId);
            byte[] sealed = new byte[chunk + Protocol.GCM_TAG];
            byte[] plain = new byte[chunk + Protocol.GCM_TAG];
            long pos = offset, index = offset / chunk;
            InputStream in = req.body;
            boolean ended = false;
            while (true) {
                if (t.state == Transfer.State.CANCELLED) { res.closeConnection(); throw new HttpError(410, "cancelled", "cancelada por el receptor"); }
                long L = Codec.readU32OrEof(in);
                if (L < 0) break;           // conexión cortada sin trama final
                if (L == 0) { ended = true; break; }
                long expect = Math.min(chunk, f.size - pos) + Protocol.GCM_TAG;
                if (pos >= f.size || L != expect) throw new HttpError(400, "bad_frame", "trama de tamaño inesperado");
                Codec.readFully(in, sealed, 0, (int) L);
                int n;
                try { n = cipher.open(index, sealed, (int) L, plain); }
                catch (java.security.GeneralSecurityException e) { throw new HttpError(400, "auth_failed", "bloque alterado o clave incorrecta"); }
                raf.write(plain, 0, n);
                md.update(plain, 0, n);
                pos += n;
                index++;
                f.done = pos;
                t.meter.add(n);
                t.lastActivity = System.currentTimeMillis();
                changed(t, false);
            }
            raf.getFD().sync();
            if (ended && pos == f.size) {
                f.uploadedHash = Codec.hex(md.digest());
                f.state = Transfer.FileState.UPLOADED;
            }
            changed(t, true);
            res.json(200, new JSONObject().put("fileId", fid).put("received", pos)
                    .put("state", f.state == Transfer.FileState.UPLOADED ? "uploaded" : "partial"));
        } catch (IOException e) {
            if (t.state == Transfer.State.RUNNING) { t.state = Transfer.State.INTERRUPTED; changed(t, true); }
            throw e;
        } finally {
            FileUtil.closeQuietly(raf);
            synchronized (f) { f.busy = false; }
            if (t.state == Transfer.State.CANCELLED || t.state == Transfer.State.REJECTED) f.part.delete();
            uploadSlots.release();
        }
    }

    public void handleComplete(PeerStore.Peer peer, String tid, String fid, HttpRequest req, HttpResponse res) throws Exception {
        Transfer t = incoming(peer, tid);
        Transfer.FileEntry f = fileOf(t, fid);
        JSONObject b = new JSONObject(new String(req.readBody(4096), Codec.UTF8));
        String sha = b.optString("sha256").toLowerCase(java.util.Locale.ROOT);
        JSONObject out = new JSONObject().put("fileId", fid);
        synchronized (f) {
            if (f.finished()) {
                res.json(200, out.put("state", f.state == Transfer.FileState.VERIFIED ? "verified" : "duplicate").put("savedAs", f.savedPath));
                return;
            }
            if (f.state != Transfer.FileState.UPLOADED) throw new HttpError(409, "incomplete", "archivo incompleto");
            if (!sha.equals(f.uploadedHash)) {
                Log.w(TAG, "hash distinto en " + f.name);
                f.part.delete();
                f.state = Transfer.FileState.WAITING;
                f.done = 0;
                changed(t, true);
                res.json(200, out.put("state", "corrupt"));
                return;
            }
            String[] segs = f.relPath.split("/");
            String[] dirs = new String[segs.length - 1];
            System.arraycopy(segs, 0, dirs, 0, dirs.length);
            File dir = host.storage().destinationDir(dirs, f.name, f.mime, t.peerName);
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) throw new IOException("No se pudo crear " + dir);
            File same = new File(dir, f.name);
            if (same.exists() && same.length() == f.size && sha.equals(FileUtil.hashFile(same, -1))) {
                f.part.delete();
                f.savedPath = same.getAbsolutePath();
                f.state = Transfer.FileState.DUPLICATE;
            } else {
                File target = FileUtil.uniqueFile(dir, f.name);
                FileUtil.move(f.part, target);
                if (f.mtime > 0) target.setLastModified(f.mtime);
                f.savedPath = target.getAbsolutePath();
                f.state = Transfer.FileState.VERIFIED;
                try { host.storage().onSaved(target, f.mime); } catch (Exception e) { Log.w(TAG, "onSaved: " + e); }
            }
            f.done = f.size;
        }
        res.json(200, out.put("state", f.state == Transfer.FileState.VERIFIED ? "verified" : "duplicate").put("savedAs", f.savedPath));
        boolean all = true;
        for (Transfer.FileEntry e : t.files) if (!e.finished()) all = false;
        if (all) finish(t, Transfer.State.COMPLETED, null);
        else changed(t, true);
    }

    public void handleCancel(PeerStore.Peer peer, String tid, HttpResponse res) throws Exception {
        Transfer t = get(tid);
        if (t == null || !t.peerId.equals(peer.deviceId)) throw new HttpError(404, "unknown_transfer", "transferencia desconocida");
        if (t.outgoing) {
            t.cancelRequested = true;
            if (t.state == Transfer.State.INTERRUPTED || t.state == Transfer.State.WAITING_ACCEPT)
                finish(t, Transfer.State.CANCELLED, "El receptor canceló");
        } else {
            t.cancelRequested = true;
            finish(t, Transfer.State.CANCELLED, "El emisor canceló");
            deleteParts(t);
        }
        res.json(200, new JSONObject().put("status", "cancelled"));
    }

    private void deleteParts(Transfer t) {
        if (t.outgoing) return;
        for (Transfer.FileEntry f : t.files) {
            if (!f.finished() && f.part != null && !f.busy) f.part.delete();
        }
    }

    /** Llamar periódicamente: marca como interrumpidas las entrantes sin actividad. */
    public void watchdog() {
        long now = System.currentTimeMillis();
        for (Transfer t : list()) {
            if (!t.outgoing && t.state == Transfer.State.RUNNING && now - t.lastActivity > 90000) {
                boolean busy = false;
                for (Transfer.FileEntry f : t.files) busy |= f.busy;
                if (!busy) { t.state = Transfer.State.INTERRUPTED; t.error = "Esperando a que el emisor reanude"; changed(t, true); }
            }
            if (!t.outgoing && t.state == Transfer.State.ASKING_USER && now - t.createdAt > 10 * 60 * 1000L)
                finish(t, Transfer.State.REJECTED, "Sin respuesta");
        }
    }

    private void cleanStalePartials() {
        try {
            File dir = host.storage().partialDir();
            File[] list = dir.listFiles();
            if (list == null) return;
            long limit = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
            for (File f : list) if (f.getName().endsWith(".wspart") && f.lastModified() < limit) f.delete();
        } catch (Exception ignored) {}
    }

    /** Abre un archivo local como origen de envío. */
    public static Transfer.Source fileSource(final File file, final String relPath) {
        return new Transfer.Source() {
            @Override public String name() { return file.getName(); }
            @Override public String relPath() { return relPath == null ? file.getName() : relPath; }
            @Override public long size() { return file.length(); }
            @Override public String mime() { return FileUtil.guessMime(file.getName()); }
            @Override public long mtime() { return file.lastModified(); }
            @Override public InputStream open() throws IOException { return new FileInputStream(file); }
        };
    }

    /** Expande carpetas recursivamente conservando la estructura en relPath. */
    public static void addPath(File f, String prefix, List<Transfer.Source> out) {
        String rel = prefix == null ? f.getName() : prefix + "/" + f.getName();
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null) return;
            java.util.Arrays.sort(kids);
            for (File k : kids) addPath(k, rel, out);
        } else if (f.isFile()) out.add(fileSource(f, rel));
    }
}
