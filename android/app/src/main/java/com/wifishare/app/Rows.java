package com.wifishare.app;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wifishare.core.PeerStore;
import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.discovery.Discovery;
import com.wifishare.core.transfer.Transfer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Filas reutilizables: transferencias activas y dispositivos (vinculados + detectados). */
final class Rows {
    private Rows() {}

    static String stateLabel(Transfer t) {
        switch (t.state) {
            case WAITING_ACCEPT: return "Esperando a que " + t.peerName + " acepte";
            case ASKING_USER: return "Pendiente de tu confirmación";
            case RUNNING: return t.percent() + "% · " + Ui.speed(t.speed()) + " · quedan " + Ui.duration(t.etaSeconds());
            case RETRYING: return "Conexión perdida · reintentando…" + (t.error != null ? " (" + t.error + ")" : "");
            case INTERRUPTED: return "Interrumpida · se puede reanudar";
            case COMPLETED: return "Completada en " + Ui.duration(t.durationMs() / 1000);
            case FAILED: return "Falló" + (t.error != null ? ": " + t.error : "");
            case REJECTED: return "Rechazada";
            case CANCELLED: return "Cancelada";
            default: return t.state.name();
        }
    }

    static int stateColor(Activity a, Transfer t) {
        switch (t.state) {
            case COMPLETED: return 0xFF22A06B;
            case FAILED: case REJECTED: return 0xFFE5484D;
            case CANCELLED: case INTERRUPTED: return 0xFF9AA0A6;
            case RETRYING: return 0xFFF59E0B;
            default: return ThemeEngine.accent(a);
        }
    }

    /** Tarjeta de una transferencia con progreso, velocidad, tiempo restante y acciones. */
    static View transfer(final Activity a, final Transfer t) {
        LinearLayout card = Ui.card(a);
        LinearLayout head = Ui.row(a, t.outgoing ? R.drawable.ic_send : R.drawable.ic_receive,
                (t.outgoing ? "Para " : "De ") + t.peerName,
                t.title() + " · " + t.filesDone() + "/" + t.fileCount() + " archivo(s) · " + Ui.size(t.doneBytes()) + " de " + Ui.size(t.totalBytes),
                null);
        card.addView(head);
        Ui.Progress p = new Ui.Progress(a);
        p.set(t.totalBytes == 0 ? (t.state == Transfer.State.COMPLETED ? 1 : 0) : t.doneBytes() / (float) t.totalBytes, stateColor(a, t));
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.height = Ui.dp(a, 6);
        lp.topMargin = Ui.dp(a, 6);
        card.addView(p, lp);
        LinearLayout foot = Ui.hbox(a);
        foot.setPadding(0, Ui.dp(a, 8), 0, 0);
        TextView st = Ui.text(a, stateLabel(t) + (t.currentFile != null && t.state == Transfer.State.RUNNING ? "\n" + t.currentFile : ""), 12, false, true);
        foot.addView(st, Ui.weight(1));
        final WiFiShareNode n = App.node();
        if (n != null) {
            if (!t.state.isFinal() && t.state != Transfer.State.ASKING_USER) {
                foot.addView(Ui.iconButton(a, R.drawable.ic_close, "Cancelar", new View.OnClickListener() {
                    @Override public void onClick(View v) { bg(new Runnable() { @Override public void run() { n.transfers.cancel(t.id); } }); }
                }));
            }
            if (t.outgoing && (t.state == Transfer.State.FAILED || t.state == Transfer.State.INTERRUPTED)) {
                foot.addView(Ui.iconButton(a, R.drawable.ic_refresh, "Reintentar", new View.OnClickListener() {
                    @Override public void onClick(View v) { bg(new Runnable() { @Override public void run() { n.transfers.retry(t.id); } }); }
                }));
            }
            if (t.state == Transfer.State.ASKING_USER) {
                foot.addView(Ui.button(a, "Revisar", R.drawable.ic_check, true, new View.OnClickListener() {
                    @Override public void onClick(View v) { a.startActivity(new Intent(a, PromptActivity.class).putExtra("transfer", t.id)); }
                }));
            }
            if (!t.outgoing && t.state == Transfer.State.COMPLETED) {
                foot.addView(Ui.iconButton(a, R.drawable.ic_folder, "Ver recibidos", new View.OnClickListener() {
                    @Override public void onClick(View v) { a.startActivity(new Intent(a, ReceivedActivity.class)); }
                }));
            }
        }
        card.addView(foot);
        return card;
    }

