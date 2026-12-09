package com.wifishare.app;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.Build;

import com.wifishare.core.Log;
import com.wifishare.core.WiFiShareNode;

/** Aplicación: preferencias, historial, canales de notificación y arranque del servicio. */
public final class App extends Application {
    private static App instance;
    private Prefs prefs;
    private HistoryDb history;
    volatile WiFiShareNode node;
    volatile String nodeError;

    public static final String CH_SERVICE = "service";
    public static final String CH_INCOMING = "incoming";
    public static final String CH_DONE = "done";

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = new Prefs(this);
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityStarted(android.app.Activity a) {}
            @Override public void onActivityResumed(android.app.Activity a) { resumed++; }
            @Override public void onActivityPaused(android.app.Activity a) { resumed--; }
            @Override public void onActivityStopped(android.app.Activity a) {}
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(android.app.Activity a) {}
        });
        history = new HistoryDb(this);
        Log.setSink(new Log.Sink() {
            @Override public void log(char level, String tag, String msg) {
                if (level == 'E') android.util.Log.e("WS/" + tag, msg);
                else if (level == 'W') android.util.Log.w("WS/" + tag, msg);
                else android.util.Log.i("WS/" + tag, msg);
            }
        });
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            NotificationChannel svc = new NotificationChannel(CH_SERVICE, "Servicio activo", NotificationManager.IMPORTANCE_LOW);
            svc.setDescription("Mantiene WiFi Share visible en la red para recibir archivos");
            svc.setShowBadge(false);
            NotificationChannel in = new NotificationChannel(CH_INCOMING, "Solicitudes entrantes", NotificationManager.IMPORTANCE_HIGH);
            in.setDescription("Archivos y vinculaciones que requieren tu confirmación");
            NotificationChannel done = new NotificationChannel(CH_DONE, "Transferencias terminadas", NotificationManager.IMPORTANCE_DEFAULT);
            nm.createNotificationChannel(svc);
            nm.createNotificationChannel(in);
            nm.createNotificationChannel(done);
        }
    }

    private int resumed;

    public static App get() { return instance; }

    /** true si alguna pantalla de la app está visible. */
    public boolean isForeground() { return resumed > 0; }

    public static Prefs prefs() { return instance.prefs; }

    public static HistoryDb history() { return instance.history; }

    /** Nodo activo o null si el servicio aún no arrancó. */
    public static WiFiShareNode node() { return instance.node; }

    public static String nodeError() { return instance.nodeError; }

    public void ensureService() {
        if (node != null) return;
        Intent i = new Intent(this, NodeService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception e) {
            nodeError = "No se pudo iniciar el servicio: " + e.getMessage();
        }
    }
}
