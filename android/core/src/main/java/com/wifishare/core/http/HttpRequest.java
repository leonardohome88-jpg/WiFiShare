package com.wifishare.core.http;

import com.wifishare.core.Codec;
import com.wifishare.core.FileUtil;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class HttpRequest {
    public String method, path, rawTarget, version;
    public final Map<String, String> headers = new HashMap<String, String>();
    public final Map<String, String> query = new HashMap<String, String>();
    public InetAddress remote;
    public Body body;
    /** Atributo que rellena el autenticador: deviceId del par verificado. */
    public String authedDevice;
    public String authNonce;

    public String header(String name) { return headers.get(name.toLowerCase(Locale.ROOT)); }

    public String q(String key) { return query.get(key); }

    public boolean keepAlive() {
        String c = header("connection");
        if ("HTTP/1.0".equals(version)) return c != null && c.equalsIgnoreCase("keep-alive");
        return c == null || !c.equalsIgnoreCase("close");
    }

    public byte[] readBody(int max) throws IOException { return FileUtil.readAll(body, max); }

    static HttpRequest parse(InputStream in, InetAddress remote) throws IOException {
        String line = readLine(in, 8192);
        while (line != null && line.length() == 0) line = readLine(in, 8192);
        if (line == null) return null;
        String[] parts = line.split(" ");
        if (parts.length != 3) throw new IOException("línea de petición inválida");
        HttpRequest r = new HttpRequest();
        r.method = parts[0].toUpperCase(Locale.ROOT);
        r.rawTarget = parts[1];
        r.version = parts[2];
        r.remote = remote;
        int total = 0;
        while (true) {
            String h = readLine(in, 8192);
            if (h == null) throw new EOFException();
            if (h.length() == 0) break;
            total += h.length();
            if (total > 16 * 1024) throw new IOException("cabeceras demasiado grandes");
            int c = h.indexOf(':');
            if (c <= 0) continue;
            r.headers.put(h.substring(0, c).trim().toLowerCase(Locale.ROOT), h.substring(c + 1).trim());
        }
        int qm = r.rawTarget.indexOf('?');
        r.path = Codec.urlDecode(qm < 0 ? r.rawTarget : r.rawTarget.substring(0, qm));
        if (qm >= 0) {
            for (String kv : r.rawTarget.substring(qm + 1).split("&")) {
                if (kv.length() == 0) continue;
                int e = kv.indexOf('=');
                if (e < 0) r.query.put(Codec.urlDecode(kv), "");
                else r.query.put(Codec.urlDecode(kv.substring(0, e)), Codec.urlDecode(kv.substring(e + 1)));
            }
        }
        String te = r.header("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) r.body = new Body(new ChunkedInputStream(in), -1);
        else {
            String cl = r.header("content-length");
            long len = 0;
            if (cl != null) {
                try { len = Long.parseLong(cl.trim()); } catch (NumberFormatException e) { throw new IOException("content-length inválido"); }
                if (len < 0) throw new IOException("content-length inválido");
            }
            r.body = new Body(in, len);
        }
        return r;
    }

    static String readLine(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(128);
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > max) throw new IOException("línea demasiado larga");
        }
        if (c < 0 && b.size() == 0) return null;
        return new String(b.toByteArray(), Codec.UTF8);
    }

    /** Cuerpo de la petición limitado a su longitud declarada (o decodificado si es chunked). */
    public static final class Body extends InputStream {
        private final InputStream in;
        private long remaining; // -1: chunked (el flujo interno marca el final)
        private boolean eof;

        /** Cuerpo ya leído en memoria (tras verificar la firma). */
        public static Body of(byte[] data) { return new Body(new java.io.ByteArrayInputStream(data), data.length); }

        Body(InputStream in, long length) {
            this.in = in;
            this.remaining = length;
            if (length == 0) eof = true;
        }

        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n <= 0 ? -1 : b[0] & 0xff;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (eof) return -1;
            if (remaining >= 0) len = (int) Math.min(len, remaining);
            int n = in.read(b, off, len);
            if (n < 0) {
                if (remaining > 0) throw new EOFException("cuerpo truncado");
                eof = true;
                return -1;
            }
            if (remaining >= 0) {
                remaining -= n;
                if (remaining == 0) eof = true;
            }
            return n;
        }

        /** Consume lo que quede (hasta {@code max}) para poder reutilizar la conexión. */
        boolean drain(long max) {
            try {
                byte[] buf = new byte[8192];
                long total = 0;
                int n;
                while (!eof && (n = read(buf, 0, buf.length)) > 0) {
                    total += n;
                    if (total > max) return false;
                }
                return true;
            } catch (IOException e) { return false; }
        }
    }
}
