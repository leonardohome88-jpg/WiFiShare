package com.wifishare.core.discovery;

import com.wifishare.core.Codec;
import com.wifishare.core.Log;
import com.wifishare.core.Protocol;

import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Descubrimiento automático en la red local por UDP multicast + broadcast (PROTOCOL.md §3). */
public final class Discovery {
    private static final String TAG = "Discovery";

    public static final class Device {
        public String deviceId, name, platform, fingerprint, host;
        public int port;
        public long lastSeen;

        @Override public String toString() { return name + " (" + platform + ") " + host + ":" + port; }
    }

    public interface Listener { void onDevicesChanged(List<Device> devices); }

    public interface SelfInfo {
        String deviceId();
        String name();
        String platform();
        int port();
        String fingerprint();
    }

    private final SelfInfo self;
    private final Listener listener;
    private final Map<String, Device> devices = new LinkedHashMap<String, Device>();
    private MulticastSocket socket;
    private Thread rx, tx;
    private volatile boolean running;
    private final int udpPort;

    public Discovery(SelfInfo self, Listener listener) { this(self, listener, Protocol.DISCOVERY_PORT); }

    public Discovery(SelfInfo self, Listener listener, int udpPort) {
        this.self = self;
        this.listener = listener;
        this.udpPort = udpPort;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        MulticastSocket s = new MulticastSocket(null);
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(udpPort));
        s.setBroadcast(true);
        s.setTimeToLive(4);
        socket = s;
        joinGroups();
        running = true;
        rx = new Thread(new Runnable() { @Override public void run() { receiveLoop(); } }, "ws-disc-rx");
        rx.setDaemon(true);
        rx.start();
        tx = new Thread(new Runnable() { @Override public void run() { announceLoop(); } }, "ws-disc-tx");
        tx.setDaemon(true);
        tx.start();
    }

    private void joinGroups() {
        InetAddress group;
        try { group = InetAddress.getByName(Protocol.MULTICAST_GROUP); } catch (IOException e) { return; }
        for (NetworkInterface ni : interfaces()) {
            try {
                if (ni.supportsMulticast()) socket.joinGroup(new InetSocketAddress(group, udpPort), ni);
            } catch (IOException ignored) { /* ya unido o interfaz sin multicast */ }
        }
    }

    public synchronized void stop() {
        running = false;
        if (socket != null) socket.close();
        if (tx != null) tx.interrupt();
    }

    /** Pide a todos los dispositivos que se anuncien. */
    public void scan() { send("query", null); }

    public synchronized List<Device> devices() {
        prune();
        return new ArrayList<Device>(devices.values());
    }

    private void prune() {
        long now = System.currentTimeMillis();
        List<String> dead = new ArrayList<String>();
        for (Device d : devices.values()) if (now - d.lastSeen > Protocol.DEVICE_TIMEOUT_MS) dead.add(d.deviceId);
        for (String id : dead) devices.remove(id);
    }

    private byte[] message(String type) {
        try {
            JSONObject o = new JSONObject();
            o.put("wsp", 1).put("t", type).put("id", self.deviceId()).put("name", self.name())
             .put("platform", self.platform()).put("port", self.port()).put("fp", self.fingerprint());
            return Codec.utf8(o.toString());
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private void send(String type, InetSocketAddress unicast) {
        MulticastSocket s = socket;
        if (s == null || s.isClosed()) return;
        byte[] data = message(type);
        Set<InetSocketAddress> targets = new LinkedHashSet<InetSocketAddress>();
        if (unicast != null) targets.add(unicast);
        else {
            try { targets.add(new InetSocketAddress(InetAddress.getByName(Protocol.MULTICAST_GROUP), udpPort)); } catch (IOException ignored) {}
            try { targets.add(new InetSocketAddress(InetAddress.getByName("255.255.255.255"), udpPort)); } catch (IOException ignored) {}
            for (NetworkInterface ni : interfaces()) {
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (ia.getBroadcast() != null) targets.add(new InetSocketAddress(ia.getBroadcast(), udpPort));
                }
            }
        }
        for (InetSocketAddress t : targets) {
            try { s.send(new DatagramPacket(data, data.length, t)); }
            catch (IOException e) { Log.d(TAG, "envío a " + t + ": " + e); }
        }
    }

    private void announceLoop() {
        int i = 0;
        while (running) {
            if (i % 6 == 0) joinGroups(); // nuevas interfaces (hotspot recién activado)
            send(i == 0 ? "query" : "hello", null);
            i++;
            boolean changed;
            synchronized (this) {
                int before = devices.size();
                prune();
                changed = devices.size() != before;
            }
            if (changed) notifyListener();
            try { Thread.sleep(5000); } catch (InterruptedException e) { if (!running) return; }
        }
    }

    private void receiveLoop() {
        byte[] buf = new byte[2048];
        while (running) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                socket.receive(p);
                if (!Protocol.isLocalAddress(p.getAddress())) continue;
                JSONObject o = new JSONObject(new String(p.getData(), 0, p.getLength(), Codec.UTF8));
                if (o.optInt("wsp") != 1) continue;
                String id = o.optString("id");
                if (id.length() != 32 || id.equals(self.deviceId())) continue;
                String type = o.optString("t");
                Device d = new Device();
                d.deviceId = id;
                d.name = o.optString("name", "Dispositivo");
                d.platform = o.optString("platform", "?");
                d.port = o.optInt("port", Protocol.HTTP_PORT);
                d.fingerprint = o.optString("fp");
                d.host = p.getAddress().getHostAddress();
                d.lastSeen = System.currentTimeMillis();
                boolean isNew;
                synchronized (this) {
                    Device old = devices.put(id, d);
                    isNew = old == null || !old.host.equals(d.host) || !old.name.equals(d.name) || old.port != d.port;
                }
                if ("query".equals(type)) send("hello", new InetSocketAddress(p.getAddress(), p.getPort()));
                if (isNew) notifyListener();
            } catch (IOException e) {
                if (!running) return;
            } catch (Exception e) {
                Log.d(TAG, "datagrama ignorado: " + e);
            }
        }
    }

    private void notifyListener() {
        if (listener != null) listener.onDevicesChanged(devices());
    }

    /** Interfaces IPv4 activas (Wi-Fi, hotspot, Ethernet), excluyendo loopback. */
    public static List<NetworkInterface> interfaces() {
        List<NetworkInterface> list = new ArrayList<NetworkInterface>();
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en == null) return list;
            for (NetworkInterface ni : Collections.list(en)) {
                try {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                    boolean v4 = false;
                    for (InterfaceAddress ia : ni.getInterfaceAddresses())
                        if (ia.getAddress() instanceof Inet4Address) v4 = true;
                    if (v4) list.add(ni);
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        return list;
    }

    /** Direcciones IPv4 locales (para mostrar "IP del servidor" y generar el QR). */
    public static List<String> localAddresses() {
        List<String> out = new ArrayList<String>();
        for (NetworkInterface ni : interfaces()) {
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                InetAddress a = ia.getAddress();
                if (a instanceof Inet4Address && !a.isLoopbackAddress()) out.add(a.getHostAddress());
            }
        }
        return out;
    }
}