    static void bg(Runnable r) { new Thread(r, "ws-ui-action").start(); }

    /** Dispositivo combinado: vinculado y/o detectado en la red ahora. */
    static final class Dev {
        String id, name, platform, host;
        int port;
        boolean paired, online;
        PeerStore.Peer peer;
        Discovery.Device found;
    }

    static List<Dev> devices(WiFiShareNode n) {
        List<Dev> out = new ArrayList<Dev>();
        if (n == null) return out;
        List<Discovery.Device> found = n.discovered();
        for (PeerStore.Peer p : n.peers.all()) {
            Dev d = new Dev();
            d.id = p.deviceId; d.name = p.name; d.platform = p.platform; d.host = p.host; d.port = p.port;
            d.paired = true; d.peer = p;
            for (Discovery.Device f : found) if (f.deviceId.equals(p.deviceId)) { d.online = true; d.found = f; d.host = f.host; d.port = f.port; d.name = f.name; }
            out.add(d);
        }
        for (Discovery.Device f : found) {
            if (n.peers.get(f.deviceId) != null || n.peers.isBlocked(f.deviceId)) continue;
            Dev d = new Dev();
            d.id = f.deviceId; d.name = f.name; d.platform = f.platform; d.host = f.host; d.port = f.port;
            d.online = true; d.found = f;
            out.add(d);
        }
        Collections.sort(out, new Comparator<Dev>() {
            @Override public int compare(Dev x, Dev y) {
                if (x.online != y.online) return x.online ? -1 : 1;
                if (x.paired != y.paired) return x.paired ? -1 : 1;
                return String.valueOf(x.name).compareToIgnoreCase(String.valueOf(y.name));
            }
        });
        return out;
    }

    static int platformIcon(String platform) { return "windows".equals(platform) ? R.drawable.ic_pc : R.drawable.ic_phone; }

    static String devSubtitle(Dev d) {
        String s = PromptActivity.platformLabel(d.platform);
        s += d.online ? " · en línea · " + d.host : " · no detectado ahora" + (d.host != null ? " (última IP " + d.host + ")" : "");
        return s + (d.paired ? " · vinculado" : " · sin vincular");
    }

    /** Punto de estado (verde en línea / gris). */
    static View dot(Activity a, boolean on) {
        View v = new View(a);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(on ? 0xFF22C55E : 0xFF9AA0A6);
        v.setBackground(g);
        LinearLayout.LayoutParams lp = Ui.lp(Ui.dp(a, 10), Ui.dp(a, 10));
        lp.setMargins(Ui.dp(a, 8), 0, Ui.dp(a, 4), 0);
        v.setLayoutParams(lp);
        return v;
    }

    /** Cuadrícula adaptable: tantas columnas como quepan (teléfono 2, tableta 3–4). */
    static LinearLayout grid(Activity a, List<View> items, int cols) {
        LinearLayout g = Ui.vbox(a);
        for (int i = 0; i < items.size(); i += cols) {
            LinearLayout r = Ui.hbox(a);
            r.setBaselineAligned(false);
            for (int j = 0; j < cols; j++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                lp.setMargins(Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4));
                if (i + j < items.size()) r.addView(items.get(i + j), lp);
                else r.addView(new View(a), lp);
            }
            g.addView(r, Ui.matchWrap());
        }
        return g;
    }

    interface OnPick { void pick(int index); }

    /** Selector segmentado tipo píldora (filtros, pestañas, modos). */
    static View chips(final Activity a, String[] labels, int selected, final OnPick cb) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.hbox(a);
        int acc = ThemeEngine.accent(a);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = Ui.text(a, labels[i], 13, true, false);
            boolean on = i == selected;
            t.setBackground(on ? ThemeEngine.pill(a, acc) : ThemeEngine.glass(a, 18));
            if (on) t.setTextColor(0xFFFFFFFF);
            t.setPadding(Ui.dp(a, 14), Ui.dp(a, 7), Ui.dp(a, 14), Ui.dp(a, 7));
            LinearLayout.LayoutParams lp = Ui.lp(-2, -2);
            lp.setMargins(0, Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 4));
            Ui.pressable(t);
            t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { cb.pick(idx); } });
            row.addView(t, lp);
        }
        hs.addView(row);
        return hs;
    }
}
