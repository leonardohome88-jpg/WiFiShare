package com.wifishare.cli;

import com.wifishare.core.Codec;
import com.wifishare.core.FileUtil;
import com.wifishare.core.Log;
import com.wifishare.core.PeerStore;
import com.wifishare.core.Protocol;
import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.discovery.Discovery;
import com.wifishare.core.library.FolderLibrary;
import com.wifishare.core.library.Library;
import com.wifishare.core.pairing.PairingSession;
import com.wifishare.core.transfer.ReceiveStorage;
import com.wifishare.core.transfer.Transfer;
import com.wifishare.core.transfer.TransferManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Nodo WiFi Share sin interfaz (Java). Mismo juego de comandos que la CLI de .NET para probar
 * la interoperabilidad Android(Java) ↔ Windows(.NET) en cualquier máquina.
 *
 *   serve    [--auto-accept] [--accept-pairing]     Servidor que acepta vinculaciones/transferencias
 *   pair     HOST [--peer-port N] [--peer-password P] [--qr URI]
 *   peers
 *   send     PEER PATH...                           (PEER = deviceId o "first")
 *   library  PEER
 *   fetch    PEER ITEM OUT [--range a-b]
 *   discover [--seconds N]
 *   cancel-test PEER PATH                            Envía y cancela a mitad
 * Opciones comunes: --data DIR --name N --port P --udp U --recv DIR --share DIR --chunk N --password P
 */
public final class Main {
    static Map<String, String> opts = new HashMap<String, String>();
    static List<String> args = new ArrayList<String>();

    public static void main(String[] argv) throws Exception {
        for (int i = 0; i < argv.length; i++) {
            if (argv[i].startsWith("--")) {
                String k = argv[i].substring(2);
                boolean flag = i + 1 >= argv.length || argv[i + 1].startsWith("--");
                opts.put(k, flag ? "true" : argv[++i]);
            } else args.add(argv[i]);
        }
        if (args.isEmpty()) { System.err.println("uso: wifishare-cli <serve|pair|peers|send|library|fetch|discover> ..."); System.exit(2); }
        Log.debug = opts.containsKey("verbose");
        String cmd = args.remove(0);
        int code = run(cmd);
        System.exit(code);
    }

    static String opt(String k, String def) { return opts.containsKey(k) ? opts.get(k) : def; }

    static WiFiShareNode node(final boolean autoAccept) throws Exception {
        File data = new File(opt("data", "./wsdata"));
        final File recv = new File(opt("recv", new File(data, "received").getPath()));
        WiFiShareNode.Config c = new WiFiShareNode.Config();
        c.deviceName = opt("name", "Java-CLI");
        c.platform = opt("platform", "android");
        c.model = "JVM " + System.getProperty("java.version");
        c.autoAcceptPaired = autoAccept;
        c.preferredPort = Integer.parseInt(opt("port", String.valueOf(Protocol.HTTP_PORT)));
        c.discoveryPort = Integer.parseInt(opt("udp", String.valueOf(Protocol.DISCOVERY_PORT)));
        c.chunkSize = Integer.parseInt(opt("chunk", String.valueOf(Protocol.DEFAULT_CHUNK)));
        c.password = opt("password", null);
        ReceiveStorage storage = new ReceiveStorage() {
            @Override public File partialDir() { return new File(recv, ".wifishare-partial"); }
            @Override public File destinationDir(String[] relDirs, String name, String mime, String sender) {
                File d = recv;
                for (String s : relDirs) d = new File(d, s);
                return d;
            }
            @Override public void onSaved(File file, String mime) {}
        };
        List<File> roots = new ArrayList<File>();
        if (opts.containsKey("share")) for (String s : opt("share", "").split(",")) roots.add(new File(s));
        return new WiFiShareNode(data, c, storage, new FolderLibrary(roots));
    }

    static PeerStore.Peer peerArg(WiFiShareNode n, String id) {
        if ("first".equals(id)) {
            List<PeerStore.Peer> all = n.peers.all();
            if (all.isEmpty()) throw new IllegalStateException("no hay dispositivos vinculados");
            return all.get(all.size() - 1);
        }
        PeerStore.Peer p = n.peers.get(id);
        if (p == null) throw new IllegalStateException("dispositivo no vinculado: " + id);
        return p;
    }

