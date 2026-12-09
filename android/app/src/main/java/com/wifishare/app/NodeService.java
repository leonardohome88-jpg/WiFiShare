package com.wifishare.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.wifishare.core.PeerStore;
import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.pairing.PairingSession;
import com.wifishare.core.transfer.Transfer;

import java.io.File;

/**
 * Servicio en primer plano que aloja el nodo WiFi Share: servidor local, descubrimiento,
 * transferencias en segundo plano. Mantiene los bloqueos Wi-Fi/multicast solo mientras hace falta.
 */
public final class NodeService extends Service implements WiFiShareNode.Listener {
    private static final int NOTIF_ID = 1;
    private WiFiShareNode node;
    private WifiManager.MulticastLock multicastLock;
    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock wakeLock;
    private int activeTransfers;
    private long lastNotif;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        startForegroundCompat(buildStatus("Iniciando…"));
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            multicastLock = wm.createMulticastLock("wifishare-discovery");
            multicastLock.setReferenceCounted(false);
            multicastLock.acquire();
            wifiLock = wm.createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wifishare-transfer");
            wifiLock.setReferenceCounted(false);
        }
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifishare:transfer");
            wakeLock.setReferenceCounted(false);
        }
        new Thread(new Runnable() { @Override public void run() { startNode(); } }, "ws-start").start();
    }

    private void startNode() {
        try {
            WiFiShareNode.Config c = new WiFiShareNode.Config();
            App.prefs().applyTo(c);
            c.platform = "android";
            c.model = Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE;
            c.appVersion = BuildConfigCompat.versionName(this);
            AndroidStorage storage = new AndroidStorage(this);
            node = new WiFiShareNode(new File(getFilesDir(), "node"), c, storage, new MediaLibrary(this));
            node.setListener(this);
            node.start();
            App.get().node = node;
            App.get().nodeError = null;
            updateStatus();
            Bus.post(Bus.NODE, null);
        } catch (Exception e) {
            App.get().nodeError = "No se pudo iniciar el servidor local: " + e.getMessage();
            Bus.post(Bus.NODE, null);
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && "reload".equals(intent.getAction()) && node != null) {
            App.prefs().applyTo(node.config);
            node.transfers.setMaxConcurrent(node.config.maxConcurrent);
            updateStatus();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (node != null) node.stop();
        App.get().node = null;
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        Bus.post(Bus.NODE, null);
        super.onDestroy();
    }

    private void startForegroundCompat(Notification n) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        else startForeground(NOTIF_ID, n);
    }

    private Notification.Builder builder(String channel) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, channel) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_wifi).setColor(0xFF2F8CFF);
        return b;
    }

    static int piFlags() { return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0); }

    private Notification buildStatus(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), piFlags());
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, NodeService.class).setAction("stop"), piFlags());
        Notification.Builder b = builder(App.CH_SERVICE).setContentTitle("WiFi Share está activo").setContentText(text)
                .setOngoing(true).setContentIntent(open).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(R.drawable.ic_close, "Detener", stop).build());
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
        return b.build();
    }

    private void updateStatus() {
        String txt;
        if (node == null) txt = "Iniciando…";
        else if (activeTransfers > 0) txt = activeTransfers + " transferencia(s) en curso";
        else txt = "Visible como «" + node.config.deviceName + "» · " + NetInfo.summary(this);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildStatus(txt));
    }

    private synchronized void recountActive() {
        int n = 0;
        if (node != null) for (Transfer t : node.transfers.list()) if (!t.state.isFinal() && t.state != Transfer.State.INTERRUPTED) n++;
        boolean changed = n != activeTransfers;
        activeTransfers = n;
        if (n > 0) {
            if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(6 * 3600 * 1000L);
        } else {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        }
        if (changed) updateStatus();
    }

    // ------------------------------------------------------------------ eventos del nodo

    @Override public void onDevicesChanged() { Bus.post(Bus.DEVICES, null); }

    @Override public void onPairingChanged(PairingSession s) {
        Bus.post(Bus.PAIRING, s);
        if (s.incoming && s.state == PairingSession.State.PENDING) {
            Intent i = new Intent(this, PromptActivity.class).putExtra("pairing", s.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(this, s.id.hashCode(), i, piFlags());
            Notification n = builder(App.CH_INCOMING).setContentTitle("Solicitud de vinculación")
                    .setContentText(s.peerName + " · código " + s.sasDisplay()).setContentIntent(pi).setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_MESSAGE).setPriority(Notification.PRIORITY_HIGH)
                    .setDefaults(Notification.DEFAULT_ALL).build();
            notifyManager(s.id.hashCode(), n);
            if (App.get().isForeground()) startActivity(i);
        } else if (s.incoming && s.finished()) cancelNotif(s.id.hashCode());
    }

    @Override public void onPaired(PeerStore.Peer p) { Bus.post(Bus.DEVICES, null); }

    @Override public void onIncomingOffer(Transfer t) {
        Bus.post(Bus.TRANSFER, t);
        recountActive();
        if (t.state != Transfer.State.ASKING_USER) return;
        Intent i = new Intent(this, PromptActivity.class).putExtra("transfer", t.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent open = PendingIntent.getActivity(this, t.id.hashCode(), i, piFlags());
        PendingIntent acc = PendingIntent.getBroadcast(this, t.id.hashCode() + 1,
                new Intent(this, ActionReceiver.class).setAction("accept").putExtra("id", t.id), piFlags());
        PendingIntent rej = PendingIntent.getBroadcast(this, t.id.hashCode() + 2,
                new Intent(this, ActionReceiver.class).setAction("reject").putExtra("id", t.id), piFlags());
        Notification n = builder(App.CH_INCOMING).setContentTitle(t.peerName + " quiere enviarte archivos")
                .setContentText(t.fileCount() + " archivo(s) · " + Ui.size(t.totalBytes) + " · " + t.title())
                .setContentIntent(open).setAutoCancel(true).setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
                .addAction(new Notification.Action.Builder(R.drawable.ic_check, "Aceptar", acc).build())
                .addAction(new Notification.Action.Builder(R.drawable.ic_close, "Rechazar", rej).build()).build();
        notifyManager(t.id.hashCode(), n);
        if (App.get().isForeground()) startActivity(i);
    }

    @Override public void onTransferChanged(Transfer t) {
        Bus.post(Bus.TRANSFER, t);
        long now = System.currentTimeMillis();
        if (now - lastNotif > 1000 || t.state != Transfer.State.RUNNING) {
            lastNotif = now;
            recountActive();
            if (t.state == Transfer.State.RUNNING || t.state == Transfer.State.RETRYING) progressNotif(t);
        }
    }

    private void progressNotif(Transfer t) {
        PendingIntent open = PendingIntent.getActivity(this, 5, new Intent(this, TransfersActivity.class), piFlags());
        Notification n = builder(App.CH_SERVICE).setContentTitle((t.outgoing ? "Enviando a " : "Recibiendo de ") + t.peerName)
                .setContentText(t.percent() + "% · " + Ui.speed(t.speed()) + " · " + t.title())
                .setProgress(100, t.percent(), false).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build();
        notifyManager(t.id.hashCode(), n);
    }

    @Override public void onTransferFinished(Transfer t) {
        Bus.post(Bus.TRANSFER, t);
        App.history().record(t);
        Bus.post(Bus.HISTORY, null);
        recountActive();
        String title;
        switch (t.state) {
            case COMPLETED: title = t.outgoing ? "Enviado a " + t.peerName : "Recibido de " + t.peerName; break;
            case REJECTED: title = t.outgoing ? t.peerName + " rechazó la transferencia" : "Transferencia rechazada"; break;
            case CANCELLED: title = "Transferencia cancelada"; break;
            default: title = "La transferencia falló";
        }
        PendingIntent open = PendingIntent.getActivity(this, 6,
                new Intent(this, t.outgoing ? TransfersActivity.class : ReceivedActivity.class), piFlags());
        Notification n = builder(App.CH_DONE).setContentTitle(title)
                .setContentText(t.filesDone() + "/" + t.fileCount() + " archivo(s) · " + Ui.size(t.totalBytes)
                        + (t.error != null ? " · " + t.error : ""))
                .setContentIntent(open).setAutoCancel(true).build();
        notifyManager(t.id.hashCode(), n);
    }

    private void notifyManager(int id, Notification n) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        try { if (nm != null) nm.notify(id, n); } catch (SecurityException ignored) { /* sin permiso de notificaciones */ }
    }

    private void cancelNotif(int id) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(id);
    }

    /** Pide al servicio que vuelva a leer los ajustes. */
    static void reload(Context c) {
        try { c.startService(new Intent(c, NodeService.class).setAction("reload")); } catch (Exception ignored) {}
    }
}
