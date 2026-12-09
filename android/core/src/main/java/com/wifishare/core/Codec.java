package com.wifishare.core;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;

/**
 * Codificaciones portables (Base64, hex, enteros big-endian).
 * Se implementan aquí porque java.util.Base64 no existe en Android &lt; 8 (API 26).
 */
public final class Codec {
    private Codec() {}

    public static final Charset UTF8 = Charset.forName("UTF-8");

    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final char[] B64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
    private static final int[] DEC = new int[128];

    static {
        for (int i = 0; i < DEC.length; i++) DEC[i] = -1;
        for (int i = 0; i < 64; i++) {
            DEC[B64[i]] = i;
            DEC[B64URL[i]] = i;
        }
    }

    public static String b64(byte[] data) { return encode(data, B64, true); }

    public static String b64url(byte[] data) { return encode(data, B64URL, false); }

    private static String encode(byte[] d, char[] alphabet, boolean pad) {
        StringBuilder sb = new StringBuilder((d.length + 2) / 3 * 4);
        int i = 0;
        while (i + 3 <= d.length) {
            int v = ((d[i] & 0xff) << 16) | ((d[i + 1] & 0xff) << 8) | (d[i + 2] & 0xff);
            sb.append(alphabet[(v >> 18) & 63]).append(alphabet[(v >> 12) & 63])
              .append(alphabet[(v >> 6) & 63]).append(alphabet[v & 63]);
            i += 3;
        }
        int rest = d.length - i;
        if (rest == 1) {
            int v = (d[i] & 0xff) << 16;
            sb.append(alphabet[(v >> 18) & 63]).append(alphabet[(v >> 12) & 63]);
            if (pad) sb.append("==");
        } else if (rest == 2) {
            int v = ((d[i] & 0xff) << 16) | ((d[i + 1] & 0xff) << 8);
            sb.append(alphabet[(v >> 18) & 63]).append(alphabet[(v >> 12) & 63]).append(alphabet[(v >> 6) & 63]);
            if (pad) sb.append('=');
        }
        return sb.toString();
    }

    /** Decodifica Base64 estándar o url-safe, con o sin relleno. */
    public static byte[] unb64(String s) {
        if (s == null) throw new IllegalArgumentException("base64 nulo");
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length() * 3 / 4);
        int acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') break;
            if (c == '\n' || c == '\r' || c == ' ') continue;
            int v = c < 128 ? DEC[c] : -1;
            if (v < 0) throw new IllegalArgumentException("base64 inválido");
            acc = (acc << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((acc >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static String hex(byte[] d) { return hex(d, 0, d.length); }

    public static String hex(byte[] d, int off, int len) {
        char[] c = new char[len * 2];
        for (int i = 0; i < len; i++) {
            int b = d[off + i] & 0xff;
            c[i * 2] = HEX[b >> 4];
            c[i * 2 + 1] = HEX[b & 15];
        }
        return new String(c);
    }

    public static byte[] unhex(String s) {
        if (s.length() % 2 != 0) throw new IllegalArgumentException("hex inválido");
        byte[] r = new byte[s.length() / 2];
        for (int i = 0; i < r.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16), lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("hex inválido");
            r[i] = (byte) ((hi << 4) | lo);
        }
        return r;
    }

    public static void writeU32(OutputStream out, int v) throws IOException {
        out.write((v >>> 24) & 0xff);
        out.write((v >>> 16) & 0xff);
        out.write((v >>> 8) & 0xff);
        out.write(v & 0xff);
    }

    /** Lee un u32 big-endian. Devuelve -1 si el flujo termina limpiamente antes del primer byte. */
    public static long readU32OrEof(InputStream in) throws IOException {
        int a = in.read();
        if (a < 0) return -1;
        int b = in.read(), c = in.read(), d = in.read();
        if ((b | c | d) < 0) throw new EOFException("trama truncada");
        return ((long) a << 24) | ((long) b << 16) | ((long) c << 8) | d;
    }

    public static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        while (len > 0) {
            int n = in.read(buf, off, len);
            if (n < 0) throw new EOFException("fin de flujo inesperado");
            off += n;
            len -= n;
        }
    }

    public static byte[] u64be(long v) {
        byte[] b = new byte[8];
        for (int i = 7; i >= 0; i--) { b[i] = (byte) v; v >>>= 8; }
        return b;
    }

    public static byte[] utf8(String s) { return s.getBytes(UTF8); }

    public static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    public static String urlEncode(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException e) { throw new RuntimeException(e); }
    }

    public static String urlDecode(String s) {
        try { return java.net.URLDecoder.decode(s, "UTF-8"); }
        catch (Exception e) { return s; }
    }

    /** Une cadenas (String.join requiere API 26). */
    public static String join(String sep, Iterable<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }
}
