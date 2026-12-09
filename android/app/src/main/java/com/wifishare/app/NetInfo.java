package com.wifishare.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Estado de la red local: Wi-Fi, hotspot del sistema/local y direcciones IP del servidor. */
public final class NetInfo {
    private NetInfo() {}

    public static final class Iface {
        public String name, ip;
        public boolean hotspot;
    }

    /** Interfaces IPv4 activas. Los nombres ap*, swlan*, softap*, wlan1 o 192.168.43.1 indican hotspot. */
    public static List<Iface> interfaces() {
        List<Iface> out = new ArrayList<Iface>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (!(a instanceof Inet4Address)) continue;
                    Iface f = new Iface();
                    f.name = ni.getName();
                    f.ip = a.getHostAddress();
                    String n = f.name.toLowerCase(Locale.ROOT);
                    f.hotspot = n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("softap") || n.equals("wlan1")
                            || n.startsWith("wigig") || f.ip.equals("192.168.43.1") || f.ip.equals("192.168.49.1");
                    if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("dummy") || n.startsWith("tun")) continue;
                    out.add(f);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static Iface hotspotIface() {
        for (Iface f : interfaces()) if (f.hotspot) return f;
        return null;
    }

    @SuppressWarnings("deprecation")
    public static boolean wifiConnected(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        NetworkInfo ni = cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
        return ni != null && ni.isConnected();
    }

    /** Nombre de la red Wi-Fi (Android 8.1+ lo oculta sin permiso de ubicación: se muestra genérico). */
    @SuppressWarnings("deprecation")
    public static String ssid(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo wi = wm == null ? null : wm.getConnectionInfo();
            if (wi == null) return null;
            String s = wi.getSSID();
            if (s == null || s.contains("unknown ssid") || s.equals("<unknown ssid>")) return null;
            return s.replace("\"", "");
        } catch (Exception e) { return null; }
    }

    public static List<String> ips() {
        List<String> l = new ArrayList<String>();
        for (Iface f : interfaces()) l.add(f.ip);
        return l;
    }

    /** Resumen de una línea para el panel y la notificación. */
    public static String summary(Context c) {
        Iface hs = hotspotIface();
        if (hs != null) return "Hotspot activo · " + hs.ip;
        if (wifiConnected(c)) {
            String s = ssid(c);
            List<String> ips = ips();
            return (s != null ? "Wi-Fi «" + s + "»" : "Wi-Fi conectado") + (ips.isEmpty() ? "" : " · " + ips.get(0));
        }
        List<String> ips = ips();
        return ips.isEmpty() ? "Sin red local" : "Red local · " + ips.get(0);
    }

    public static boolean hasLocalNetwork() { return !ips().isEmpty(); }
}
