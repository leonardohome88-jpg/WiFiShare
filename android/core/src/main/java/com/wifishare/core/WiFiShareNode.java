package com.wifishare.core;

import com.wifishare.core.discovery.Discovery;
import com.wifishare.core.http.HttpRequest;
import com.wifishare.core.http.HttpResponse;
import com.wifishare.core.http.HttpServer;
import com.wifishare.core.http.HttpServer.HttpError;
import com.wifishare.core.library.Library;
import com.wifishare.core.pairing.PairingManager;
import com.wifishare.core.pairing.PairingSession;
import com.wifishare.core.transfer.ReceiveStorage;
import com.wifishare.core.transfer.Transfer;
import com.wifishare.core.transfer.TransferManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nodo WiFi Share: servidor HTTP + descubrimiento + vinculación + transferencias + biblioteca.
 * Es independiente de la plataforma; Android lo aloja en un servicio en primer plano.
 */
public final class WiFiShareNode {
    private static final String TAG = "Node";

    /** Configuración modificable en caliente desde Ajustes. */
    public static final class Config {
        public volatile String deviceName = "WiFi Share";
        public volatile String platform = "android";
        public volatile String model = "";
        public volatile String appVersion = "1.0.0";
        public volatile String password = null;
        public volatile boolean autoAcceptPaired = false;
        public volatile boolean acceptPairing = true;
        public volatile boolean libraryEnabled = true;
        public volatile int chunkSize = Protocol.DEFAULT_CHUNK;
        public volatile int maxConcurrent = 2;
        public volatile int preferredPort = Protocol.HTTP_PORT;
        public volatile int discoveryPort = Protocol.DISCOVERY_PORT;
    }

    /** Eventos para la interfaz. Se invocan desde hilos de trabajo. */
    public interface Listener {
        void onDevicesChanged();
        void onPairingChanged(PairingSession s);
        void onPaired(PeerStore.Peer p);
        void onIncomingOffer(Transfer t);
        void onTransferChanged(Transfer t);
        void onTransferFinished(Transfer t);
    }

    public final Config config;
    public final Identity identity;
    public final PeerStore peers;
    public final WsClient client;
    public final PairingManager pairing;
    public final TransferManager transfers;
    private final ReceiveStorage storage;
    private volatile Library library;
    private volatile Listener listener;
    private final HttpServer server;
    private Discovery discovery;
    private final Map<String, Long> nonces = new LinkedHashMap<String, Long>();
    private Thread watchdog;
    private volatile boolean running;

    public WiFiShareNode(File dataDir, Config config, ReceiveStorage storage, Library library) throws Exception {
        this.config = config;
        this.storage = storage;
        this.library = library;
        if (!dataDir.exists()) dataDir.mkdirs();
        this.identity = Identity.loadOrCreate(new File(dataDir, "identity.json"));
        this.peers = new PeerStore(new File(dataDir, "peers.json"));
        this.client = new WsClient(identity);
        this.pairing = new PairingManager(new PairingHost());
        this.transfers = new TransferManager(new TransferHost(), config.maxConcurrent);
        this.server = new HttpServer(new HttpServer.Handler() {
            @Override public void handle(HttpRequest req, HttpResponse res) throws Exception { route(req, res); }
        }, 32);
    }

    public void setListener(Listener l) { listener = l; }

    public void setLibrary(Library l) { library = l; }

