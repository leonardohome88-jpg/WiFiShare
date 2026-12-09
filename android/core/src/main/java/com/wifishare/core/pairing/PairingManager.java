package com.wifishare.core.pairing;

import com.wifishare.core.Codec;
import com.wifishare.core.Crypto;
import com.wifishare.core.Identity;
import com.wifishare.core.Log;
import com.wifishare.core.PeerStore;
import com.wifishare.core.Protocol;
import com.wifishare.core.WsClient;
import com.wifishare.core.http.HttpRequest;
import com.wifishare.core.http.HttpResponse;
import com.wifishare.core.http.HttpServer.HttpError;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Vinculación autorizada ECDH + SAS con compromiso de nonce (PROTOCOL.md §5). */
public final class PairingManager {
    private static final String TAG = "Pairing";

    public interface Host {
        Identity identity();
        PeerStore peers();
        String deviceName();
        String platform();
        String model();
        int httpPort();
        String password();          // null = sin contraseña
        boolean acceptsPairing();
        void onPairingChanged(PairingSession s);
        void onPaired(PeerStore.Peer p);
    }

    private final Host host;
    private final Map<String, PairingSession> sessions = new LinkedHashMap<String, PairingSession>();
    private final Map<String, Long> qrTokens = new LinkedHashMap<String, Long>();
    private final List<Long> recentRequests = new ArrayList<Long>();

    public PairingManager(Host host) { this.host = host; }

    // ============================ QR ============================

    /** Genera un token de un solo uso (5 min) para el código QR. */
    public synchronized String newQrToken() {
        cleanup();
        String tk = Codec.b64url(Crypto.random(12));
        qrTokens.put(tk, System.currentTimeMillis() + Protocol.QR_TOKEN_TTL_MS);
        return tk;
    }

    public String qrPayload(List<String> hosts, String token) {
        return "wifishare://pair?v=1&h=" + Codec.join(",", hosts) + "&p=" + host.httpPort()
                + "&id=" + host.identity().deviceId + "&fp=" + host.identity().fingerprint
                + "&tk=" + token + "&n=" + Codec.urlEncode(host.deviceName());
    }

    private synchronized boolean consumeQrToken(String tk) {
        if (tk == null || tk.length() == 0) return false;
        Long exp = qrTokens.remove(tk);
        return exp != null && exp > System.currentTimeMillis();
    }

