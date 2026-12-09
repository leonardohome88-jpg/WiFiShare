package com.wifishare.core.library;

import com.wifishare.core.Codec;
import com.wifishare.core.Crypto;
import com.wifishare.core.FileUtil;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Biblioteca basada en carpetas (usada en JVM/pruebas y como respaldo).
 * Los identificadores son hashes de la ruta: nunca se expone la ruta real al otro dispositivo.
 */
public class FolderLibrary implements Library {
    private final List<File> roots = new ArrayList<File>();
    private final Map<String, File> index = new HashMap<String, File>();
    private long indexedAt;

    public FolderLibrary(List<File> roots) { this.roots.addAll(roots); }

    public synchronized void setRoots(List<File> r) {
        roots.clear();
        roots.addAll(r);
        indexedAt = 0;
    }

    static String kindOf(String name) {
        String m = FileUtil.guessMime(name);
        if (m.startsWith("video/")) return "video";
        if (m.startsWith("image/")) return "image";
        return null;
    }

    private synchronized void reindex() {
        if (System.currentTimeMillis() - indexedAt < 15000) return;
        index.clear();
        for (File r : roots) walk(r, 0);
        indexedAt = System.currentTimeMillis();
    }

    private void walk(File f, int depth) {
        if (depth > 8 || index.size() > 50000) return;
        if (f.isDirectory()) {
            if (f.getName().startsWith(".")) return;
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) walk(k, depth + 1);
        } else if (f.isFile() && kindOf(f.getName()) != null) {
            index.put(Codec.hex(Crypto.sha256(Codec.utf8(f.getAbsolutePath())), 0, 12), f);
        }
    }

    @Override public synchronized List<Item> list(String kind, int offset, int limit, int[] totalOut) {
        reindex();
        List<Item> all = new ArrayList<Item>();
        for (Map.Entry<String, File> e : index.entrySet()) {
            String k = kindOf(e.getValue().getName());
            if (!"all".equals(kind) && !kind.equals(k)) continue;
            Item i = new Item();
            i.id = e.getKey();
            i.name = e.getValue().getName();
            i.kind = k;
            i.mime = FileUtil.guessMime(i.name);
            i.size = e.getValue().length();
            i.mtime = e.getValue().lastModified();
            all.add(i);
        }
        Collections.sort(all, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) { return a.mtime < b.mtime ? 1 : a.mtime > b.mtime ? -1 : 0; }
        });
        if (totalOut != null) totalOut[0] = all.size();
        int from = Math.min(offset, all.size()), to = Math.min(all.size(), from + limit);
        return new ArrayList<Item>(all.subList(from, to));
    }

    @Override public byte[] thumbnail(String id) throws Exception { return null; }

    protected synchronized File resolve(String id) {
        reindex();
        return index.get(id);
    }

    @Override public Content open(String id) {
        final File f = resolve(id);
        if (f == null) return null;
        return new Content() {
            @Override public long length() { return f.length(); }
            @Override public String mime() { return FileUtil.guessMime(f.getName()); }
            @Override public String name() { return f.getName(); }
            @Override public InputStream openAt(long offset) throws IOException {
                FileInputStream in = new FileInputStream(f);
                in.getChannel().position(offset);
                return in;
            }
        };
    }
}
