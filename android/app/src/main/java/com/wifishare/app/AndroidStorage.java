package com.wifishare.app;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;

import com.wifishare.core.FileUtil;
import com.wifishare.core.transfer.ReceiveStorage;

import java.io.File;

/**
 * Carpeta de recepción: Descargas/WiFiShare (visible para el usuario y la galería) o, si no
 * hay acceso, la carpeta privada de la app. Organiza por categorías o respeta las carpetas enviadas.
 */
public final class AndroidStorage implements ReceiveStorage {
    private final Context ctx;

    public AndroidStorage(Context c) { this.ctx = c.getApplicationContext(); }

    /** Carpeta raíz donde se guardan los archivos recibidos. */
    public static File root(Context c) {
        if (App.prefs().destination() == 0 && publicWritable(c)) {
            File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "WiFiShare");
            if ((d.exists() || d.mkdirs()) && probe(d)) return d;
        }
        File ext = c.getExternalFilesDir(null);
        File d = new File(ext != null ? ext : c.getFilesDir(), "WiFiShare");
        d.mkdirs();
        return d;
    }

    private static File probed;

    /** Comprueba una vez por carpeta que realmente se puede escribir (evita fallos a mitad de transferencia). */
    private static synchronized boolean probe(File d) {
        if (d.equals(probed)) return true;
        File f = new File(d, ".wsprobe");
        try {
            if (f.exists() || f.createNewFile()) { f.delete(); probed = d; return true; }
        } catch (Exception ignored) { }
        return false;
    }

    /** Android 11+: la app crea sus propios archivos en Descargas sin permiso; 6–10 requiere WRITE_EXTERNAL_STORAGE. */
    static boolean publicWritable(Context c) {
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) return false;
        if (Build.VERSION.SDK_INT >= 30 || Build.VERSION.SDK_INT < 23) return true;
        return c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    @Override public File partialDir() { return new File(root(ctx), ".parciales"); }

    @Override public File destinationDir(String[] relDirs, String name, String mime, String senderName) {
        File base = root(ctx);
        if (relDirs.length > 0) {
            // Carpeta enviada: se conserva su estructura.
            File d = base;
            for (String s : relDirs) d = new File(d, s);
            return d;
        }
        return App.prefs().organize() ? new File(base, FileUtil.category(name, mime)) : base;
    }

    @Override public void onSaved(File file, String mime) {
        MediaScannerConnection.scanFile(ctx, new String[]{file.getAbsolutePath()}, new String[]{mime}, null);
    }
}
