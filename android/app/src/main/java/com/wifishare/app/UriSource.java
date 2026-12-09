package com.wifishare.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import com.wifishare.core.FileUtil;
import com.wifishare.core.transfer.Transfer;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** Origen de envío basado en URIs content:// (selector de archivos, carpetas y "Compartir"). */
public final class UriSource implements Transfer.Source {
    private final Context ctx;
    private final Uri uri;
    private final String name, relPath, mime;
    private final long size, mtime;

    private UriSource(Context c, Uri uri, String name, String relPath, long size, String mime, long mtime) {
        this.ctx = c.getApplicationContext();
        this.uri = uri;
        this.name = name;
        this.relPath = relPath;
        this.size = size;
        this.mime = mime;
        this.mtime = mtime;
    }

    /** Archivo individual (ACTION_OPEN_DOCUMENT / ACTION_SEND). Devuelve null si no se puede leer. */
    public static UriSource of(Context c, Uri uri) {
        ContentResolver cr = c.getContentResolver();
        String name = null;
        long size = -1;
        if ("file".equals(uri.getScheme())) {
            java.io.File f = new java.io.File(uri.getPath());
            return new UriSource(c, uri, f.getName(), f.getName(), f.length(), FileUtil.guessMime(f.getName()), f.lastModified());
        }
        Cursor cur = null;
        try {
            cur = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null);
            if (cur != null && cur.moveToFirst()) {
                name = cur.getString(0);
                if (!cur.isNull(1)) size = cur.getLong(1);
            }
        } catch (Exception ignored) {
        } finally { if (cur != null) cur.close(); }
        if (size < 0) size = statSize(c, uri);
        if (size < 0) return null;
        if (name == null) name = uri.getLastPathSegment() == null ? "archivo" : uri.getLastPathSegment();
        String mime = cr.getType(uri);
        return new UriSource(c, uri, name, name, size, mime == null ? FileUtil.guessMime(name) : mime, System.currentTimeMillis());
    }

    private static long statSize(Context c, Uri uri) {
        try {
            android.os.ParcelFileDescriptor p = c.getContentResolver().openFileDescriptor(uri, "r");
            if (p == null) return -1;
            long s = p.getStatSize();
            p.close();
            return s;
        } catch (Exception e) { return -1; }
    }

    /** Recorre una carpeta elegida con ACTION_OPEN_DOCUMENT_TREE (Android 5+) conservando la estructura. */
    public static void addTree(Context c, Uri tree, List<Transfer.Source> out) {
        String docId = DocumentsContract.getTreeDocumentId(tree);
        String rootName = "Carpeta";
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(DocumentsContract.buildDocumentUriUsingTree(tree, docId),
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) rootName = cur.getString(0);
        } catch (Exception ignored) {
        } finally { if (cur != null) cur.close(); }
        walk(c, tree, docId, rootName, out, 0);
    }

    private static void walk(Context c, Uri tree, String docId, String prefix, List<Transfer.Source> out, int depth) {
        if (depth > 12 || out.size() > 50000) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null);
            if (cur == null) return;
            while (cur.moveToNext()) {
                String id = cur.getString(0), name = cur.getString(1), mime = cur.getString(2);
                if (name == null || name.startsWith(".")) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    walk(c, tree, id, prefix + "/" + name, out, depth + 1);
                } else {
                    long size = cur.isNull(3) ? -1 : cur.getLong(3);
                    Uri u = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    if (size < 0) size = statSize(c, u);
                    if (size < 0) continue;
                    out.add(new UriSource(c, u, name, prefix + "/" + name, size, mime, cur.isNull(4) ? 0 : cur.getLong(4)));
                }
            }
        } catch (Exception e) {
            com.wifishare.core.Log.w("UriSource", "carpeta: " + e);
        } finally { if (cur != null) cur.close(); }
    }

    @Override public String name() { return name; }
    @Override public String relPath() { return relPath; }
    @Override public long size() { return size; }
    @Override public String mime() { return mime; }
    @Override public long mtime() { return mtime; }

    @Override public InputStream open() throws IOException {
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new FileNotFoundException("No se puede abrir " + name);
        return in;
    }
}
