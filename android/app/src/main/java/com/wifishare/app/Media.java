package com.wifishare.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.LruCache;

import com.wifishare.core.Codec;
import com.wifishare.core.Crypto;
import com.wifishare.core.FileUtil;
import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.library.Library;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Acceso a la biblioteca multimedia local y remota: miniaturas con caché en memoria limitada,
 * descarga por streaming (bloques de 64 KiB, nunca el archivo completo en RAM) y copia
 * byte a byte del original, sin recomprimir.
 */
final class Media {
    private Media() {}

    /** Lista compartida entre la biblioteca y los visores (evita pasar listas grandes por Intent). */
    static String sessionPeer;          // null = este dispositivo
    static List<Library.Item> sessionItems = new ArrayList<Library.Item>();

    static final ExecutorService pool = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(
            (int) Math.min(Runtime.getRuntime().maxMemory() / 12, 24L * 1024 * 1024)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    static Bitmap cachedThumb(String key) { return thumbs.get(key); }

    /** Miniatura JPEG del elemento (local: MediaStore; remota: GET /library/{id}/thumb). */
    static Bitmap thumb(Context c, String peer, Library.Item it) {
        String key = (peer == null ? "local" : peer) + "/" + it.id;
        Bitmap b = thumbs.get(key);
        if (b != null) return b;
        try {
            byte[] jpg;
            if (peer == null) {
                MediaLibrary ml = new MediaLibrary(c);
                jpg = ml.thumbnail(it.id);
                if (jpg == null && "image".equals(it.kind)) {
                    Uri u = ml.localUri(it.id);
                    if (u != null) b = decodeSampled(c, u, 240);
                }
            } else {
                WiFiShareNode n = App.node();
                jpg = n == null ? null : n.remoteThumbnail(peer, it.id);
            }
            if (b == null && jpg != null) b = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
        } catch (Exception ignored) {}
        if (b != null) thumbs.put(key, b);
        return b;
    }

    /** Decodifica una imagen reducida (para mostrarla) sin tocar el archivo original. */
    static Bitmap decodeSampled(Context c, Uri u, int maxSide) {
        InputStream in = null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            in = open(c, u);
            BitmapFactory.decodeStream(in, null, o);
            in.close();
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            in = open(c, u);
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable e) {
            return null;
        } finally { FileUtil.closeQuietly(in); }
    }

    static InputStream open(Context c, Uri u) throws IOException {
        if ("file".equals(u.getScheme())) return new FileInputStream(u.getPath());
        InputStream in = c.getContentResolver().openInputStream(u);
        if (in == null) throw new IOException("no disponible");
        return in;
    }

    interface Progress { void on(long done, long total); }

    /** Archivo temporal con el original remoto (para ver imágenes y compartirlas). Reutiliza la caché. */
    static File fetchToCache(Context c, String peer, Library.Item it, Progress p) throws Exception {
        File dir = new File(c.getCacheDir(), "media");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("sin espacio en caché");
        String h = Codec.hex(Crypto.sha256(Codec.utf8(peer + "/" + it.id)), 0, 10);
        File f = new File(dir, h + "-" + FileUtil.sanitizeName(it.name));
        if (f.isFile() && f.length() == it.size) { f.setLastModified(System.currentTimeMillis()); return f; }
        trimCache(dir, 400L * 1024 * 1024);
        File part = new File(dir, f.getName() + ".part");
        download(peer, it, part, p);
        if (!part.renameTo(f)) throw new IOException("no se pudo guardar");
        return f;
    }

    /** Guarda el original en la carpeta de recibidos (organizada por tipo) sin pérdida de calidad. */
    static File saveToReceived(Context c, String peer, Library.Item it, Progress p) throws Exception {
        File base = AndroidStorage.root(c);
        File dir = App.prefs().organize() ? new File(base, FileUtil.category(it.name, it.mime)) : base;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No se puede crear " + dir);
        File dst = FileUtil.uniqueFile(dir, FileUtil.sanitizeName(it.name));
        File cached = new File(new File(c.getCacheDir(), "media"),
                Codec.hex(Crypto.sha256(Codec.utf8(peer + "/" + it.id)), 0, 10) + "-" + FileUtil.sanitizeName(it.name));
        File part = new File(dst.getPath() + ".part");
        if (cached.isFile() && cached.length() == it.size) copy(cached, part);
        else download(peer, it, part, p);
        if (!part.renameTo(dst)) throw new IOException("no se pudo guardar");
        android.media.MediaScannerConnection.scanFile(c, new String[]{dst.getAbsolutePath()}, new String[]{it.mime}, null);
        return dst;
    }

    private static void download(String peer, Library.Item it, File out, Progress p) throws Exception {
        WiFiShareNode n = App.node();
        if (n == null) throw new IOException("servicio no iniciado");
        HttpURLConnection con = (HttpURLConnection) new URL(n.streamUrl(peer, it.id)).openConnection(Proxy.NO_PROXY);
        con.setConnectTimeout(8000);
        con.setReadTimeout(30000);
        try {
            if (con.getResponseCode() != 200) throw new IOException("HTTP " + con.getResponseCode());
            long total = con.getContentLength() > 0 ? con.getContentLength() : it.size;
            InputStream in = con.getInputStream();
            OutputStream o = new FileOutputStream(out);
            try {
                byte[] buf = new byte[64 * 1024];
                long done = 0, lastP = 0;
                int r;
                while ((r = in.read(buf)) > 0) {
                    o.write(buf, 0, r);
                    done += r;
                    if (p != null && done - lastP > 256 * 1024) { lastP = done; p.on(done, total); }
                }
                if (it.size > 0 && done != it.size) throw new IOException("descarga incompleta");
            } finally { o.close(); in.close(); }
        } catch (Exception e) {
            out.delete();
            throw e;
        } finally { con.disconnect(); }
    }

    private static void copy(File a, File b) throws IOException {
        InputStream in = new FileInputStream(a);
        OutputStream o = new FileOutputStream(b);
        try {
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
        } finally { o.close(); in.close(); }
    }

    private static void trimCache(File dir, long max) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        Arrays.sort(fs, new Comparator<File>() {
            @Override public int compare(File x, File y) { return x.lastModified() < y.lastModified() ? -1 : x.lastModified() > y.lastModified() ? 1 : 0; }
        });
        long total = 0;
        for (File f : fs) total += f.length();
        for (File f : fs) {
            if (total <= max) break;
            total -= f.length();
            f.delete();
        }
    }

    static String durationLabel(long ms) { return ms <= 0 ? "" : Ui.clock(ms); }
}
