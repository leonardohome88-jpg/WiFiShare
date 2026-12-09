package com.wifishare.core.http;

import com.wifishare.core.Codec;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

public final class HttpResponse {
    private final OutputStream out;
    private final HttpRequest req;
    private final Map<String, String> headers = new LinkedHashMap<String, String>();
    private boolean committed, closeAfter;

    /** Firmante opcional de respuestas JSON (lo instala el autenticador). */
    public interface Signer { String sign(int status, byte[] body); }
    public Signer signer;

    HttpResponse(OutputStream out, HttpRequest req) {
        this.out = out;
        this.req = req;
    }

    public boolean committed() { return committed; }
    boolean closeAfter() { return closeAfter; }

    public HttpResponse header(String k, String v) { headers.put(k, v); return this; }

    public void json(int status, JSONObject body) throws IOException {
        byte[] b = Codec.utf8(body.toString());
        if (signer != null) headers.put("X-WS-Signature", signer.sign(status, b));
        bytes(status, "application/json; charset=utf-8", b);
    }

    public void error(int status, String code, String message) throws IOException {
        JSONObject o = new JSONObject();
        try { o.put("error", code).put("message", message == null ? "" : message); } catch (Exception ignored) {}
        json(status, o);
    }

    public void bytes(int status, String contentType, byte[] body) throws IOException {
        writeHead(status, contentType, body.length);
        if (!"HEAD".equals(req.method)) out.write(body);
        out.flush();
    }

    /** Envía {@code length} bytes desde {@code in} en bloques, sin cargarlos en memoria. */
    public void stream(int status, String contentType, long length, InputStream in) throws IOException {
        writeHead(status, contentType, length);
        if (!"HEAD".equals(req.method)) {
            byte[] buf = new byte[64 * 1024];
            long left = length;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) { closeAfter = true; break; }
                out.write(buf, 0, n);
                left -= n;
            }
        }
        out.flush();
    }

    private void writeHead(int status, String contentType, long length) throws IOException {
        if (committed) throw new IllegalStateException("respuesta ya enviada");
        committed = true;
        StringBuilder sb = new StringBuilder(256);
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n");
        sb.append("Content-Type: ").append(contentType).append("\r\n");
        sb.append("Content-Length: ").append(length).append("\r\n");
        sb.append("Server: WiFiShare\r\n");
        if (closeAfter || !req.keepAlive()) sb.append("Connection: close\r\n");
        for (Map.Entry<String, String> h : headers.entrySet())
            sb.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        sb.append("\r\n");
        out.write(Codec.utf8(sb.toString()));
    }

    public void closeConnection() { closeAfter = true; }

    static String reason(int s) {
        switch (s) {
            case 200: return "OK";
            case 202: return "Accepted";
            case 206: return "Partial Content";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
            case 410: return "Gone";
            case 413: return "Payload Too Large";
            case 416: return "Range Not Satisfiable";
            case 429: return "Too Many Requests";
            case 503: return "Service Unavailable";
            default: return s < 400 ? "OK" : "Error";
        }
    }
}