    static int run(String cmd) throws Exception {
        if (cmd.equals("serve")) return serve();
        final WiFiShareNode n = node(false);
        if (cmd.equals("peers")) {
            for (PeerStore.Peer p : n.peers.all()) System.out.println(p.deviceId + "\t" + p.name + "\t" + p.platform + "\t" + p.host + ":" + p.port);
            return 0;
        }
        n.config.preferredPort = Integer.parseInt(opt("port", "47630"));
        n.start();
        try {
            if (cmd.equals("pair")) return pair(n);
            if (cmd.equals("send")) return send(n, false);
            if (cmd.equals("cancel-test")) return send(n, true);
            if (cmd.equals("library")) {
                PeerStore.Peer p = peerArg(n, args.get(0));
                for (Library.Item i : n.remoteLibrary(p.deviceId, opt("kind", "all")))
                    System.out.println(i.id + "\t" + i.kind + "\t" + i.size + "\t" + i.name);
                return 0;
            }
            if (cmd.equals("fetch")) return fetch(n);
            if (cmd.equals("discover")) {
                int secs = Integer.parseInt(opt("seconds", "6"));
                for (int i = 0; i < secs; i++) { n.scan(); Thread.sleep(1000); }
                for (Discovery.Device d : n.discovered()) System.out.println(d.deviceId + "\t" + d.name + "\t" + d.platform + "\t" + d.host + ":" + d.port);
                return 0;
            }
        } finally { n.stop(); }
        System.err.println("comando desconocido: " + cmd);
        return 2;
    }

    static int serve() throws Exception {
        final WiFiShareNode n = node(opts.containsKey("auto-accept"));
        final boolean acceptPair = opts.containsKey("accept-pairing");
        n.setListener(new WiFiShareNode.Listener() {
            @Override public void onDevicesChanged() {}
            @Override public void onPairingChanged(PairingSession s) {
                System.out.println("PAIRING " + s.state + " " + s.peerName + " sas=" + s.sas + (s.error != null ? " " + s.error : ""));
                if (s.incoming && s.state == PairingSession.State.PENDING && acceptPair) n.pairing.respond(s.id, true);
            }
            @Override public void onPaired(PeerStore.Peer p) { System.out.println("PAIRED " + p.deviceId + " " + p.name); }
            @Override public void onIncomingOffer(Transfer t) { System.out.println("OFFER " + t.id + " " + t.fileCount() + " archivos " + t.totalBytes + " B"); }
            @Override public void onTransferChanged(Transfer t) {}
            @Override public void onTransferFinished(Transfer t) {
                System.out.println("FINISHED " + t.id + " " + t.state + " " + t.filesDone() + "/" + t.fileCount()
                        + " " + t.durationMs() + "ms" + (t.error != null ? " " + t.error : ""));
                for (Transfer.FileEntry f : t.files) System.out.println("  " + f.state + " " + f.relPath + " -> " + f.savedPath);
            }
        });
        n.start();
        System.out.println("READY " + n.identity.deviceId + " port=" + n.port() + " fp=" + n.identity.fingerprint);
        if (opts.containsKey("print-qr")) System.out.println("QR " + n.pairing.qrPayload(Arrays.asList("127.0.0.1"), n.pairing.newQrToken()));
        System.out.flush();
        Thread.sleep(Long.MAX_VALUE);
        return 0;
    }

    static int pair(WiFiShareNode n) throws Exception {
        String host = args.get(0);
        int port = Integer.parseInt(opt("peer-port", String.valueOf(Protocol.HTTP_PORT)));
        String fp = null, tk = null;
        if (opts.containsKey("qr")) {
            Map<String, String> q = com.wifishare.core.pairing.PairingManager.parseQr(opt("qr", ""));
            if (q == null) { System.err.println("QR inválido"); return 2; }
            fp = q.get("fp");
            tk = q.get("tk");
            port = Integer.parseInt(q.get("p"));
            host = q.get("h").split(",")[0];
        }
        final CountDownLatch done = new CountDownLatch(1);
        final PairingSession[] ref = new PairingSession[1];
        n.setListener(new WiFiShareNode.Listener() {
            @Override public void onDevicesChanged() {}
            @Override public void onPairingChanged(PairingSession s) {
                System.out.println("PAIRING " + s.state + " sas=" + s.sas + (s.error != null ? " " + s.error : ""));
                if (s.state == PairingSession.State.PENDING && !s.localConfirmed) n.pairing.confirmOutgoing(s, true);
                if (s.finished()) done.countDown();
            }
            @Override public void onPaired(PeerStore.Peer p) {}
            @Override public void onIncomingOffer(Transfer t) {}
            @Override public void onTransferChanged(Transfer t) {}
            @Override public void onTransferFinished(Transfer t) {}
        });
        ref[0] = n.pairing.pairOutgoing(host, port, fp, tk, opt("peer-password", null));
        done.await(150, TimeUnit.SECONDS);
        if (ref[0].state == PairingSession.State.PAIRED) {
            System.out.println("PAIRED " + ref[0].peerDeviceId + " " + ref[0].peerName);
            return 0;
        }
        System.out.println("FAILED " + ref[0].state + " " + ref[0].error);
        return 1;
    }

