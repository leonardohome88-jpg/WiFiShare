package com.wifishare.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

public final class FileUtil {
    private FileUtil() {}

    public static String readText(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            return new String(readAll(in, 64 * 1024 * 1024), Codec.UTF8);
        } finally { in.close(); }
    }

    public static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > max) throw new IOException("contenido demasiado grande");
        }
        return bos.toByteArray();
    }

    /** Escritura atómica: archivo temporal + renombrado, para no corromper la configuración. */
    public static void writeTextAtomic(File f, String text) throws IOException {
        File dir = f.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        OutputStream out = new FileOutputStream(tmp);
        try {
            out.write(text.getBytes(Codec.UTF8));
            out.flush();
            if (out instanceof FileOutputStream) ((FileOutputStream) out).getFD().sync();
        } finally { out.close(); }
        if (f.exists() && !f.delete()) { /* Windows-like FS: continúa con renameTo */ }
        if (!tmp.renameTo(f)) throw new IOException("no se pudo guardar " + f);
    }

    public static void closeQuietly(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (Exception ignored) {}
    }

    /**
     * Valida y sanea una ruta relativa recibida de la red: separador "/", sin "..", sin raíz,
     * sin caracteres reservados de Windows/Android. Devuelve los segmentos saneados.
     */
    public static String[] sanitizeRelPath(String rel) {
        if (rel == null) rel = "";
        rel = rel.replace('\\', '/');
        java.util.ArrayList<String> out = new java.util.ArrayList<String>();
        for (String seg : rel.split("/")) {
            if (seg.length() == 0 || seg.equals(".") || seg.equals("..")) continue;
            String s = sanitizeName(seg);
            if (s.length() > 0) out.add(s);
        }
        if (out.isEmpty()) out.add("archivo");
        return out.toArray(new String[0]);
    }

    public static String sanitizeName(String name) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 32 || "<>:\"/\\|?*".indexOf(c) >= 0) sb.append('_');
            else sb.append(c);
        }
        String s = sb.toString().trim();
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        if (s.length() > 200) {
            String ext = extension(s);
            s = s.substring(0, 200 - ext.length()) + ext;
        }
        String upper = s.toUpperCase(Locale.ROOT);
        String base = upper.contains(".") ? upper.substring(0, upper.indexOf('.')) : upper;
        if (base.matches("CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]")) s = "_" + s;
        return s;
    }

    /** Extensión con punto (".mp4") o cadena vacía. */
    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot >= name.length() - 12 ? name.substring(dot) : "";
    }

    /** "video.mp4" → "video (1).mp4", "video (2).mp4", … hasta encontrar uno libre. */
    public static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String ext = extension(name);
        String base = name.substring(0, name.length() - ext.length());
        for (int i = 1; i < 10000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, base + " " + System.currentTimeMillis() + ext);
    }

    public static String hashFile(File f, long limit) throws IOException {
        java.security.MessageDigest md = Crypto.sha256();
        InputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[64 * 1024];
            long left = limit < 0 ? Long.MAX_VALUE : limit;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) break;
                md.update(buf, 0, n);
                left -= n;
            }
        } finally { in.close(); }
        return Codec.hex(md.digest());
    }

    /** Mueve (renombrando o copiando) un archivo. */
    public static void move(File from, File to) throws IOException {
        File dir = to.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs() && !dir.exists()) throw new IOException("no se pudo crear " + dir);
        if (from.renameTo(to)) return;
        InputStream in = new FileInputStream(from);
        OutputStream out = new FileOutputStream(to);
        try {
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            in.close();
            out.close();
        }
        if (!from.delete()) from.deleteOnExit();
    }

    public static String guessMime(String name) {
        String e = extension(name).toLowerCase(Locale.ROOT);
        if (e.equals(".mp4") || e.equals(".m4v")) return "video/mp4";
        if (e.equals(".mkv")) return "video/x-matroska";
        if (e.equals(".webm")) return "video/webm";
        if (e.equals(".avi")) return "video/x-msvideo";
        if (e.equals(".mov")) return "video/quicktime";
        if (e.equals(".3gp")) return "video/3gpp";
        if (e.equals(".wmv")) return "video/x-ms-wmv";
        if (e.equals(".jpg") || e.equals(".jpeg")) return "image/jpeg";
        if (e.equals(".png")) return "image/png";
        if (e.equals(".gif")) return "image/gif";
        if (e.equals(".webp")) return "image/webp";
        if (e.equals(".bmp")) return "image/bmp";
        if (e.equals(".heic")) return "image/heic";
        if (e.equals(".mp3")) return "audio/mpeg";
        if (e.equals(".m4a")) return "audio/mp4";
        if (e.equals(".wav")) return "audio/wav";
        if (e.equals(".ogg")) return "audio/ogg";
        if (e.equals(".flac")) return "audio/flac";
        if (e.equals(".pdf")) return "application/pdf";
        if (e.equals(".doc")) return "application/msword";
        if (e.equals(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (e.equals(".xls")) return "application/vnd.ms-excel";
        if (e.equals(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (e.equals(".ppt")) return "application/vnd.ms-powerpoint";
        if (e.equals(".pptx")) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        if (e.equals(".txt")) return "text/plain";
        if (e.equals(".zip")) return "application/zip";
        if (e.equals(".rar")) return "application/vnd.rar";
        if (e.equals(".7z")) return "application/x-7z-compressed";
        if (e.equals(".apk")) return "application/vnd.android.package-archive";
        return "application/octet-stream";
    }

    /** Categoría usada para organizar automáticamente los archivos recibidos. */
    public static String category(String name, String mime) {
        if (mime == null || mime.equals("application/octet-stream")) mime = guessMime(name);
        String e = extension(name).toLowerCase(Locale.ROOT);
        if (mime.startsWith("video/")) return "Videos";
        if (mime.startsWith("image/")) return "Imagenes";
        if (mime.startsWith("audio/")) return "Musica";
        if (e.matches("\\.(zip|rar|7z|tar|gz|bz2|xz)")) return "Comprimidos";
        if (e.equals(".apk") || e.equals(".exe") || e.equals(".msi")) return "Aplicaciones";
        if (mime.startsWith("text/") || mime.contains("pdf") || mime.contains("word") || mime.contains("excel")
                || mime.contains("spreadsheet") || mime.contains("presentation") || mime.contains("powerpoint")
                || e.matches("\\.(odt|ods|odp|rtf|csv|md)")) return "Documentos";
        return "Otros";
    }
}
