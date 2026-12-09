package com.wifishare.core.http;

import com.wifishare.core.Codec;
import com.wifishare.core.Log;
import com.wifishare.core.Protocol;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Servidor HTTP/1.1 mínimo y sin dependencias (válido en Android 5 y en JVM).
 * Keep-alive, cuerpos con Content-Length o chunked, sin cargar cuerpos grandes en memoria.
 */
public final class HttpServer {
    public interface Handler { void handle(HttpRequest req, HttpResponse res) throws Exception; }

    private static final String TAG = "HttpServer";
    private final Handler handler;
    private final ThreadPoolExecutor pool;
    private final Set<Socket> open = Collections.synchronizedSet(new HashSet<Socket>());
    private ServerSocket server;
    private Thread acceptThread;
    private volatile boolean running;
    private int port;

    public HttpServer(Handler handler, int maxThreads) {
        this.handler = handler;
        this.pool = new ThreadPoolExecutor(0, maxThreads, 30, TimeUnit.SECONDS, new SynchronousQueue<Runnable>(),
                new java.util.concurrent.ThreadFactory() {
                    int n;
                    @Override public synchronized Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "ws-http-" + (++n));
                        t.setDaemon(true);
                        return t;
                    }
                });
    }

    /** Intenta el puerto preferido y, si está ocupado, los siguientes del rango. */
    public synchronized int start(int preferredPort, int maxPort) throws IOException {
        IOException last = null;
        for (int p = preferredPort; p <= maxPort; p++) {
            try {
                ServerSocket ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(p), 64);
                server = ss;
                port = p;
                break;
            } catch (IOException e) { last = e; }
        }
        if (server == null) throw last != null ? last : new IOException("sin puerto libre");
        running = true;
        acceptThread = new Thread(new Runnable() { @Override public void run() { acceptLoop(); } }, "ws-http-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        Log.i(TAG, "escuchando en el puerto " + port);
        return port;
    }

    public int port() { return port; }

    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        synchronized (open) {
            for (Socket s : open) try { s.close(); } catch (IOException ignored) {}
            open.clear();
        }
        pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket s = server.accept();
                if (!Protocol.isLocalAddress(s.getInetAddress())) {
                    Log.w(TAG, "conexión rechazada desde dirección no local " + s.getInetAddress());
                    s.close();
                    continue;
                }
                try {
                    pool.execute(new Runnable() { @Override public void run() { serve(s); } });
                } catch (java.util.concurrent.RejectedExecutionException rex) {
                    s.close();
                }
            } catch (IOException e) {
                if (running) Log.w(TAG, "accept: " + e);
            }
        }
    }

    private void serve(Socket s) {
        open.add(s);
        try {
            s.setSoTimeout(Protocol.SOCKET_TIMEOUT_MS);
            s.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(s.getInputStream(), 64 * 1024);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 64 * 1024);
            while (running) {
                HttpRequest req = HttpRequest.parse(in, s.getInetAddress());
                if (req == null) break;
                HttpResponse res = new HttpResponse(out, req);
                boolean keepAlive = req.keepAlive();
                try {
                    if (req.header("expect") != null && req.header("expect").equalsIgnoreCase("100-continue")) {
                        out.write(Codec.utf8("HTTP/1.1 100 Continue\r\n\r\n"));
                        out.flush();
                    }
                    handler.handle(req, res);
                } catch (SocketException e) {
                    break;
                } catch (HttpError e) {
                    if (!res.committed()) res.error(e.status, e.code, e.getMessage());
                    else keepAlive = false;
                } catch (Exception e) {
                    Log.e(TAG, req.method + " " + req.path, e);
                    if (!res.committed()) res.error(500, "internal", String.valueOf(e.getMessage()));
                    else keepAlive = false;
                }
                if (!res.committed()) res.error(404, "not_found", "ruta desconocida");
                out.flush();
                if (!keepAlive || res.closeAfter() || !req.body.drain(1024 * 1024)) break;
            }
        } catch (IOException ignored) {
        } finally {
            open.remove(s);
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    /** Error HTTP con código de protocolo. */
    public static final class HttpError extends Exception {
        public final int status;
        public final String code;

        public HttpError(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }
}
