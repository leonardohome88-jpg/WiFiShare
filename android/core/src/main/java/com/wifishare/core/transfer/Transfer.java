package com.wifishare.core.transfer;

import java.io.InputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Transferencia (entrante o saliente) tal como la ve la interfaz. */
public final class Transfer {

    public enum State {
        WAITING_ACCEPT,   // saliente: esperando a que el receptor acepte
        ASKING_USER,      // entrante: esperando la decisión del usuario local
        RUNNING, RETRYING, INTERRUPTED, COMPLETED, FAILED, REJECTED, CANCELLED;

        public boolean isFinal() { return this == COMPLETED || this == FAILED || this == REJECTED || this == CANCELLED; }
    }

    public enum FileState { WAITING, RUNNING, UPLOADED, VERIFIED, DUPLICATE, FAILED }

    /** Origen de un archivo a enviar (archivo local, content:// de Android, etc.). */
    public interface Source {
        String name();
        String relPath();
        long size();
        String mime();
        long mtime();
        /** Abre el contenido desde el principio. */
        InputStream open() throws IOException;
    }

    public static final class FileEntry {
        public String fileId, name, relPath, mime;
        public long size, mtime;
        public volatile long done;
        public volatile FileState state = FileState.WAITING;
        public volatile String savedPath;   // entrante: ruta final
        public volatile String error;
        Source source;                      // saliente
        // entrante
        java.io.File part;
        volatile String uploadedHash;
        volatile boolean busy;

        public boolean finished() { return state == FileState.VERIFIED || state == FileState.DUPLICATE; }
    }

    public final String id;
    public final boolean outgoing;
    public final String peerId;
    public volatile String peerName;
    public final List<FileEntry> files = new ArrayList<FileEntry>();
    public long totalBytes;
    public volatile State state;
    public volatile String error;
    public volatile String currentFile;
    public final long createdAt = System.currentTimeMillis();
    public volatile long startedAt, finishedAt;
    final SpeedMeter meter = new SpeedMeter();
    volatile boolean cancelRequested;
    volatile long lastActivity = System.currentTimeMillis();
    int chunkSize;

    Transfer(String id, boolean outgoing, String peerId, String peerName) {
        this.id = id;
        this.outgoing = outgoing;
        this.peerId = peerId;
        this.peerName = peerName;
    }

    public long doneBytes() {
        long d = 0;
        synchronized (files) { for (FileEntry f : files) d += f.finished() ? f.size : f.done; }
        return d;
    }

    public int percent() {
        if (totalBytes <= 0) return state == State.COMPLETED ? 100 : 0;
        return (int) Math.min(100, doneBytes() * 100 / totalBytes);
    }

    /** Bytes por segundo (ventana móvil de 3 s). */
    public long speed() { return state == State.RUNNING ? meter.bytesPerSecond() : 0; }

    /** Segundos restantes estimados, o -1 si no se puede estimar. */
    public long etaSeconds() {
        long s = speed();
        if (s <= 0) return -1;
        return (totalBytes - doneBytes()) / s;
    }

    /** Duración total (ms) de la transferencia terminada o en curso. */
    public long durationMs() {
        if (startedAt == 0) return 0;
        return (finishedAt > 0 ? finishedAt : System.currentTimeMillis()) - startedAt;
    }

    public int fileCount() { return files.size(); }

    public int filesDone() {
        int n = 0;
        synchronized (files) { for (FileEntry f : files) if (f.finished()) n++; }
        return n;
    }

    public String title() {
        if (files.isEmpty()) return "";
        if (files.size() == 1) return files.get(0).name;
        return files.get(0).name + " y " + (files.size() - 1) + " más";
    }

    /** Medidor de velocidad con ventana deslizante. */
    static final class SpeedMeter {
        private final long[] times = new long[64];
        private final long[] bytes = new long[64];
        private int head, count;

        synchronized void add(long n) {
            long now = System.currentTimeMillis();
            int last = (head - 1 + times.length) % times.length;
            if (count > 0 && now - times[last] < 100) { bytes[last] += n; return; }
            times[head] = now;
            bytes[head] = n;
            head = (head + 1) % times.length;
            if (count < times.length) count++;
        }

        synchronized long bytesPerSecond() {
            long now = System.currentTimeMillis(), sum = 0, oldest = now;
            for (int i = 0; i < count; i++) {
                int idx = (head - 1 - i + times.length) % times.length;
                if (now - times[idx] > 3000) break;
                sum += bytes[idx];
                oldest = times[idx];
            }
            long span = Math.max(now - oldest, 500);
            return sum * 1000 / span;
        }
    }
}
