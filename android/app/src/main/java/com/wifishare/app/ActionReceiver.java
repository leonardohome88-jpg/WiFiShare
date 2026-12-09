package com.wifishare.app;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.wifishare.core.WiFiShareNode;

/** Botones "Aceptar"/"Rechazar" de la notificación de archivos entrantes. */
public final class ActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String id = i.getStringExtra("id");
        WiFiShareNode n = App.node();
        if (id == null || n == null) return;
        if ("accept".equals(i.getAction())) n.transfers.accept(id);
        else if ("reject".equals(i.getAction())) n.transfers.reject(id);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(id.hashCode());
    }
}
