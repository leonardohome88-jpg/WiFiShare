package com.wifishare.app;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Size;

import com.wifishare.core.library.FolderLibrary;
import com.wifishare.core.library.Library;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Biblioteca multimedia del teléfono para los dispositivos vinculados: fotos y videos de MediaStore
 * (con su duración y resolución) servidos en su calidad original. Sin permiso de galería, expone
 * solo la carpeta de recibidos.
 */
public final class MediaLibrary implements Library {
    private final Context ctx;

    public MediaLibrary(Context c) { this.ctx = c.getApplicationContext(); }

    private boolean galleryAllowed() {
        if (Build.VERSION.SDK_INT < 23) return true;
        if (Build.VERSION.SDK_INT >= 33)
            return ctx.checkSelfPermission("android.permission.READ_MEDIA_IMAGES") == PackageManager.PERMISSION_GRANTED
                    || ctx.checkSelfPermission("android.permission.READ_MEDIA_VIDEO") == PackageManager.PERMISSION_GRANTED
                    || (Build.VERSION.SDK_INT >= 34 && ctx.checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED);
        return ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private static final class Received extends FolderLibrary {
        Received(java.io.File root) { super(Collections.singletonList(root)); }
        java.io.File file(String id) { return resolve(id); }
    }

    private Received fallback;
    private java.io.File fallbackRoot;

    /** Sin permiso de galería se comparte solo la carpeta de recibidos. */
    private synchronized Received fallback() {
        java.io.File r = AndroidStorage.root(ctx);
        if (fallback == null || !r.equals(fallbackRoot)) { fallback = new Received(r); fallbackRoot = r; }
        return fallback;
    }

    /** URI local reproducible/visible por el sistema para un elemento de esta biblioteca. */
    public Uri localUri(String id) {
        Uri u = uriOf(id);
        if (u != null) return u;
        java.io.File f = fallback().file(id);
        return f == null ? null : FileShareProvider.uriFor(f);
    }

    public boolean hasGalleryPermission() { return galleryAllowed(); }

    @Override public List<Item> list(String kind, int offset, int limit, int[] totalOut) throws Exception {
        if (!galleryAllowed()) return fallback().list(kind, offset, limit, totalOut);
        List<Item> all = new ArrayList<Item>();
        if (!"image".equals(kind)) query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "v", "video", all);
        if (!"video".equals(kind)) query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "i", "image", all);
        Collections.sort(all, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) { return a.mtime < b.mtime ? 1 : a.mtime > b.mtime ? -1 : 0; }
        });
        if (totalOut != null) totalOut[0] = all.size();
        int from = Math.min(offset, all.size()), to = Math.min(all.size(), from + limit);
        return new ArrayList<Item>(all.subList(from, to));
    }

    private void query(Uri uri, String prefix, String kind, List<Item> out) {
        List<String> cols = new ArrayList<String>(Arrays.asList(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT));
        if (kind.equals("video")) cols.add(MediaStore.Video.VideoColumns.DURATION);
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri, cols.toArray(new String[0]), null, null, MediaStore.MediaColumns.DATE_MODIFIED + " DESC");
            if (c == null) return;
            while (c.moveToNext() && out.size() < 20000) {
                Item i = new Item();
                i.id = prefix + c.getLong(0);
                i.name = c.getString(1) == null ? i.id : c.getString(1);
                i.size = c.getLong(2);
                i.mtime = c.getLong(3) * 1000L;
                i.mime = c.getString(4) == null ? (kind + "/*") : c.getString(4);
                i.width = c.getInt(5);
                i.height = c.getInt(6);
                i.kind = kind;
                if (kind.equals("video")) i.duration = c.getLong(7);
                if (i.size > 0) out.add(i);
            }
        } catch (Exception e) {
            com.wifishare.core.Log.w("MediaLibrary", "consulta: " + e);
        } finally { if (c != null) c.close(); }
    }

    private Uri uriOf(String id) {
        if (id.length() < 2) return null;
        long n;
        try { n = Long.parseLong(id.substring(1)); } catch (NumberFormatException e) { return null; }
        if (id.charAt(0) == 'v') return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, n);
        if (id.charAt(0) == 'i') return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, n);
        return null;
    }

    @Override @SuppressWarnings("deprecation")
    public byte[] thumbnail(String id) throws Exception {
        Uri u = uriOf(id);
        if (u == null || !galleryAllowed()) return null;
        Bitmap b = null;
        ContentResolver cr = ctx.getContentResolver();
        if (Build.VERSION.SDK_INT >= 29) {
            try { b = cr.loadThumbnail(u, new Size(320, 320), null); } catch (IOException ignored) {}
        } else {
            long n = Long.parseLong(id.substring(1));
            b = id.charAt(0) == 'v'
                    ? MediaStore.Video.Thumbnails.getThumbnail(cr, n, MediaStore.Video.Thumbnails.MINI_KIND, null)
                    : MediaStore.Images.Thumbnails.getThumbnail(cr, n, MediaStore.Images.Thumbnails.MINI_KIND, null);
        }
        if (b == null) return null;
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 80, bos);
        b.recycle();
        return bos.toByteArray();
    }

    @Override public Content open(String id) throws Exception {
        final Uri u = uriOf(id);
        if (u == null) return galleryAllowed() ? null : fallback().open(id);
        if (!galleryAllowed()) return null;
        String name = id, mime = "application/octet-stream";
        long len = -1;
        Cursor c = ctx.getContentResolver().query(u, new String[]{MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE}, null, null, null);
        if (c != null) {
            try { if (c.moveToFirst()) { name = c.getString(0); mime = c.getString(1); len = c.getLong(2); } }
            finally { c.close(); }
        }
        if (len <= 0) {
            ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(u, "r");
            if (pfd == null) return null;
            len = pfd.getStatSize();
            pfd.close();
        }
        final String fName = name == null ? id : name, fMime = mime == null ? "application/octet-stream" : mime;
        final long fLen = len;
        return new Content() {
            @Override public long length() { return fLen; }
            @Override public String mime() { return fMime; }
            @Override public String name() { return fName; }
            @Override public InputStream openAt(long offset) throws IOException {
                final ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(u, "r");
                if (pfd == null) throw new IOException("no disponible");
                FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                in.getChannel().position(offset);
                return in;
            }
        };
    }
}
