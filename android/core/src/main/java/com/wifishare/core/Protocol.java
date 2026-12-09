package com.wifishare.core;

/** Constantes del protocolo WSP/1 (docs/PROTOCOL.md). */
public final class Protocol {
    private Protocol() {}

    public static final String NAME = "wsp/1";
    public static final int HTTP_PORT = 47620;
    public static final int HTTP_PORT_MAX = 47629;
    public static final int DISCOVERY_PORT = 47619;
    public static final String MULTICAST_GROUP = "239.255.71.71";

    public static final int DEFAULT_CHUNK = 256 * 1024;
    public static final int LOW_RAM_CHUNK = 64 * 1024;
    public static final int MIN_CHUNK = 16 * 1024;
    public static final int MAX_CHUNK = 4 * 1024 * 1024;
    public static final int GCM_TAG = 16;

    public static final long CLOCK_SKEW_MS = 10 * 60 * 1000L;
    public static final long PAIRING_TTL_MS = 120 * 1000L;
    public static final long QR_TOKEN_TTL_MS = 5 * 60 * 1000L;
    public static final long STREAM_TOKEN_MAX_MS = 12 * 60 * 60 * 1000L;
    public static final long DEVICE_TIMEOUT_MS = 16000L;
    public static final int MAX_JSON = 4 * 1024 * 1024;
    public static final int SOCKET_TIMEOUT_MS = 30000;
    public static final int MAX_RETRIES = 5;

    public static final String H_DEVICE = "X-WS-Device";
    public static final String H_TIME = "X-WS-Time";
    public static final String H_NONCE = "X-WS-Nonce";
    public static final String H_SIG = "X-WS-Signature";
    public static final String H_SALT = "X-WS-Salt";
    public static final String H_CHUNK = "X-WS-Chunk";

    public static String requestCanonical(String method, String pathAndQuery, String time, String nonce, String bodyHash) {
        return "WS1-REQ\n" + method + "\n" + pathAndQuery + "\n" + time + "\n" + nonce + "\n" + bodyHash;
    }

    public static String responseCanonical(String reqNonce, int status, String bodyHash) {
        return "WS1-RES\n" + reqNonce + "\n" + status + "\n" + bodyHash;
    }

    public static String streamToken(byte[] authKey, String itemId, long expiry) {
        return Codec.b64url(Crypto.hmac(authKey, Codec.utf8("WS1-STREAM\n" + itemId + "\n" + expiry)));
    }

    private static volatile java.util.Set<java.net.InetAddress> ownAddrs = new java.util.HashSet<java.net.InetAddress>();
    private static volatile long ownAddrsAt;

    /** true si la dirección pertenece a una interfaz de este mismo equipo. */
    public static boolean isOwnAddress(java.net.InetAddress a) {
        long now = System.currentTimeMillis();
        if (now - ownAddrsAt > 10000) {
            java.util.Set<java.net.InetAddress> set = new java.util.HashSet<java.net.InetAddress>();
            try {
                java.util.Enumeration<java.net.NetworkInterface> en = java.net.NetworkInterface.getNetworkInterfaces();
                if (en != null) for (java.net.NetworkInterface ni : java.util.Collections.list(en))
                    for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) set.add(ia.getAddress());
            } catch (Exception ignored) {}
            ownAddrs = set;
            ownAddrsAt = now;
        }
        return ownAddrs.contains(a);
    }

    /** Solo direcciones de red local (privadas, enlace local, loopback o del propio equipo). */
    public static boolean isLocalAddress(java.net.InetAddress a) {
        if (a == null) return false;
        if (isPrivateAddress(a)) return true;
        return isOwnAddress(a);
    }

    static boolean isPrivateAddress(java.net.InetAddress a) {
        if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()) return true;
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int x = b[0] & 0xff, y = b[1] & 0xff;
            if (x == 100 && y >= 64 && y <= 127) return true; // CGNAT usado por algunos hotspots
        }
        if (b.length == 16) {
            // IPv4 mapeada (::ffff:a.b.c.d) o ULA fc00::/7
            if ((b[0] & 0xfe) == 0xfc) return true;
        }
        return false;
    }
}