    private synchronized void cleanup() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<String, Long>> it = qrTokens.entrySet().iterator(); it.hasNext(); )
            if (it.next().getValue() < now) it.remove();
        for (Iterator<PairingSession> it = sessions.values().iterator(); it.hasNext(); ) {
            PairingSession s = it.next();
            if (now - s.createdAt > Protocol.PAIRING_TTL_MS + 60000) it.remove();
            else if (!s.finished() && now - s.createdAt > Protocol.PAIRING_TTL_MS) {
                s.state = PairingSession.State.EXPIRED;
                host.onPairingChanged(s);
            }
        }
    }

    public synchronized List<PairingSession> active() {
        cleanup();
        List<PairingSession> l = new ArrayList<PairingSession>();
        for (PairingSession s : sessions.values()) if (!s.finished()) l.add(s);
        return l;
    }

    // ===================== lado servidor (B) =====================

    public void handleRequest(HttpRequest req, HttpResponse res) throws Exception {
        if (!host.acceptsPairing()) throw new HttpError(403, "pairing_disabled", "La vinculación está desactivada");
        synchronized (this) {
            long now = System.currentTimeMillis();
            for (Iterator<Long> it = recentRequests.iterator(); it.hasNext(); ) if (now - it.next() > 60000) it.remove();
            if (recentRequests.size() >= 5) throw new HttpError(429, "rate_limited", "Demasiadas solicitudes de vinculación");
            recentRequests.add(now);
        }
        JSONObject b = new JSONObject(new String(req.readBody(64 * 1024), Codec.UTF8));
        String pub = b.getString("pubKey");
        byte[] spki = Codec.unb64(pub);
        String devId = Crypto.deviceIdOf(spki);
        if (!devId.equals(b.optString("deviceId"))) throw new HttpError(400, "bad_identity", "deviceId no corresponde a la clave");
        if (devId.equals(host.identity().deviceId)) throw new HttpError(400, "self", "No puedes vincularte contigo mismo");
        if (host.peers().isBlocked(devId)) throw new HttpError(403, "blocked", "Dispositivo bloqueado");
        String pw = host.password();
        if (pw != null && pw.length() > 0) {
            String expected = Crypto.passwordProof(pw, pub, host.identity().pubKeyB64);
            String got = b.optString("passwordProof", "");
            if (!Crypto.equal(Codec.utf8(expected), Codec.utf8(got)))
                throw new HttpError(403, "bad_password", "Contraseña incorrecta");
        }
        PairingSession s = new PairingSession(Codec.b64url(Crypto.random(16)), true);
        s.peerDeviceId = devId;
        s.peerPubKey = pub;
        s.peerFingerprint = Crypto.fingerprintOf(spki);
        s.peerName = trim(b.optString("name", "Dispositivo"), 64);
        s.peerPlatform = trim(b.optString("platform", "?"), 16);
        s.peerModel = trim(b.optString("model", ""), 64);
        s.peerHost = req.remote.getHostAddress();
        s.peerPort = b.optInt("port", Protocol.HTTP_PORT);
        s.commit = Codec.unb64(b.getString("commit"));
        if (s.commit.length != 32) throw new HttpError(400, "bad_commit", "compromiso inválido");
        s.viaQr = consumeQrToken(b.optString("qrToken", null));
        s.nonceB = Crypto.random(16);
        s.z = host.identity().ecdhZ(pub);
        s.state = PairingSession.State.AWAITING_REVEAL;
        synchronized (this) { sessions.put(s.id, s); }
        JSONObject r = selfJson();
        r.put("pairingId", s.id).put("nonce", Codec.b64(s.nonceB)).put("status", "pending");
        res.json(200, r);
    }

    public void handleReveal(String id, HttpRequest req, HttpResponse res) throws Exception {
        PairingSession s = session(id, true);
        JSONObject b = new JSONObject(new String(req.readBody(4096), Codec.UTF8));
        byte[] nonceA = Codec.unb64(b.getString("nonce"));
        synchronized (s) {
            if (s.state != PairingSession.State.AWAITING_REVEAL) throw new HttpError(409, "bad_state", "estado inválido");
            if (!Crypto.equal(Crypto.sha256(nonceA), s.commit)) {
                s.state = PairingSession.State.FAILED;
                s.error = "Compromiso no válido";
                host.onPairingChanged(s);
                throw new HttpError(400, "bad_commit", "el nonce no coincide con el compromiso");
            }
            s.nonceA = nonceA;
            s.sas = Crypto.sas(s.z, s.nonceA, s.nonceB);
            s.masterKey = Crypto.masterKey(s.z, s.peerDeviceId, host.identity().deviceId);
            s.state = s.viaQr ? PairingSession.State.ACCEPTED : PairingSession.State.PENDING;
        }
        host.onPairingChanged(s);
        res.json(200, statusJson(s));
    }

    public void handleStatus(String id, HttpResponse res) throws Exception {
        cleanup();
        res.json(200, statusJson(session(id, true)));
    }

    public void handleFinish(String id, HttpRequest req, HttpResponse res) throws Exception {
        PairingSession s = session(id, true);
        JSONObject b = new JSONObject(new String(req.readBody(4096), Codec.UTF8));
        synchronized (s) {
            if (s.state != PairingSession.State.ACCEPTED) throw new HttpError(409, "bad_state", "La vinculación no fue aceptada");
            byte[] expected = Crypto.hmac(s.masterKey, Codec.utf8("WS1-CONFIRM-A\n" + s.id));
            if (!Crypto.equal(expected, Codec.unb64(b.optString("proof", "")))) {
                s.state = PairingSession.State.FAILED;
                s.error = "Prueba de clave inválida";
                host.onPairingChanged(s);
                throw new HttpError(403, "bad_proof", "prueba inválida");
            }
            s.state = PairingSession.State.PAIRED;
        }
        PeerStore.Peer p = host.peers().add(s.peerDeviceId, s.peerName, s.peerPlatform, s.peerModel, s.peerPubKey,
                s.masterKey, s.peerHost, s.peerPort);
        host.onPairingChanged(s);
        host.onPaired(p);
        res.json(200, new JSONObject().put("status", "paired"));
    }

    public void handleCancel(String id, HttpResponse res) throws Exception {
        PairingSession s = session(id, true);
        if (!s.finished()) {
            s.state = PairingSession.State.CANCELLED;
            host.onPairingChanged(s);
        }
        res.json(200, new JSONObject().put("status", "cancelled"));
    }

    /** Respuesta del usuario de B a la solicitud entrante. */
    public void respond(String id, boolean accept) {
        PairingSession s;
        synchronized (this) { s = sessions.get(id); }
        if (s == null) return;
        synchronized (s) {
            if (s.state != PairingSession.State.PENDING) return;
            s.state = accept ? PairingSession.State.ACCEPTED : PairingSession.State.REJECTED;
            s.localConfirmed = accept;
        }
        host.onPairingChanged(s);
    }

    private JSONObject statusJson(PairingSession s) throws Exception {
        JSONObject o = new JSONObject();
        String st;
        switch (s.state) {
            case ACCEPTED: st = "accepted"; break;
            case PAIRED: st = "paired"; break;
            case REJECTED: st = "rejected"; break;
            case EXPIRED: st = "expired"; break;
            case CANCELLED: st = "cancelled"; break;
            case FAILED: st = "failed"; break;
            default: st = "pending";
        }
        o.put("status", st);
        if (s.state == PairingSession.State.ACCEPTED || s.state == PairingSession.State.PAIRED)
            o.put("proof", Codec.b64(Crypto.hmac(s.masterKey, Codec.utf8("WS1-CONFIRM-B\n" + s.id))));
        return o;
    }

    private PairingSession session(String id, boolean incoming) throws HttpError {
        PairingSession s;
        synchronized (this) { s = sessions.get(id); }
        if (s == null || s.incoming != incoming) throw new HttpError(404, "unknown_pairing", "vinculación desconocida");
        return s;
    }

    JSONObject selfJson() throws Exception {
        Identity me = host.identity();
        return new JSONObject().put("deviceId", me.deviceId).put("name", host.deviceName())
                .put("platform", host.platform()).put("model", host.model()).put("pubKey", me.pubKeyB64)
                .put("port", host.httpPort());
    }

    private static String trim(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }

    // ===================== lado cliente (A) =====================

    /**
     * Inicia una vinculación saliente en un hilo propio. El progreso se notifica por
     * {@link Host#onPairingChanged}; si no hay QR, la UI debe llamar a {@link #confirmOutgoing}.
     *
     * @param expectedFp huella leída del QR (o null)
     * @param qrToken    token del QR (o null)
     */
    public PairingSession pairOutgoing(final String peerHost, final int port, final String expectedFp,
                                       final String qrToken, final String password) {
        final PairingSession s = new PairingSession("out-" + Codec.b64url(Crypto.random(9)), false);
        s.peerHost = peerHost;
        s.peerPort = port;
        synchronized (this) { sessions.put(s.id, s); }
        Thread t = new Thread(new Runnable() {
            @Override public void run() { runOutgoing(s, expectedFp, qrToken, password); }
        }, "ws-pair-out");
        t.setDaemon(true);
        t.start();
        return s;
    }

    /** El usuario de A confirma (o rechaza) que el código coincide. */
    public void confirmOutgoing(PairingSession s, boolean ok) {
        synchronized (s) {
            if (ok) s.localConfirmed = true;
            else if (!s.finished()) s.state = PairingSession.State.CANCELLED;
            s.notifyAll();
        }
        host.onPairingChanged(s);
    }

    private void fail(PairingSession s, PairingSession.State st, String msg) {
        s.state = st;
        s.error = msg;
        Log.i(TAG, "vinculación saliente: " + st + " " + msg);
        host.onPairingChanged(s);
    }

    private void runOutgoing(PairingSession s, String expectedFp, String qrToken, String password) {
        String remoteId = null;
        try {
            JSONObject info = WsClient.info(s.peerHost, s.peerPort);
            if (!Protocol.NAME.equals(info.optString("protocol"))) { fail(s, PairingSession.State.FAILED, "Versión de protocolo incompatible"); return; }
            String pubB = info.getString("pubKey");
            byte[] spkiB = Codec.unb64(pubB);
            s.peerFingerprint = Crypto.fingerprintOf(spkiB);
            s.peerDeviceId = Crypto.deviceIdOf(spkiB);
            s.peerName = info.optString("name");
            s.peerPlatform = info.optString("platform");
            s.peerModel = info.optString("model");
            if (expectedFp != null && !expectedFp.equalsIgnoreCase(s.peerFingerprint)) {
                fail(s, PairingSession.State.FAILED, "La huella del dispositivo no coincide con el código QR");
                return;
            }
            s.viaQr = expectedFp != null && qrToken != null;
            if (info.optBoolean("requiresPassword") && (password == null || password.length() == 0)) {
                fail(s, PairingSession.State.FAILED, "password_required");
                return;
            }
            Identity me = host.identity();
            s.nonceA = Crypto.random(16);
            JSONObject req = selfJson();
            req.put("commit", Codec.b64(Crypto.sha256(s.nonceA)));
            if (qrToken != null) req.put("qrToken", qrToken);
            if (password != null && password.length() > 0)
                req.put("passwordProof", Crypto.passwordProof(password, me.pubKeyB64, pubB));
            WsClient.Result r = WsClient.plain(s.peerHost, s.peerPort, "POST", "/api/v1/pair/request", req);
            if (!r.ok()) { fail(s, PairingSession.State.FAILED, r.errorMessage()); return; }
            if (!pubB.equals(r.json.optString("pubKey"))) { fail(s, PairingSession.State.FAILED, "Clave inconsistente"); return; }
            remoteId = r.json.getString("pairingId");
            s.nonceB = Codec.unb64(r.json.getString("nonce"));
            s.z = me.ecdhZ(pubB);
            s.masterKey = Crypto.masterKey(s.z, me.deviceId, s.peerDeviceId);
            s.sas = Crypto.sas(s.z, s.nonceA, s.nonceB);
            r = WsClient.plain(s.peerHost, s.peerPort, "POST", "/api/v1/pair/" + remoteId + "/reveal",
                    new JSONObject().put("nonce", Codec.b64(s.nonceA)));
            if (!r.ok()) { fail(s, PairingSession.State.FAILED, r.errorMessage()); return; }
            s.state = PairingSession.State.PENDING;
            if (s.viaQr) s.localConfirmed = true;
            host.onPairingChanged(s);

            String proofB = null;
            long deadline = System.currentTimeMillis() + Protocol.PAIRING_TTL_MS;
            while (true) {
                if (s.state == PairingSession.State.CANCELLED) {
                    WsClient.plain(s.peerHost, s.peerPort, "POST", "/api/v1/pair/" + remoteId + "/cancel", new JSONObject());
                    host.onPairingChanged(s);
                    return;
                }
                if (System.currentTimeMillis() > deadline) {
                    fail(s, PairingSession.State.EXPIRED, "Tiempo de espera agotado");
                    return;
                }
                if (proofB == null) {
                    r = WsClient.plain(s.peerHost, s.peerPort, "GET", "/api/v1/pair/" + remoteId, null);
                    String st = r.json == null ? "" : r.json.optString("status");
                    if ("rejected".equals(st)) { fail(s, PairingSession.State.REJECTED, "El otro dispositivo rechazó la vinculación"); return; }
                    if ("expired".equals(st) || "cancelled".equals(st) || "failed".equals(st) || !r.ok()) {
                        fail(s, PairingSession.State.FAILED, "La vinculación terminó: " + (st.length() > 0 ? st : r.errorMessage()));
                        return;
                    }
                    if ("accepted".equals(st)) {
                        byte[] expected = Crypto.hmac(s.masterKey, Codec.utf8("WS1-CONFIRM-B\n" + remoteId));
                        if (!Crypto.equal(expected, Codec.unb64(r.json.optString("proof", "")))) {
                            fail(s, PairingSession.State.FAILED, "Prueba de clave inválida (posible ataque)");
                            return;
                        }
                        proofB = "ok";
                        s.state = PairingSession.State.ACCEPTED;
                        host.onPairingChanged(s);
                    }
                }
                if (proofB != null && s.localConfirmed) break;
                synchronized (s) { s.wait(proofB == null ? 1000 : 500); }
            }
            r = WsClient.plain(s.peerHost, s.peerPort, "POST", "/api/v1/pair/" + remoteId + "/finish",
                    new JSONObject().put("proof", Codec.b64(Crypto.hmac(s.masterKey, Codec.utf8("WS1-CONFIRM-A\n" + remoteId)))));
            if (!r.ok()) { fail(s, PairingSession.State.FAILED, r.errorMessage()); return; }
            PeerStore.Peer p = host.peers().add(s.peerDeviceId, s.peerName, s.peerPlatform, s.peerModel, pubB,
                    s.masterKey, s.peerHost, s.peerPort);
            s.state = PairingSession.State.PAIRED;
            host.onPairingChanged(s);
            host.onPaired(p);
        } catch (Exception e) {
            Log.e(TAG, "vinculación saliente", e);
            if (remoteId != null) {
                try { WsClient.plain(s.peerHost, s.peerPort, "POST", "/api/v1/pair/" + remoteId + "/cancel", new JSONObject()); }
                catch (Exception ignored) {}
            }
            fail(s, PairingSession.State.FAILED, e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** Analiza el contenido de un QR de WiFi Share. Devuelve null si no es válido. */
    public static Map<String, String> parseQr(String text) {
        if (text == null || !text.startsWith("wifishare://pair?")) return null;
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (String kv : text.substring("wifishare://pair?".length()).split("&")) {
            int e = kv.indexOf('=');
            if (e > 0) m.put(kv.substring(0, e), Codec.urlDecode(kv.substring(e + 1)));
        }
        if (!m.containsKey("h") || !m.containsKey("fp")) return null;
        return m;
    }
}
