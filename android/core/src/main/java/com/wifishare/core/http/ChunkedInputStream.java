package com.wifishare.core.http;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/** Decodificador de Transfer-Encoding: chunked (RFC 7230 §4.1). */
final class ChunkedInputStream extends InputStream {
    private final InputStream in;
    private long chunkLeft = 0;
    private boolean done;

    ChunkedInputStream(InputStream in) { this.in = in; }

    @Override public int read() throws IOException {
        byte[] b = new byte[1];
        int n = read(b, 0, 1);
        return n <= 0 ? -1 : b[0] & 0xff;
    }

    @Override public int read(byte[] b, int off, int len) throws IOException {
        if (done) return -1;
        if (chunkLeft == 0) {
            String line = HttpRequest.readLine(in, 1024);
            if (line == null) throw new EOFException("chunk truncado");
            int semi = line.indexOf(';');
            String hex = (semi >= 0 ? line.substring(0, semi) : line).trim();
            try { chunkLeft = Long.parseLong(hex, 16); }
            catch (NumberFormatException e) { throw new IOException("tamaño de chunk inválido"); }
            if (chunkLeft == 0) {
                // trailers
                String t;
                do { t = HttpRequest.readLine(in, 8192); } while (t != null && t.length() > 0);
                done = true;
                return -1;
            }
        }
        int n = in.read(b, off, (int) Math.min(len, chunkLeft));
        if (n < 0) throw new EOFException("chunk truncado");
        chunkLeft -= n;
        if (chunkLeft == 0) HttpRequest.readLine(in, 16); // CRLF final del chunk
        return n;
    }
}
