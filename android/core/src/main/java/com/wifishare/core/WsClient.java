package com.wifishare.core;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Cliente HTTP del protocolo: peticiones abiertas, firmadas y subidas por streaming. */
public final class WsClient {
    private final Identity me;

    public WsClient(Identity me) { this.me = me; }

    public static final class Result {
        public final int status;
        public final JSONObject json;

        Result(int status, JSONObject json) {
            this.status = status;
            this.json = json;
        }

        public boolean ok() { return status >= 200 && status < 300; }

        public String errorCode() { return json == null ? "http_" + status : json.optString("error", "http_" + status); }

        public String errorMessage() { return json == null ? "HTTP " + status : json.optString("message", errorCode()); }
    }

    /** Excepción por respuesta no satisfactoria. */
    public static final class ApiException extends IOException {
        public final int status;
        public final String code;

        public ApiException(Result r) {
            super(r.errorMessage());
            status = r.status;
            code = r.errorCode();
        }
    }

    public interface BodyWriter { void write(OutputStream out) throws IOException; }

    public static String baseUrl(String host, int port) {
        if (host.indexOf(':') >= 0 && !host.startsWith("[")) host = "[" + host + "]";
        return "http://" + host + ":" + port;
    }

    private static HttpURLConnection open(String url, String method, int readTimeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(java.net.Proxy.NO_PROXY);
        c.setRequestMethod(method);
        c.setConnectTimeout(6000);
        c.setReadTimeout(readTimeout);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        return c;
    }

    // ----------------- peticiones sin firma -----------------

    public static JSONObject info(String host, int port) throws IOException {
        Result r = plain(host, port, "GET", "/api/v1/info", null);
        if (!r.ok()) throw new ApiException(r);
        return r.json;
    }

