package com.wifishare.core.library;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** Biblioteca multimedia que un dispositivo expone a sus vinculados (PROTOCOL.md §8). */
public interface Library {

    final class Item {
        public String id, name, kind, mime;
        public long size, mtime, duration;
        public int width, height;

        public JSONObject toJson() throws Exception {
            return new JSONObject().put("id", id).put("name", name).put("kind", kind).put("mime", mime)
                    .put("size", size).put("mtime", mtime).put("duration", duration)
                    .put("width", width).put("height", height);
        }

        public static Item fromJson(JSONObject o) {
            Item i = new Item();
            i.id = o.optString("id");
            i.name = o.optString("name");
            i.kind = o.optString("kind");
            i.mime = o.optString("mime");
            i.size = o.optLong("size");
            i.mtime = o.optLong("mtime");
            i.duration = o.optLong("duration");
            i.width = o.optInt("width");
            i.height = o.optInt("height");
            return i;
        }
    }

    /** Contenido original con acceso aleatorio para Range. */
    interface Content {
        long length();
        String mime();
        String name();
        InputStream openAt(long offset) throws IOException;
    }

    /** kind: "all", "video" o "image". */
    List<Item> list(String kind, int offset, int limit, int[] totalOut) throws Exception;

    /** JPEG de la miniatura o null si no hay. */
    byte[] thumbnail(String id) throws Exception;

    Content open(String id) throws Exception;
}
