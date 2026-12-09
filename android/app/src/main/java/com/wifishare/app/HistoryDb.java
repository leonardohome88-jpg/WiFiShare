package com.wifishare.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.wifishare.core.transfer.Transfer;

import java.util.ArrayList;
import java.util.List;

/** Historial de transferencias y conexiones (SQLite del sistema, sin dependencias). */
public final class HistoryDb extends SQLiteOpenHelper {

    public static final class Entry {
        public String id, direction, peerId, peerName, title, state, error, files;
        public int fileCount;
        public long totalBytes, startedAt, finishedAt, durationMs;
    }

    HistoryDb(Context c) { super(c, "history.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE history (id TEXT PRIMARY KEY, direction TEXT, peer_id TEXT, peer_name TEXT, title TEXT, "
                + "file_count INTEGER, total_bytes INTEGER, state TEXT, started_at INTEGER, finished_at INTEGER, "
                + "duration_ms INTEGER, error TEXT, files TEXT)");
        db.execSQL("CREATE INDEX history_time ON history(finished_at)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {}

    public void record(Transfer t) {
        ContentValues v = new ContentValues();
        v.put("id", t.id);
        v.put("direction", t.outgoing ? "out" : "in");
        v.put("peer_id", t.peerId);
        v.put("peer_name", t.peerName);
        v.put("title", t.title());
        v.put("file_count", t.fileCount());
        v.put("total_bytes", t.totalBytes);
        v.put("state", t.state.name());
        v.put("started_at", t.startedAt == 0 ? t.createdAt : t.startedAt);
        v.put("finished_at", t.finishedAt == 0 ? System.currentTimeMillis() : t.finishedAt);
        v.put("duration_ms", t.durationMs());
        v.put("error", t.error);
        StringBuilder sb = new StringBuilder();
        for (Transfer.FileEntry f : t.files) {
            if (sb.length() > 20000) break;
            sb.append(f.relPath).append('\t').append(f.size).append('\t').append(f.state.name())
              .append('\t').append(f.savedPath == null ? "" : f.savedPath).append('\n');
        }
        v.put("files", sb.toString());
        getWritableDatabase().insertWithOnConflict("history", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * @param direction "all" | "in" | "out"
     * @param state     "all" | nombre de estado
     * @param sort      "date" | "size" | "name" | "peer"
     */
    public List<Entry> query(String search, String direction, String state, String sort, boolean asc) {
        StringBuilder where = new StringBuilder("1=1");
        List<String> args = new ArrayList<String>();
        if (search != null && search.trim().length() > 0) {
            where.append(" AND (title LIKE ? OR peer_name LIKE ? OR files LIKE ?)");
            String q = "%" + search.trim() + "%";
            args.add(q); args.add(q); args.add(q);
        }
        if (!"all".equals(direction)) { where.append(" AND direction = ?"); args.add(direction); }
        if (!"all".equals(state)) { where.append(" AND state = ?"); args.add(state); }
        String order = "size".equals(sort) ? "total_bytes" : "name".equals(sort) ? "title COLLATE NOCASE"
                : "peer".equals(sort) ? "peer_name COLLATE NOCASE" : "finished_at";
        Cursor c = getReadableDatabase().query("history", null, where.toString(), args.toArray(new String[0]), null, null,
                order + (asc ? " ASC" : " DESC"), "1000");
        List<Entry> out = new ArrayList<Entry>();
        try {
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.id = c.getString(c.getColumnIndexOrThrow("id"));
                e.direction = c.getString(c.getColumnIndexOrThrow("direction"));
                e.peerId = c.getString(c.getColumnIndexOrThrow("peer_id"));
                e.peerName = c.getString(c.getColumnIndexOrThrow("peer_name"));
                e.title = c.getString(c.getColumnIndexOrThrow("title"));
                e.fileCount = c.getInt(c.getColumnIndexOrThrow("file_count"));
                e.totalBytes = c.getLong(c.getColumnIndexOrThrow("total_bytes"));
                e.state = c.getString(c.getColumnIndexOrThrow("state"));
                e.startedAt = c.getLong(c.getColumnIndexOrThrow("started_at"));
                e.finishedAt = c.getLong(c.getColumnIndexOrThrow("finished_at"));
                e.durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms"));
                e.error = c.getString(c.getColumnIndexOrThrow("error"));
                e.files = c.getString(c.getColumnIndexOrThrow("files"));
                out.add(e);
            }
        } finally { c.close(); }
        return out;
    }

    public void delete(String id) { getWritableDatabase().delete("history", "id = ?", new String[]{id}); }

    public void clear() { getWritableDatabase().delete("history", null, null); }

    /** Bytes totales recibidos y enviados (para "espacio utilizado"). */
    public long[] totals() {
        Cursor c = getReadableDatabase().rawQuery("SELECT direction, SUM(total_bytes) FROM history WHERE state = 'COMPLETED' GROUP BY direction", null);
        long[] r = new long[2];
        try { while (c.moveToNext()) r["in".equals(c.getString(0)) ? 0 : 1] = c.getLong(1); } finally { c.close(); }
        return r;
    }
}
