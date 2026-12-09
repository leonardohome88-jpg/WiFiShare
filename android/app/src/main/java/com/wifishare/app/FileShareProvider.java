package com.wifishare.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import com.wifishare.core.FileUtil;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Proveedor mínimo (equivalente a FileProvider, sin AndroidX) para abrir o compartir con otras
 * apps los archivos recibidos. Solo sirve archivos de las carpetas de la app, en modo lectura.
 */
public final class FileShareProvider extends ContentProvider {
    static final String AUTH = "com.wifishare.app.files";

    public static Uri uriFor(File f) { return Uri.parse("content://" + AUTH + "/f" + Uri.encode(f.getAbsolutePath(), "/")); }

    private File fileOf(Uri u) throws FileNotFoundException {
        String p = u.getPath();
        if (p == null || !p.startsWith("/f/")) throw new FileNotFoundException();
        File f;
        try { f = new File(p.substring(2)).getCanonicalFile(); } catch (IOException e) { throw new FileNotFoundException(); }
        Context c = getContext();
        if (c == null) throw new FileNotFoundException();
        String[] allowed = {AndroidStorage.root(c).getAbsolutePath(), c.getCacheDir().getAbsolutePath(), c.getFilesDir().getAbsolutePath()};
        boolean ok = false;
        for (String a : allowed) {
            try { if (f.getPath().startsWith(new File(a).getCanonicalPath())) ok = true; } catch (IOException ignored) {}
        }
        if (!ok || !f.isFile()) throw new FileNotFoundException("acceso no permitido");
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] proj, String sel, String[] args, String sort) {
        try {
            File f = fileOf(uri);
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        } catch (FileNotFoundException e) { return null; }
    }

    @Override public String getType(Uri uri) {
        try { return FileUtil.guessMime(fileOf(uri).getName()); } catch (FileNotFoundException e) { return null; }
    }

    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }

    /** Abre el archivo con la app adecuada del sistema. */
    public static void open(Context c, File f) {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(f), FileUtil.guessMime(f.getName()))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { c.startActivity(i); }
        catch (Exception e) { android.widget.Toast.makeText(c, "No hay ninguna app para abrir este tipo de archivo", android.widget.Toast.LENGTH_LONG).show(); }
    }

    /** Hoja "Compartir" de Android con el archivo. */
    public static void share(Context c, File f) {
        Intent i = new Intent(Intent.ACTION_SEND).setType(FileUtil.guessMime(f.getName()))
                .putExtra(Intent.EXTRA_STREAM, uriFor(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        c.startActivity(Intent.createChooser(i, "Compartir " + f.getName()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
