package com.wifishare.app;

import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.transfer.Transfer;

import java.io.File;
import java.util.Date;
import java.util.List;

/** Transferencias en curso (progreso, velocidad, ETA, cancelar, reintentar) e historial con búsqueda, filtros y orden. */
public final class TransfersActivity extends BaseActivity {
    private static final String[] DIRS = {"all", "in", "out"};
    private static final String[] DIR_L = {"Todas", "Recibidas", "Enviadas"};
    private static final String[] STATES = {"all", "COMPLETED", "FAILED", "CANCELLED", "REJECTED"};
    private static final String[] STATE_L = {"Cualquier estado", "Completadas", "Fallidas", "Canceladas", "Rechazadas"};
    private static final String[] SORTS = {"date", "size", "name", "peer"};
    private static final String[] SORT_L = {"Fecha", "Tamaño", "Nombre", "Dispositivo"};

    private int tab, dir, state, sort;
    private boolean asc;
    private String search = "";
    private LinearLayout list;
    private long last;

    @Override protected String screenTitle() { return "Transferencias"; }

    @Override protected void build(LinearLayout body) {
        body.addView(Rows.chips(this, new String[]{"En curso", "Historial"}, tab, new Rows.OnPick() {
            @Override public void pick(int i) { tab = i; rebuild(); }
        }));
        if (tab == 1) {
            LinearLayout f = Ui.card(this);
            final EditText q = Ui.input(this, "Buscar por archivo o dispositivo", search, false);
            q.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable e) { search = e.toString(); refresh(); }
            });
            f.addView(q);
            f.addView(Rows.chips(this, DIR_L, dir, new Rows.OnPick() { @Override public void pick(int i) { dir = i; rebuild(); } }));
            f.addView(Rows.chips(this, STATE_L, state, new Rows.OnPick() { @Override public void pick(int i) { state = i; rebuild(); } }));
            LinearLayout so = Ui.hbox(this);
            so.addView(Rows.chips(this, SORT_L, sort, new Rows.OnPick() { @Override public void pick(int i) { sort = i; rebuild(); } }), Ui.weight(1));
            so.addView(Ui.button(this, asc ? "Asc." : "Desc.", 0, false, new View.OnClickListener() {
                @Override public void onClick(View v) { asc = !asc; rebuild(); }
            }));
            f.addView(so);
            long[] tot = App.history().totals();
            f.addView(Ui.text(this, "Total recibido: " + Ui.size(tot[0]) + " · enviado: " + Ui.size(tot[1]), 12, false, true));
            body.addView(f);
        }
        list = Ui.vbox(this);
        body.addView(list);
        refresh();
    }

    @Override protected void addTopActions(LinearLayout bar) {
        bar.addView(Ui.iconButton(this, R.drawable.ic_trash, "Limpiar", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (tab == 0) {
                    WiFiShareNode n = App.node();
                    if (n != null) n.transfers.clearFinished();
                    refresh();
                } else {
                    Ui.dialog(TransfersActivity.this, "¿Borrar todo el historial?",
                            Ui.text(TransfersActivity.this, "Se eliminan los registros, no los archivos recibidos.", 14, false, true),
                            "Borrar", new Runnable() { @Override public void run() { App.history().clear(); refresh(); } }, "Cancelar", null);
                }
            }
        }));
    }

    private void refresh() {
        if (list == null) return;
        last = System.currentTimeMillis();
        list.removeAllViews();
        if (tab == 0) {
            WiFiShareNode n = App.node();
            List<Transfer> ts = n == null ? null : n.transfers.list();
            if (ts == null || ts.isEmpty()) { empty("No hay transferencias en esta sesión. Las terminadas quedan en el Historial."); return; }
            for (int i = ts.size() - 1; i >= 0; i--) list.addView(Rows.transfer(this, ts.get(i)));
            return;
        }
        List<HistoryDb.Entry> es = App.history().query(search, DIRS[dir], STATES[state], SORTS[sort], asc);
        if (es.isEmpty()) { empty(search.length() > 0 ? "Sin resultados para «" + search + "»." : "El historial está vacío."); return; }
        LinearLayout card = Ui.card(this);
        int c = 0;
        for (final HistoryDb.Entry e : es) {
            if (c++ > 0) card.addView(Ui.divider(this));
            String when = DateFormat.getDateFormat(this).format(new Date(e.finishedAt)) + " " + DateFormat.getTimeFormat(this).format(new Date(e.finishedAt));
            LinearLayout row = Ui.row(this, "in".equals(e.direction) ? R.drawable.ic_receive : R.drawable.ic_send,
                    e.title, ("in".equals(e.direction) ? "De " : "Para ") + e.peerName + " · " + when + "\n"
                            + e.fileCount + " archivo(s) · " + Ui.size(e.totalBytes) + " · " + stateName(e.state)
                            + (e.durationMs > 0 ? " · " + Ui.duration(e.durationMs / 1000) : ""), null);
            Ui.pressable(row);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { details(e); } });
            card.addView(row);
        }
        list.addView(card);
    }

    static String stateName(String s) {
        if ("COMPLETED".equals(s)) return "Completada";
        if ("FAILED".equals(s)) return "Fallida";
        if ("CANCELLED".equals(s)) return "Cancelada";
        if ("REJECTED".equals(s)) return "Rechazada";
        return s;
    }

    private void empty(String msg) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.text(this, msg, 13, false, true));
        list.addView(c);
    }

    private void details(final HistoryDb.Entry e) {
        LinearLayout c = Ui.vbox(this);
        c.addView(Ui.text(this, ("in".equals(e.direction) ? "Origen: " : "Destino: ") + e.peerName, 14, true, false));
        c.addView(Ui.text(this, "Inicio: " + new Date(e.startedAt) + "\nFin: " + new Date(e.finishedAt)
                + "\nDuración: " + Ui.duration(e.durationMs / 1000) + "\nTamaño: " + Ui.size(e.totalBytes)
                + (e.durationMs > 1000 ? " · media " + Ui.speed(e.totalBytes * 1000 / e.durationMs) : "")
                + "\nEstado: " + stateName(e.state) + (e.error != null ? " (" + e.error + ")" : ""), 13, false, true));
        c.addView(Ui.spacer(this, 8));
        if (e.files != null) {
            int n = 0;
            for (String line : e.files.split("\n")) {
                if (line.isEmpty()) continue;
                if (n++ >= 200) { c.addView(Ui.text(this, "…", 12, false, true)); break; }
                String[] p = line.split("\t", -1);
                final File saved = p.length > 3 && p[3].length() > 0 ? new File(p[3]) : null;
                String sub = (p.length > 1 ? Ui.size(Long.parseLong(p[1])) : "") + (p.length > 2 ? " · " + fileState(p[2]) : "");
                View trailing = null;
                if (saved != null && saved.isFile()) {
                    trailing = Ui.iconButton(this, R.drawable.ic_share, "Abrir", new View.OnClickListener() {
                        @Override public void onClick(View v) { FileShareProvider.open(TransfersActivity.this, saved); }
                    });
                }
                c.addView(Ui.row(this, 0, p[0], sub, trailing));
            }
        }
        Ui.dialog(this, e.title, c, "Cerrar", null, "Eliminar registro", new Runnable() {
            @Override public void run() { App.history().delete(e.id); refresh(); }
        });
    }

    private static String fileState(String s) {
        if ("VERIFIED".equals(s)) return "íntegro (SHA-256 verificado)";
        if ("DUPLICATE".equals(s)) return "ya existía (no duplicado)";
        if ("FAILED".equals(s)) return "falló";
        return "incompleto";
    }

    @Override public void onEvent(String type, Object payload) {
        if (Bus.HISTORY.equals(type) && tab == 1) refresh();
        if (Bus.TRANSFER.equals(type) && tab == 0) {
            Transfer t = payload instanceof Transfer ? (Transfer) payload : null;
            if (t == null || t.state != Transfer.State.RUNNING || System.currentTimeMillis() - last > 500) refresh();
        }
    }
}