    public static Result plain(String host, int port, String method, String path, JSONObject body) throws IOException {
        HttpURLConnection c = open(baseUrl(host, port) + path, method, 15000);
        try {
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] b = Codec.utf8(body.toString());
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(b.length);
                OutputStream o = c.getOutputStream();
                o.write(b);
                o.close();
            }
            int st = c.getResponseCode();
            return new Result(st, readJson(c, st));
        } catch (org.json.JSONException e) {
            throw new IOException("respuesta JSON inválida");
        } finally { c.disconnect(); }
    }

    private static JSONObject readJson(HttpURLConnection c, int st) throws IOException, org.json.JSONException {
        byte[] b = readBytes(c, st);
        if (b.length == 0) return new JSONObject();
        return new JSONObject(new String(b, Codec.UTF8));
    }

    private static byte[] readBytes(HttpURLConnection c, int st) throws IOException {
        InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) return new byte[0];
        try { return FileUtil.readAll(in, Protocol.MAX_JSON); } finally { in.close(); }
    }

    // ----------------- peticiones firmadas -----------------

    private static final class Signed {
        String nonce;
    }

    private Signed sign(HttpURLConnection c, PeerStore.Peer peer, String method, String pathAndQuery, String bodyHash) {
        String time = String.valueOf(System.currentTimeMillis());
        Signed s = new Signed();
        s.nonce = Codec.b64url(Crypto.random(16));
        String sig = Codec.b64(Crypto.hmac(peer.authKey(), Codec.utf8(
                Protocol.requestCanonical(method, pathAndQuery, time, s.nonce, bodyHash))));
        c.setRequestProperty(Protocol.H_DEVICE, me.deviceId);
        c.setRequestProperty(Protocol.H_TIME, time);
        c.setRequestProperty(Protocol.H_NONCE, s.nonce);
        c.setRequestProperty(Protocol.H_SIG, sig);
        return s;
    }

    private static String hostOf(PeerStore.Peer peer) throws IOException {
        if (peer.host == null) throw new IOException("Dispositivo no disponible en la red");
        return peer.host;
    }

    public Result signed(PeerStore.Peer peer, String method, String pathAndQuery, JSONObject body) throws IOException {
        byte[] b = body == null ? new byte[0] : Codec.utf8(body.toString());
        HttpURLConnection c = open(baseUrl(hostOf(peer), peer.port) + pathAndQuery, method, 20000);
        try {
            c.setRequestProperty("Accept", "application/json");
            Signed s = sign(c, peer, method, pathAndQuery, Crypto.sha256Hex(b));
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(b.length);
                OutputStream o = c.getOutputStream();
                o.write(b);
                o.close();
            }
            int st = c.getResponseCode();
            byte[] resp = readBytes(c, st);
            verifyResponse(peer, c, s.nonce, st, resp);
            JSONObject j = resp.length == 0 ? new JSONObject() : new JSONObject(new String(resp, Codec.UTF8));
            return new Result(st, j);
        } catch (org.json.JSONException e) {
            throw new IOException("respuesta JSON inválida");
        } finally { c.disconnect(); }
    }

    public JSONObject signedOk(PeerStore.Peer peer, String method, String path, JSONObject body) throws IOException {
        Result r = signed(peer, method, path, body);
        if (!r.ok()) throw new ApiException(r);
        return r.json;
    }

    private static void verifyResponse(PeerStore.Peer peer, HttpURLConnection c, String nonce, int st, byte[] body) throws IOException {
        if (st < 200 || st >= 300) return; // los errores de autenticación no pueden ir firmados
        String sig = c.getHeaderField(Protocol.H_SIG);
        if (sig == null) throw new IOException("respuesta sin firma");
        byte[] expected = Crypto.hmac(peer.authKey(), Codec.utf8(
                Protocol.responseCanonical(nonce, st, Crypto.sha256Hex(body))));
        if (!Crypto.equal(expected, Codec.unb64(sig))) throw new IOException("firma de respuesta inválida");
    }

    /** PUT en streaming (chunked) para los datos cifrados de un archivo. */
    public Result putStream(PeerStore.Peer peer, String pathAndQuery, String saltB64, int chunk, BodyWriter writer)
            throws IOException {
        HttpURLConnection c = open(baseUrl(hostOf(peer), peer.port) + pathAndQuery, "PUT", Protocol.SOCKET_TIMEOUT_MS * 2);
        try {
            Signed s = sign(c, peer, "PUT", pathAndQuery, "STREAM");
            c.setRequestProperty(Protocol.H_SALT, saltB64);
            c.setRequestProperty(Protocol.H_CHUNK, String.valueOf(chunk));
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.setDoOutput(true);
            c.setChunkedStreamingMode(64 * 1024);
            OutputStream o = c.getOutputStream();
            try {
                writer.write(o);
            } finally {
                o.close();
            }
            int st = c.getResponseCode();
            byte[] resp = readBytes(c, st);
            verifyResponse(peer, c, s.nonce, st, resp);
            JSONObject j = resp.length == 0 ? new JSONObject() : new JSONObject(new String(resp, Codec.UTF8));
            return new Result(st, j);
        } catch (org.json.JSONException e) {
            throw new IOException("respuesta JSON inválida");
        } finally { c.disconnect(); }
    }

    /** GET firmado de contenido binario (miniaturas). */
    public byte[] getBytes(PeerStore.Peer peer, String pathAndQuery, int max) throws IOException {
        HttpURLConnection c = open(baseUrl(hostOf(peer), peer.port) + pathAndQuery, "GET", 20000);
        try {
            sign(c, peer, "GET", pathAndQuery, Crypto.sha256Hex(new byte[0]));
            int st = c.getResponseCode();
            if (st != 200) throw new IOException("HTTP " + st);
            InputStream in = c.getInputStream();
            try { return FileUtil.readAll(in, max); } finally { in.close(); }
        } finally { c.disconnect(); }
    }

    /** URL de streaming con token HMAC (para reproductores que no firman cabeceras). */
    public String streamUrl(PeerStore.Peer peer, String itemId, long validMs) throws IOException {
        long exp = System.currentTimeMillis() + Math.min(validMs, Protocol.STREAM_TOKEN_MAX_MS);
        return baseUrl(hostOf(peer), peer.port) + "/api/v1/stream/" + Codec.urlEncode(itemId)
                + "?d=" + me.deviceId + "&e=" + exp + "&t=" + Protocol.streamToken(peer.authKey(), itemId, exp);
    }
}
