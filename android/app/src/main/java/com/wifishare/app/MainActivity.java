package com.wifishare.app;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.transfer.Transfer;

import java.util.ArrayList;
import java.util.List;

/** Panel principal: identidad, estado de red, accesos, dispositivos y transferencias activas. */
public final class MainActivity extends BaseActivity {
    private LinearLayout devicesBox, transfersBox;
    private TextView statusText, statusSub;
    private View statusDot;
    private final Handler handler = new Handler();
    private long lastTransferRefresh;

    @Override protected String screenTitle() { return "WiFi Share"; }

    @Override protected boolean showBack() { return false; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33 && !App.prefs().raw().getBoolean("askedNotif", false)) {
            App.prefs().raw().edit().putBoolean("askedNotif", true).apply();
            withPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, new Runnable() { @Override public void run() {} });
        }
        // Android 6–10: guardar en Descargas/WiFiShare requiere permiso de almacenamiento.
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 29 && !App.prefs().raw().getBoolean("askedStorage", false)) {
            App.prefs().raw().edit().putBoolean("askedStorage", true).apply();
            withPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, new Runnable() { @Override public void run() {} });
        }
    }

    @Override protected void addTopActions(LinearLayout bar) {
        bar.addView(Ui.iconButton(this, R.drawable.ic_settings, "Ajustes", go(SettingsActivity.class)));
    }

    private View.OnClickListener go(final Class<?> c) {
        return new View.OnClickListener() { @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, c)); } };
    }

    @Override protected void build(LinearLayout body) {
        // Tarjeta de identidad y estado
        LinearLayout head = Ui.card(this);
        LinearLayout r = Ui.hbox(this);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        r.addView(logo, Ui.lp(Ui.dp(this, 56), Ui.dp(this, 56)));
        LinearLayout col = Ui.vbox(this);
        col.setPadding(Ui.dp(this, 14), 0, 0, 0);
        col.addView(Ui.text(this, App.prefs().deviceName(), 20, true, false));
        LinearLayout st = Ui.hbox(this);
        statusDot = Rows.dot(this, false);
        ((LinearLayout.LayoutParams) statusDot.getLayoutParams()).leftMargin = 0;
        st.addView(statusDot);
        statusText = Ui.text(this, "", 14, true, false);
        st.addView(statusText);
        col.addView(st);
        statusSub = Ui.text(this, "", 12, false, true);
        col.addView(statusSub);
        r.addView(col, Ui.weight(1));
        head.addView(r);
        TextView motto = Ui.text(this, "Comparte sin límites, sin cables y sin Internet.", 13, false, true);
        motto.setPadding(0, Ui.dp(this, 10), 0, 0);
        head.addView(motto);
        body.addView(head);

        // Acciones principales
        List<View> tiles = new ArrayList<View>();
        tiles.add(Ui.tile(this, R.drawable.ic_send, "Enviar archivos", "Fotos, vídeos, documentos o carpetas", go(SendActivity.class)));
        tiles.add(Ui.tile(this, R.drawable.ic_receive, "Recibir archivos", "Muestra tu QR, código e IP", go(ReceiveActivity.class)));
        tiles.add(Ui.tile(this, R.drawable.ic_pc, "Conectar con Windows", "Vincular PC, Android o tableta", go(ConnectActivity.class)));
        tiles.add(Ui.tile(this, R.drawable.ic_hotspot, "Crear Hotspot", "Red propia sin router", go(HotspotActivity.class)));
        tiles.add(Ui.tile(this, R.drawable.ic_library, "Biblioteca", "Vídeos e imágenes de tus dispositivos", go(LibraryActivity.class)));
        tiles.add(Ui.tile(this, R.drawable.ic_folder, "Recibidos", "Gestionar archivos recibidos", go(ReceivedActivity.class)));
        tiles.add(Ui.tile(this, R.drawable.ic_history, "Transferencias", "En curso e historial", go(TransfersActivity.class)));
        tiles.add(Ui.tile(this, R.drawable.ic_settings, "Ajustes", "Apariencia, seguridad y almacenamiento", go(SettingsActivity.class)));
        body.addView(Rows.grid(this, tiles, Ui.columns(this, 170)));

        // Dispositivos
        LinearLayout dh = Ui.hbox(this);
        dh.addView(Ui.section(this, "Dispositivos disponibles"), Ui.weight(1));
        dh.addView(Ui.iconButton(this, R.drawable.ic_refresh, "Buscar", new View.OnClickListener() {
            @Override public void onClick(View v) {
                WiFiShareNode n = App.node();
                if (n != null) { n.scan(); toast("Buscando dispositivos en la red local…"); }
            }
        }));
        body.addView(dh);
        devicesBox = Ui.card(this);
        body.addView(devicesBox);

        body.addView(Ui.section(this, "Transferencias activas"));
        transfersBox = Ui.vbox(this);
        body.addView(transfersBox);
        refreshAll();
    }

    private void refreshAll() {
        refreshStatus();
        refreshDevices();
        refreshTransfers();
    }

    private void refreshStatus() {
        WiFiShareNode n = App.node();
        boolean net = NetInfo.hasLocalNetwork();
        if (n == null) {
            statusText.setText(App.nodeError() != null ? "Servicio detenido" : "Iniciando…");
            statusSub.setText(App.nodeError() != null ? App.nodeError() : "Preparando el servidor local");
        } else if (!net) {
            statusText.setText("Sin red local");
            statusSub.setText("Conéctate a una red Wi-Fi o crea un Hotspot");
        } else {
            statusText.setText("Listo para compartir");
            List<String> ips = NetInfo.ips();
            statusSub.setText(NetInfo.summary(this) + " · puerto " + n.port() + (ips.size() > 1 ? " · " + ips.size() + " redes" : ""));
        }
        android.graphics.drawable.GradientDrawable g = (android.graphics.drawable.GradientDrawable) statusDot.getBackground();
        g.setColor(n != null && net ? 0xFF22C55E : n == null && App.nodeError() != null ? 0xFFE5484D : 0xFFF59E0B);
    }

    private void refreshDevices() {
        devicesBox.removeAllViews();
        final WiFiShareNode n = App.node();
        List<Rows.Dev> devs = Rows.devices(n);
        if (devs.isEmpty()) {
            TextView t = Ui.text(this, n == null ? "Esperando al servicio…"
                    : "No se han detectado dispositivos. Abre WiFi Share en el otro equipo dentro de la misma red, o usa «Conectar con Windows» para vincular por QR, código o IP.", 13, false, true);
            devicesBox.addView(t);
            devicesBox.addView(Ui.spacer(this, 8));
            devicesBox.addView(Ui.button(this, "Vincular un dispositivo", R.drawable.ic_link, true, go(ConnectActivity.class)), Ui.lp(-2, -2));
            return;
        }
        int shown = 0;
        for (final Rows.Dev d : devs) {
            if (shown++ > 0) devicesBox.addView(Ui.divider(this));
            LinearLayout row = Ui.row(this, Rows.platformIcon(d.platform), d.name, Rows.devSubtitle(d), Rows.dot(this, d.online));
            Ui.pressable(row);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (d.paired) startActivity(new Intent(MainActivity.this, SendActivity.class).putExtra("peer", d.id));
                    else startActivity(new Intent(MainActivity.this, ConnectActivity.class).putExtra("pairHost", d.host)
                            .putExtra("pairPort", d.port).putExtra("pairFp", d.found != null ? d.found.fingerprint : null));
                }
            });
            devicesBox.addView(row);
        }
    }

    private void refreshTransfers() {
        lastTransferRefresh = System.currentTimeMillis();
        transfersBox.removeAllViews();
        WiFiShareNode n = App.node();
        int count = 0;
        if (n != null) for (Transfer t : n.transfers.list()) {
            if (t.state.isFinal() && System.currentTimeMillis() - t.finishedAt > 60000) continue;
            transfersBox.addView(Rows.transfer(this, t));
            count++;
        }
        if (count == 0) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, "No hay transferencias en curso.", 13, false, true));
            c.setGravity(Gravity.CENTER_VERTICAL);
            transfersBox.addView(c);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refreshStatus();
            handler.postDelayed(this, 4000);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        if (statusText != null) refreshAll();
        handler.postDelayed(tick, 4000);
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override public void onEvent(String type, Object payload) {
        if (statusText == null) return;
        if (Bus.DEVICES.equals(type)) refreshDevices();
        else if (Bus.NODE.equals(type)) refreshAll();
        else if (Bus.TRANSFER.equals(type)) {
            // Limitar el redibujado a ~2 por segundo durante la transferencia
            Transfer t = payload instanceof Transfer ? (Transfer) payload : null;
            if (t == null || t.state != Transfer.State.RUNNING || System.currentTimeMillis() - lastTransferRefresh > 500) refreshTransfers();
        }
    }
}