    public synchronized void start() throws Exception {
        if (running) return;
        server.start(config.preferredPort, config.preferredPort + 9);
        discovery = new Discovery(new Discovery.SelfInfo() {
            @Override public String deviceId() { return identity.deviceId; }
            @Override public String name() { return config.deviceName; }
            @Override public String platform() { return config.platform; }
            @Override public int port() { return server.port(); }
            @Override public String fingerprint() { return identity.fingerprint; }
        }, new Discovery.Listener() {
            @Override public void onDevicesChanged(List<Discovery.Device> devices) {
                for (Discovery.Device d : devices) peers.touch(d.deviceId, d.host, d.port, null);
                Listener l = listener;
                if (l != null) l.onDevicesChanged();
            }
        }, config.discoveryPort);
        try { discovery.start(); }
        catch (Exception e) { Log.w(TAG, "descubrimiento no disponible: " + e + " (se puede usar IP manual)"); }
        running = true;
        watchdog = new Thread(new Runnable() {
            @Override public void run() {
                while (running) {
                    try { Thread.sleep(15000); } catch (InterruptedException e) { return; }
                    transfers.watchdog();
                    pairing.active();
                }
            }
        }, "ws-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    public synchronized void stop() {
        running = false;
        if (watchdog != null) watchdog.interrupt();
        if (discovery != null) discovery.stop();
        server.stop();
    }

    public boolean isRunning() { return running; }

    public int port() { return server.port(); }

    public List<Discovery.Device> discovered() {
        return discovery == null ? new ArrayList<Discovery.Device>() : discovery.devices();
    }

    public void scan() { if (discovery != null) discovery.scan(); }

    // ---------------------------------------------------------------- API de alto nivel

    public Transfer sendFiles(String peerId, List<Transfer.Source> sources) {
        PeerStore.Peer p = peers.get(peerId);
        if (p == null) throw new IllegalArgumentException("dispositivo no vinculado");
        return transfers.send(p, sources);
    }

    /** Comprueba que el par responde y reconoce el vínculo. */
    public boolean ping(String peerId) {
        PeerStore.Peer p = peers.get(peerId);
        if (p == null) return false;
        try {
            JSONObject o = client.signedOk(p, "POST", "/api/v1/ping", new JSONObject());
            if (o.has("name")) peers.touch(p.deviceId, p.host, p.port, o.optString("name"));
            return true;
        } catch (Exception e) { return false; }
    }

    /** Desvincula localmente y avisa al otro extremo si está accesible. */
    public void unpair(String peerId, boolean block) {
        PeerStore.Peer p = peers.get(peerId);
        if (p != null) {
            try { client.signed(p, "POST", "/api/v1/unpair", new JSONObject()); } catch (Exception ignored) {}
        }
        if (block) peers.block(peerId, p == null ? peerId : p.name);
        else peers.remove(peerId);
        Listener l = listener;
        if (l != null) l.onDevicesChanged();
    }

    public List<Library.Item> remoteLibrary(String peerId, String kind) throws Exception {
        PeerStore.Peer p = peers.get(peerId);
        if (p == null) throw new IllegalArgumentException("dispositivo no vinculado");
        List<Library.Item> out = new ArrayList<Library.Item>();
        int offset = 0;
        while (true) {
            JSONObject o = client.signedOk(p, "GET", "/api/v1/library?kind=" + kind + "&offset=" + offset + "&limit=500", null);
            JSONArray arr = o.optJSONArray("items");
            if (arr == null || arr.length() == 0) break;
            for (int i = 0; i < arr.length(); i++) out.add(Library.Item.fromJson(arr.getJSONObject(i)));
            offset += arr.length();
            if (offset >= o.optInt("total") || offset >= 20000) break;
        }
        return out;
    }

    public byte[] remoteThumbnail(String peerId, String itemId) throws Exception {
        PeerStore.Peer p = peers.get(peerId);
        if (p == null) return null;
        return client.getBytes(p, "/api/v1/library/" + Codec.urlEncode(itemId) + "/thumb", 4 * 1024 * 1024);
    }

    public String streamUrl(String peerId, String itemId) throws Exception {
        PeerStore.Peer p = peers.get(peerId);
        if (p == null) throw new IllegalArgumentException("dispositivo no vinculado");
        return client.streamUrl(p, itemId, 6 * 3600 * 1000L);
    }

    // ---------------------------------------------------------------- enrutado HTTP

    private void route(HttpRequest req, HttpResponse res) throws Exception {
        String p = req.path;
        String m = req.method;
        if (!p.startsWith("/api/v1/")) throw new HttpError(404, "not_found", "ruta desconocida");
        String[] s = p.substring(8).split("/");
        if (m.equals("GET") && p.equals("/api/v1/info")) { info(res); return; }
        if (s[0].equals("pair")) {
            if (m.equals("POST") && s.length == 2 && s[1].equals("request")) { pairing.handleRequest(req, res); return; }
            if (s.length == 2 && m.equals("GET")) { pairing.handleStatus(s[1], res); return; }
            if (s.length == 3 && m.equals("POST")) {
                if (s[2].equals("reveal")) { pairing.handleReveal(s[1], req, res); return; }
                if (s[2].equals("finish")) { pairing.handleFinish(s[1], req, res); return; }
                if (s[2].equals("cancel")) { pairing.handleCancel(s[1], res); return; }
            }
            throw new HttpError(404, "not_found", "ruta desconocida");
        }
        if (s[0].equals("stream") && s.length == 2 && (m.equals("GET") || m.equals("HEAD"))) { stream(s[1], req, res); return; }

        // ------- rutas firmadas -------
        PeerStore.Peer peer = authenticate(req, res);
        if (m.equals("POST") && s[0].equals("ping")) {
            res.json(200, new JSONObject().put("ok", true).put("name", config.deviceName).put("deviceId", identity.deviceId));
            return;
        }
        if (m.equals("POST") && s[0].equals("unpair")) {
            peers.remove(peer.deviceId);
            res.json(200, new JSONObject().put("ok", true));
            Listener l = listener;
            if (l != null) l.onDevicesChanged();
            return;
        }
        if (s[0].equals("transfers")) {
            if (s.length == 1 && m.equals("POST")) { transfers.handleOffer(peer, req, res); return; }
            if (s.length == 2 && m.equals("GET")) { transfers.handleStatus(peer, s[1], res); return; }
            if (s.length == 3 && m.equals("POST") && s[2].equals("cancel")) { transfers.handleCancel(peer, s[1], res); return; }
            if (s.length == 4 && m.equals("PUT") && s[2].equals("files")) { transfers.handlePut(peer, s[1], s[3], req, res); return; }
            if (s.length == 5 && m.equals("POST") && s[2].equals("files") && s[4].equals("complete")) {
                transfers.handleComplete(peer, s[1], s[3], req, res);
                return;
            }
        }
        if (s[0].equals("library") && m.equals("GET")) {
            Library lib = library;
            if (lib == null || !config.libraryEnabled) throw new HttpError(403, "library_disabled", "Biblioteca no compartida");
            if (s.length == 1) {
                String kind = req.q("kind") == null ? "all" : req.q("kind");
                if (!kind.equals("all") && !kind.equals("video") && !kind.equals("image")) kind = "all";
                int offset = parseInt(req.q("offset"), 0), limit = Math.min(500, parseInt(req.q("limit"), 200));
                int[] total = new int[1];
                JSONArray arr = new JSONArray();
                for (Library.Item i : lib.list(kind, Math.max(0, offset), Math.max(1, limit), total)) arr.put(i.toJson());
                res.json(200, new JSONObject().put("total", total[0]).put("items", arr));
                return;
            }
            if (s.length == 3 && s[2].equals("thumb")) {
                byte[] jpg = lib.thumbnail(s[1]);
                if (jpg == null) throw new HttpError(404, "no_thumb", "sin miniatura");
                res.header("Cache-Control", "private, max-age=3600").bytes(200, "image/jpeg", jpg);
                return;
            }
        }
        throw new HttpError(404, "not_found", "ruta desconocida");
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private void info(HttpResponse res) throws Exception {
        JSONObject o = new JSONObject();
        o.put("protocol", Protocol.NAME).put("deviceId", identity.deviceId).put("name", config.deviceName)
         .put("platform", config.platform).put("model", config.model).put("appVersion", config.appVersion)
         .put("port", server.port()).put("pubKey", identity.pubKeyB64).put("fingerprint", identity.fingerprint)
         .put("requiresPassword", config.password != null && config.password.length() > 0)
         .put("acceptsPairing", config.acceptPairing);
        res.json(200, o);
    }

    private PeerStore.Peer authenticate(HttpRequest req, HttpResponse res) throws Exception {
        String dev = req.header(Protocol.H_DEVICE), time = req.header(Protocol.H_TIME),
               nonce = req.header(Protocol.H_NONCE), sig = req.header(Protocol.H_SIG);
        if (dev == null || time == null || nonce == null || sig == null) throw new HttpError(401, "unauthenticated", "Falta autenticación");
        if (peers.isBlocked(dev)) throw new HttpError(403, "blocked", "Dispositivo bloqueado");
        final PeerStore.Peer peer = peers.get(dev);
        if (peer == null) throw new HttpError(401, "not_paired", "Dispositivo no vinculado");
        long t;
        try { t = Long.parseLong(time); } catch (NumberFormatException e) { throw new HttpError(401, "bad_time", "hora inválida"); }
        if (Math.abs(System.currentTimeMillis() - t) > Protocol.CLOCK_SKEW_MS)
            throw new HttpError(401, "clock_skew", "La hora de los dispositivos difiere demasiado");
        String bodyHash;
        if (req.method.equals("PUT")) bodyHash = "STREAM";
        else {
            byte[] body = req.readBody(Protocol.MAX_JSON);
            bodyHash = Crypto.sha256Hex(body);
            req.body = replayBody(req, body);
        }
        byte[] expected = Crypto.hmac(peer.authKey(), Codec.utf8(
                Protocol.requestCanonical(req.method, req.rawTarget, time, nonce, bodyHash)));
        byte[] got;
        try { got = Codec.unb64(sig); } catch (IllegalArgumentException e) { got = new byte[0]; }
        if (!Crypto.equal(expected, got)) throw new HttpError(401, "bad_signature", "Firma inválida");
        synchronized (nonces) {
            long now = System.currentTimeMillis();
            for (Iterator<Map.Entry<String, Long>> it = nonces.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Long> e = it.next();
                if (now - e.getValue() > 2 * Protocol.CLOCK_SKEW_MS || nonces.size() > 20000) it.remove(); else break;
            }
            if (nonces.containsKey(dev + nonce)) throw new HttpError(401, "replay", "Petición repetida");
            nonces.put(dev + nonce, now);
        }
        req.authedDevice = dev;
        req.authNonce = nonce;
        final String n = nonce;
        res.signer = new HttpResponse.Signer() {
            @Override public String sign(int status, byte[] body) {
                return Codec.b64(Crypto.hmac(peer.authKey(), Codec.utf8(Protocol.responseCanonical(n, status, Crypto.sha256Hex(body)))));
            }
        };
        peers.touch(dev, req.remote.getHostAddress(), peer.port, null);
        return peer;
    }

    private static HttpRequest.Body replayBody(HttpRequest req, byte[] body) {
        return HttpRequest.Body.of(body);
    }

    private void stream(String id, HttpRequest req, HttpResponse res) throws Exception {
        String dev = req.q("d"), exp = req.q("e"), tok = req.q("t");
        if (dev == null || exp == null || tok == null) throw new HttpError(401, "unauthenticated", "token requerido");
        PeerStore.Peer peer = peers.get(dev);
        if (peer == null || peers.isBlocked(dev)) throw new HttpError(401, "not_paired", "Dispositivo no vinculado");
        long e;
        try { e = Long.parseLong(exp); } catch (NumberFormatException x) { throw new HttpError(401, "bad_token", "token inválido"); }
        if (e < System.currentTimeMillis() || e > System.currentTimeMillis() + Protocol.STREAM_TOKEN_MAX_MS + 60000)
            throw new HttpError(401, "expired", "token caducado");
        String expected = Protocol.streamToken(peer.authKey(), id, e);
        if (!Crypto.equal(Codec.utf8(expected), Codec.utf8(tok))) throw new HttpError(401, "bad_token", "token inválido");
        Library lib = library;
        if (lib == null || !config.libraryEnabled) throw new HttpError(403, "library_disabled", "Biblioteca no compartida");
        Library.Content c = lib.open(id);
        if (c == null) throw new HttpError(404, "not_found", "elemento no encontrado");
        long len = c.length(), start = 0, end = len - 1;
        int status = 200;
        String range = req.header("range");
        if (range != null && range.startsWith("bytes=") && range.indexOf(',') < 0) {
            String r = range.substring(6).trim();
            int dash = r.indexOf('-');
            try {
                if (dash == 0) { long suffix = Long.parseLong(r.substring(1)); start = Math.max(0, len - suffix); }
                else {
                    start = Long.parseLong(r.substring(0, dash));
                    if (dash < r.length() - 1) end = Math.min(end, Long.parseLong(r.substring(dash + 1)));
                }
            } catch (NumberFormatException x) { throw new HttpError(416, "bad_range", "rango inválido"); }
            if (start > end || start >= len) {
                res.header("Content-Range", "bytes */" + len);
                throw new HttpError(416, "bad_range", "rango fuera del archivo");
            }
            status = 206;
            res.header("Content-Range", "bytes " + start + "-" + end + "/" + len);
        }
        res.header("Accept-Ranges", "bytes");
        res.header("Content-Disposition", "inline; filename=\"" + c.name().replace("\"", "") + "\"");
        InputStream in = req.method.equals("HEAD") ? null : c.openAt(start);
        try {
            res.stream(status, c.mime(), end - start + 1, in == null ? new java.io.ByteArrayInputStream(new byte[0]) : in);
        } finally { FileUtil.closeQuietly(in); }
    }

    // ---------------------------------------------------------------- adaptadores

    private final class PairingHost implements PairingManager.Host {
        @Override public Identity identity() { return identity; }
        @Override public PeerStore peers() { return peers; }
        @Override public String deviceName() { return config.deviceName; }
        @Override public String platform() { return config.platform; }
        @Override public String model() { return config.model; }
        @Override public int httpPort() { return server.port(); }
        @Override public String password() { return config.password; }
        @Override public boolean acceptsPairing() { return config.acceptPairing; }
        @Override public void onPairingChanged(PairingSession s) { Listener l = listener; if (l != null) l.onPairingChanged(s); }
        @Override public void onPaired(PeerStore.Peer p) { Listener l = listener; if (l != null) l.onPaired(p); }
    }

    private final class TransferHost implements TransferManager.Host {
        @Override public PeerStore peers() { return peers; }
        @Override public WsClient client() { return client; }
        @Override public ReceiveStorage storage() { return storage; }
        @Override public String deviceName() { return config.deviceName; }
        @Override public int chunkSize() { return config.chunkSize; }
        @Override public boolean autoAccept(String peerId) { return config.autoAcceptPaired; }
        @Override public void onIncomingOffer(Transfer t) { Listener l = listener; if (l != null) l.onIncomingOffer(t); }
        @Override public void onTransferChanged(Transfer t) { Listener l = listener; if (l != null) l.onTransferChanged(t); }
        @Override public void onTransferFinished(Transfer t) { Listener l = listener; if (l != null) l.onTransferFinished(t); }
    }
}
