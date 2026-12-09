package com.wifishare.app;

import android.app.Activity;
import android.app.NotificationManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.pairing.PairingSession;
import com.wifishare.core.transfer.Transfer;

/**
 * Diálogo de confirmación: vinculación entrante (comparar código de 6 dígitos) o
 * archivos entrantes (aceptar / rechazar). Se abre desde la notificación o al estar la app visible.
 */
public final class PromptActivity extends Activity implements Bus.Listener {
    private String pairingId, transferId;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setFinishOnTouchOutside(false);
        pairingId = getIntent().getStringExtra("pairing");
        transferId = getIntent().getStringExtra("transfer");
        build();
    }

    @Override protected void onNewIntent(android.content.Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        pairingId = i.getStringExtra("pairing");
        transferId = i.getStringExtra("transfer");
        build();
    }

    private PairingSession pairing(WiFiShareNode n) {
        if (n == null || pairingId == null) return null;
        for (PairingSession s : n.pairing.active()) if (s.id.equals(pairingId)) return s;
        return null;
    }

    private void build() {
        WiFiShareNode n = App.node();
        LinearLayout card = Ui.vbox(this);
        card.setBackground(Ui.dialogBg(this));
        int p = Ui.dp(this, 22);
        card.setPadding(p, p, p, p);
        LinearLayout btns = Ui.hbox(this);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, Ui.dp(this, 18), 0, 0);

        final PairingSession s = pairing(n);
        final Transfer t = n == null || transferId == null ? null : n.transfers.get(transferId);
        if (s != null && s.state == PairingSession.State.PENDING) {
            card.addView(Ui.iconBadge(this, R.drawable.ic_shield, 52));
            card.addView(pad(Ui.title(this, "Vincular con " + s.peerName + "?")));
            card.addView(Ui.text(this, platformLabel(s.peerPlatform) + (s.peerModel != null && s.peerModel.length() > 0 ? " · " + s.peerModel : "")
                    + "\nIP " + s.peerHost, 13, false, true));
            if (s.viaQr) {
                card.addView(pad(Ui.text(this, "El otro dispositivo escaneó tu código QR.", 14, false, false)));
            } else {
                card.addView(pad(Ui.text(this, "Comprueba que este código es el mismo que aparece en el otro dispositivo:", 14, false, false)));
                TextView code = Ui.text(this, s.sasDisplay(), 40, true, false);
                code.setTextColor(ThemeEngine.accent(this));
                code.setGravity(Gravity.CENTER);
                code.setLetterSpacing(0.12f);
                card.addView(code, Ui.matchWrap());
            }
            card.addView(Ui.text(this, "Huella: " + s.peerFingerprint, 12, false, true));
            btns.addView(Ui.button(this, "Rechazar", R.drawable.ic_close, false, new View.OnClickListener() {
                @Override public void onClick(View v) { respondPairing(s, false); }
            }));
            btns.addView(gap());
            btns.addView(Ui.button(this, s.viaQr ? "Vincular" : "Coinciden", R.drawable.ic_check, true, new View.OnClickListener() {
                @Override public void onClick(View v) { respondPairing(s, true); }
            }));
        } else if (t != null && t.state == Transfer.State.ASKING_USER) {
            card.addView(Ui.iconBadge(this, R.drawable.ic_receive, 52));
            card.addView(pad(Ui.title(this, t.peerName + " quiere enviarte archivos")));
            card.addView(Ui.text(this, t.fileCount() + " archivo(s) · " + Ui.size(t.totalBytes), 15, true, false));
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (Transfer.FileEntry f : t.files) {
                if (shown++ == 6) { sb.append("… y ").append(t.fileCount() - 6).append(" más"); break; }
                sb.append("• ").append(f.relPath).append("  (").append(Ui.size(f.size)).append(")\n");
            }
            card.addView(pad(Ui.text(this, sb.toString().trim(), 13, false, true)));
            card.addView(Ui.text(this, "Se guardarán en " + AndroidStorage.root(this).getAbsolutePath(), 12, false, true));
            btns.addView(Ui.button(this, "Rechazar", R.drawable.ic_close, false, new View.OnClickListener() {
                @Override public void onClick(View v) { respondTransfer(t, false); }
            }));
            btns.addView(gap());
            btns.addView(Ui.button(this, "Aceptar", R.drawable.ic_check, true, new View.OnClickListener() {
                @Override public void onClick(View v) { respondTransfer(t, true); }
            }));
        } else {
            card.addView(Ui.title(this, "Solicitud no disponible"));
            card.addView(pad(Ui.text(this, "La solicitud ya fue respondida, caducó o se canceló en el otro dispositivo.", 14, false, true)));
            btns.addView(Ui.button(this, "Cerrar", 0, true, new View.OnClickListener() {
                @Override public void onClick(View v) { finish(); }
            }));
        }
        card.addView(btns, Ui.matchWrap());
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(card);
        setContentView(sv);
        getWindow().setLayout(Math.min(Ui.dp(this, 480), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 24)), -2);
    }

    private View pad(View v) {
        v.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        return v;
    }

    private View gap() {
        View v = new View(this);
        v.setLayoutParams(Ui.lp(Ui.dp(this, 10), 1));
        return v;
    }

    static String platformLabel(String p) {
        if ("windows".equals(p)) return "PC con Windows";
        if ("android".equals(p)) return "Android";
        return p == null ? "Dispositivo" : p;
    }

    private void respondPairing(PairingSession s, boolean ok) {
        WiFiShareNode n = App.node();
        if (n != null) n.pairing.respond(s.id, ok);
        cancelNotif(s.id.hashCode());
        finish();
    }

    private void respondTransfer(final Transfer t, final boolean ok) {
        final WiFiShareNode n = App.node();
        if (n != null) new Thread(new Runnable() {
            @Override public void run() { if (ok) n.transfers.accept(t.id); else n.transfers.reject(t.id); }
        }).start();
        cancelNotif(t.id.hashCode());
        if (ok) startActivity(new android.content.Intent(this, TransfersActivity.class));
        finish();
    }

    private void cancelNotif(int id) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(id);
    }

    @Override protected void onResume() { super.onResume(); Bus.register(this); }

    @Override protected void onPause() { super.onPause(); Bus.unregister(this); }

    @Override public void onEvent(String type, Object payload) {
        // Si la solicitud caduca o se cancela remotamente, se actualiza el diálogo.
        if (Bus.PAIRING.equals(type) && payload instanceof PairingSession && ((PairingSession) payload).id.equals(pairingId)
                && ((PairingSession) payload).finished()) build();
        if (Bus.TRANSFER.equals(type) && payload instanceof Transfer && ((Transfer) payload).id.equals(transferId)
                && ((Transfer) payload).state != Transfer.State.ASKING_USER) build();
    }
}