    static int send(final WiFiShareNode n, final boolean cancelMidway) throws Exception {
        PeerStore.Peer p = peerArg(n, args.get(0));
        List<Transfer.Source> src = new ArrayList<Transfer.Source>();
        for (String path : args.subList(1, args.size())) TransferManager.addPath(new File(path), null, src);
        final CountDownLatch done = new CountDownLatch(1);
        n.setListener(new WiFiShareNode.Listener() {
            long lastPrint;
            @Override public void onDevicesChanged() {}
            @Override public void onPairingChanged(PairingSession s) {}
            @Override public void onPaired(PeerStore.Peer p) {}
            @Override public void onIncomingOffer(Transfer t) {}
            @Override public void onTransferChanged(Transfer t) {
                long now = System.currentTimeMillis();
                if (now - lastPrint > 1000) {
                    lastPrint = now;
                    System.out.println("PROGRESS " + t.state + " " + t.percent() + "% " + (t.speed() / 1024) + " KB/s eta=" + t.etaSeconds() + "s"
                            + (t.error != null ? " " + t.error : ""));
                }
                if (cancelMidway && t.percent() >= 30 && !t.state.isFinal()) n.transfers.cancel(t.id);
                if (t.state == Transfer.State.INTERRUPTED) done.countDown();
            }
            @Override public void onTransferFinished(Transfer t) { done.countDown(); }
        });
        Transfer t = n.sendFiles(p.deviceId, src);
        done.await(Long.parseLong(opt("timeout", "600")), TimeUnit.SECONDS);
        if (t.state == Transfer.State.INTERRUPTED && opts.containsKey("retry-after")) {
            Thread.sleep(Long.parseLong(opt("retry-after", "3")) * 1000);
            final CountDownLatch d2 = new CountDownLatch(1);
            n.setListener(new WiFiShareNode.Listener() {
                @Override public void onDevicesChanged() {}
                @Override public void onPairingChanged(PairingSession s) {}
                @Override public void onPaired(PeerStore.Peer p) {}
                @Override public void onIncomingOffer(Transfer t) {}
                @Override public void onTransferChanged(Transfer t) {}
                @Override public void onTransferFinished(Transfer t) { d2.countDown(); }
            });
            System.out.println("RETRY");
            n.transfers.retry(t.id);
            d2.await(600, TimeUnit.SECONDS);
        }
        System.out.println("RESULT " + t.state + " " + t.filesDone() + "/" + t.fileCount() + " " + t.totalBytes + "B "
                + t.durationMs() + "ms" + (t.error != null ? " " + t.error : ""));
        for (Transfer.FileEntry f : t.files) System.out.println("  " + f.state + " " + f.relPath);
        return t.state == Transfer.State.COMPLETED || (cancelMidway && t.state == Transfer.State.CANCELLED) ? 0 : 1;
    }

    static int fetch(WiFiShareNode n) throws Exception {
        PeerStore.Peer p = peerArg(n, args.get(0));
        String url = n.streamUrl(p.deviceId, args.get(1));
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(java.net.Proxy.NO_PROXY);
        if (opts.containsKey("range")) c.setRequestProperty("Range", "bytes=" + opt("range", ""));
        int st = c.getResponseCode();
        System.out.println("STATUS " + st + " " + c.getHeaderField("Content-Range") + " len=" + c.getHeaderField("Content-Length"));
        if (st >= 300) return 1;
        InputStream in = c.getInputStream();
        OutputStream out = new FileOutputStream(args.get(2));
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        out.close();
        in.close();
        System.out.println("SHA256 " + FileUtil.hashFile(new File(args.get(2)), -1));
        return 0;
    }
}
