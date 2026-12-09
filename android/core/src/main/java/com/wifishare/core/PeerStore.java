package com.wifishare.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dispositivos vinculados y bloqueados, persistidos en JSON dentro del almacenamiento privado. */
public final class PeerStore {

    public static final class Peer {
        public String deviceId, name, platform, model, pubKey;
        public String host;          // última IP conocida
        public int port = Protocol.HTTP_PORT;
        public long pairedAt, lastSeen;
        byte[] masterKey, authKey;

        public byte[] authKey() { return authKey; }
        public byte[] masterKey() { return masterKey; }

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("deviceId", deviceId).put("name", name).put("platform", platform).put("model", model == null ? "" : model)
             .put("pubKey", pubKey).put("host", host == null ? "" : host).put("port", port)
             .put("pairedAt", pairedAt).put("lastSeen", lastSeen).put("masterKey", Codec.b64(masterKey));
            return o;
        }

        static Peer fromJson(JSONObject o) {
            Peer p = new Peer();
            p.deviceId = o.optString("deviceId");
            p.name = o.optString("name");
            p.platform = o.optString("platform");
            p.model = o.optString("model");
            p.pubKey = o.optString("pubKey");
            p.host = o.optString("host", null);
            if (p.host != null && p.host.length() == 0) p.host = null;
            p.port = o.optInt("port", Protocol.HTTP_PORT);
            p.pairedAt = o.optLong("pairedAt");
            p.lastSeen = o.optLong("lastSeen");
            p.masterKey = Codec.unb64(o.optString("masterKey"));
            p.authKey = Crypto.authKey(p.masterKey);
            return p;
        }
    }

    public static final class Blocked {
        public String deviceId, name;
        public long since;
    }

    private final File file;
    private final Map<String, Peer> peers = new LinkedHashMap<String, Peer>();
    private final Map<String, Blocked> blocked = new LinkedHashMap<String, Blocked>();

    public PeerStore(File file) {
        this.file = file;
        load();
    }

    private synchronized void load() {
        if (!file.exists()) return;
        try {
            JSONObject root = new JSONObject(FileUtil.readText(file));
            JSONArray arr = root.optJSONArray("peers");
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                Peer p = Peer.fromJson(arr.getJSONObject(i));
                peers.put(p.deviceId, p);
            }
            JSONArray bl = root.optJSONArray("blocked");
            if (bl != null) for (int i = 0; i < bl.length(); i++) {
                JSONObject o = bl.getJSONObject(i);
                Blocked b = new Blocked();
                b.deviceId = o.optString("deviceId");
                b.name = o.optString("name");
                b.since = o.optLong("since");
                blocked.put(b.deviceId, b);
            }
        } catch (Exception e) {
            Log.w("PeerStore", "no se pudo leer " + file + ": " + e);
        }
    }

    private synchronized void save() {
        try {
            JSONObject root = new JSONObject();
            JSONArray arr = new JSONArray();
            for (Peer p : peers.values()) arr.put(p.toJson());
            root.put("peers", arr);
            JSONArray bl = new JSONArray();
            for (Blocked b : blocked.values())
                bl.put(new JSONObject().put("deviceId", b.deviceId).put("name", b.name).put("since", b.since));
            root.put("blocked", bl);
            FileUtil.writeTextAtomic(file, root.toString());
        } catch (Exception e) {
            Log.w("PeerStore", "no se pudo guardar: " + e);
        }
    }

    public synchronized Peer get(String deviceId) { return deviceId == null ? null : peers.get(deviceId); }

    public synchronized List<Peer> all() { return new ArrayList<Peer>(peers.values()); }

    public synchronized boolean isBlocked(String deviceId) { return blocked.containsKey(deviceId); }

    public synchronized List<Blocked> blockedList() { return new ArrayList<Blocked>(blocked.values()); }

    public synchronized Peer add(String deviceId, String name, String platform, String model, String pubKey,
                                 byte[] masterKey, String host, int port) {
        Peer p = new Peer();
        p.deviceId = deviceId;
        p.name = name;
        p.platform = platform;
        p.model = model;
        p.pubKey = pubKey;
        p.masterKey = masterKey;
        p.authKey = Crypto.authKey(masterKey);
        p.host = host;
        p.port = port;
        p.pairedAt = System.currentTimeMillis();
        p.lastSeen = p.pairedAt;
        peers.put(deviceId, p);
        save();
        return p;
    }

    public synchronized void remove(String deviceId) {
        if (peers.remove(deviceId) != null) save();
    }

    public synchronized void rename(String deviceId, String name) {
        Peer p = peers.get(deviceId);
        if (p != null) { p.name = name; save(); }
    }

    public synchronized void block(String deviceId, String name) {
        peers.remove(deviceId);
        Blocked b = new Blocked();
        b.deviceId = deviceId;
        b.name = name;
        b.since = System.currentTimeMillis();
        blocked.put(deviceId, b);
        save();
    }

    public synchronized void unblock(String deviceId) {
        if (blocked.remove(deviceId) != null) save();
    }

    /** Actualiza la dirección cuando el descubrimiento lo ve en otra IP (p. ej. al cambiar a hotspot). */
    public synchronized void touch(String deviceId, String host, int port, String name) {
        Peer p = peers.get(deviceId);
        if (p == null) return;
        boolean changed = !eq(p.host, host) || p.port != port || (name != null && !name.equals(p.name));
        p.host = host;
        p.port = port;
        if (name != null && name.length() > 0) p.name = name;
        long now = System.currentTimeMillis();
        boolean stale = now - p.lastSeen > 60000;
        p.lastSeen = now;
        if (changed || stale) save();
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }
}
