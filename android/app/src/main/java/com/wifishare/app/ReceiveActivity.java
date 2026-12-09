package com.wifishare.app;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.wifishare.core.Protocol;
import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.transfer.Transfer;

import java.util.List;

/**
 * Recibir: muestra el QR de vinculación (de un solo uso, se renueva), las IP del servidor y
 * la huella del dispositivo. Las solicitudes llegan aquí y por notificación.
 */
public final class ReceiveActivity extends BaseActivity {
    private ImageView qr;
    private TextView qrInfo;
    private LinearLayout incoming;
    private final Handler h = new Handler();
    private final Runnable renew = new Runnable() {
        @Override public void run() { refreshQr(); h.postDelayed(this, Protocol.QR_TOKEN_TTL_MS - 30000); }
    };

    @Override protected String screenTitle() { return "Recibir archivos"; }

    @Override protected void build(LinearLayout body) {
        WiFiShareNode n = App.node();
        boolean wide = Ui.screenWidthDp(this) >= 600;
        LinearLayout top = wide ? Ui.hbox(this) : Ui.vbox(this);
        top.setBaselineAligned(false);

        LinearLayout qrCard = Ui.card(this);
        qrCard.setGravity(Gravity.CENTER_HORIZONTAL);
        qrCard.addView(Ui.text(this, "Escanea este código desde WiFi Share en el otro dispositivo", 14, true, false));
        qr = new ImageView(this);
        int size = Math.min(Ui.dp(this, 260), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 80));
        LinearLayout.LayoutParams qlp = Ui.lp(size, size);
        qlp.topMargin = Ui.dp(this, 12);
        qr.setBackground(ThemeEngine.pill(this, 0xFFFFFFFF));
        qr.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        qrCard.addView(qr, qlp);
        qrInfo = Ui.text(this, "", 12, false, true);
        qrInfo.setGravity(Gravity.CENTER);
        qrInfo.setPadding(0, Ui.dp(this, 8), 0, 0);
        qrCard.addView(qrInfo);

        LinearLayout info = Ui.card(this);
        info.addView(Ui.text(this, "Este dispositivo", 13, false, true));
        info.addView(Ui.text(this, App.prefs().deviceName(), 22, true, false));
        info.addView(Ui.spacer(this, 8));
        List<NetInfo.Iface> ifs = NetInfo.interfaces();
        if (ifs.isEmpty()) info.addView(Ui.text(this, "Sin red local. Conéctate a una Wi-Fi o crea un Hotspot.", 14, true, false));
        for (NetInfo.Iface f : ifs)
            info.addView(Ui.row(this, f.hotspot ? R.drawable.ic_hotspot : R.drawable.ic_wifi,
                    f.ip + (n != null ? " : " + n.port() : ""), f.hotspot ? "Hotspot de este teléfono" : "Red " + f.name, null));
        info.addView(Ui.spacer(this, 6));
        info.addView(Ui.text(this, "Huella de seguridad", 12, false, true));
        info.addView(Ui.text(this, n != null ? n.identity.fingerprint : "—", 16, true, false));
        info.addView(Ui.text(this, "Si vinculas sin QR, ambos dispositivos mostrarán el mismo código de 6 dígitos para confirmar.", 12, false, true));
        info.addView(Ui.spacer(this, 8));
        final Switch auto = Ui.toggle(this, "Aceptar automáticamente de dispositivos vinculados", App.prefs().autoAccept());
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean v) { App.prefs().autoAccept(v); NodeService.reload(ReceiveActivity.this); }
        });
        info.addView(auto);
        info.addView(Ui.button(this, "Ver archivos recibidos", R.drawable.ic_folder, false, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(ReceiveActivity.this, ReceivedActivity.class)); }
        }), Ui.lp(-2, -2));

        if (wide) {
            top.addView(qrCard, new LinearLayout.LayoutParams(0, -2, 1f));
            top.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
        } else {
            top.addView(qrCard);
            top.addView(info);
        }
        body.addView(top);

        body.addView(Ui.section(this, "Recepciones"));
        incoming = Ui.vbox(this);
        body.addView(incoming);
        refreshIncoming();
        refreshQr();
    }

    private void refreshQr() {
        WiFiShareNode n = App.node();
        if (qr == null) return;
        if (n == null) { qrInfo.setText("Iniciando el servicio…"); return; }
        List<String> ips = NetInfo.ips();
        if (ips.isEmpty()) { qr.setImageBitmap(null); qrInfo.setText("Sin red local: no hay dirección que compartir."); return; }
        String payload = n.pairing.qrPayload(ips, n.pairing.newQrToken());
        Bitmap b = QrUtil.encode(payload, Ui.dp(this, 260), 0xFF111111, 0xFFFFFFFF);
        qr.setImageBitmap(b);
        qrInfo.setText("Válido 5 minutos y para un solo uso · se renueva solo\n"
                + (App.prefs().password().length() > 0 ? "Este equipo pide contraseña al vincular" : "Sin contraseña de vinculación"));
    }

    private void refreshIncoming() {
        if (incoming == null) return;
        incoming.removeAllViews();
        WiFiShareNode n = App.node();
        int c = 0;
        if (n != null) for (Transfer t : n.transfers.list()) {
            if (t.outgoing) continue;
            incoming.addView(Rows.transfer(this, t));
            c++;
        }
        if (c == 0) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, "Esperando archivos… Mantén esta app abierta o en segundo plano; recibirás una notificación para aceptar o rechazar.", 13, false, true));
            incoming.addView(card);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        h.postDelayed(renew, Protocol.QR_TOKEN_TTL_MS - 30000);
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(renew);
    }

    private long last;

    @Override public void onEvent(String type, Object payload) {
        if (Bus.NODE.equals(type)) { refreshQr(); refreshIncoming(); }
        if (Bus.TRANSFER.equals(type)) {
            Transfer t = payload instanceof Transfer ? (Transfer) payload : null;
            if (t == null || t.state != Transfer.State.RUNNING || System.currentTimeMillis() - last > 500) {
                last = System.currentTimeMillis();
                refreshIncoming();
            }
        }
        if (Bus.PAIRING.equals(type)) refreshQr(); // el QR usado deja de ser válido
    }
}
