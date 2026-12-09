package com.wifishare.app;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.transfer.Transfer;

import java.util.ArrayList;
import java.util.List;

/**
 * Enviar: elegir archivos, fotos/vídeos o carpetas completas (o recibirlos desde "Compartir"
 * de otra app), elegir el dispositivo de destino y enviar. Los archivos se leen por bloques
 * directamente del almacenamiento: nunca se cargan completos en memoria ni se recomprimen.
 */
public final class SendActivity extends BaseActivity {
    private static final int REQ_FILES = 11, REQ_MEDIA = 12, REQ_TREE = 13;
    private final List<Transfer.Source> selected = new ArrayList<Transfer.Source>();
    private final List<String> labels = new ArrayList<String>();
    private String peerId;
    private LinearLayout selBox, devBox;
    private boolean loading;

    @Override protected String screenTitle() { return "Enviar archivos"; }

    @Override protected void onCreate(Bundle b) {
        peerId = getIntent().getStringExtra("peer");
        handleShareIntent(getIntent());
        super.onCreate(b);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleShareIntent(i);
        rebuild();
    }

    private void handleShareIntent(Intent i) {
        if (i == null) return;
        List<Uri> uris = new ArrayList<Uri>();
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
            else if (i.getStringExtra(Intent.EXTRA_TEXT) != null) {
                // Texto compartido: se envía como archivo .txt sin alterar su contenido.
                try {
                    java.io.File f = new java.io.File(getCacheDir(), "Texto compartido " + System.currentTimeMillis() / 1000 + ".txt");
                    java.io.FileOutputStream o = new java.io.FileOutputStream(f);
                    o.write(i.getStringExtra(Intent.EXTRA_TEXT).getBytes("UTF-8"));
                    o.close();
                    uris.add(Uri.fromFile(f));
                } catch (Exception ignored) {}
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        }
        if (!uris.isEmpty()) addUris(uris);
    }

    @Override protected void build(LinearLayout body) {
        body.addView(Ui.section(this, "1 · Qué quieres enviar"));
        LinearLayout pick = Ui.card(this);
        List<View> btns = new ArrayList<View>();
        btns.add(Ui.button(this, "Archivos", R.drawable.ic_folder, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                start(i, REQ_FILES);
            }
        }));
        btns.add(Ui.button(this, "Fotos y vídeos", R.drawable.ic_image, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"}).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                start(i, REQ_MEDIA);
            }
        }));
        btns.add(Ui.button(this, "Carpeta completa", R.drawable.ic_folder, false, new View.OnClickListener() {
            @Override public void onClick(View v) { start(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE); }
        }));
        pick.addView(Rows.grid(this, btns, Ui.screenWidthDp(this) >= 480 ? 3 : 1));
        body.addView(pick);
        selBox = Ui.card(this);
        body.addView(selBox);
        refreshSelection();

        LinearLayout dh = Ui.hbox(this);
        dh.addView(Ui.section(this, "2 · A qué dispositivo"), Ui.weight(1));
        dh.addView(Ui.iconButton(this, R.drawable.ic_refresh, "Buscar", new View.OnClickListener() {
            @Override public void onClick(View v) { WiFiShareNode n = App.node(); if (n != null) n.scan(); }
        }));
        body.addView(dh);
        devBox = Ui.card(this);
        body.addView(devBox);
        refreshDevices();

        body.addView(Ui.spacer(this, 8));
        body.addView(Ui.button(this, "Enviar", R.drawable.ic_send, true, new View.OnClickListener() {
            @Override public void onClick(View v) { send(); }
        }));
    }

    private void start(Intent i, int code) {
        try { startActivityForResult(i, code); }
        catch (Exception e) { toast("Este dispositivo no tiene un selector de archivos compatible."); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_TREE) {
            final Uri tree = data.getData();
            if (tree == null) return;
            try { getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
            loading = true;
            refreshSelection();
            new Thread(new Runnable() {
                @Override public void run() {
                    final List<Transfer.Source> l = new ArrayList<Transfer.Source>();
                    UriSource.addTree(SendActivity.this, tree, l);
                    Bus.ui(new Runnable() {
                        @Override public void run() {
                            loading = false;
                            if (l.isEmpty()) toast("La carpeta está vacía o no se puede leer.");
                            else {
                                long total = 0;
                                for (Transfer.Source s : l) total += s.size();
                                String root = l.get(0).relPath();
                                root = root.indexOf('/') > 0 ? root.substring(0, root.indexOf('/')) : root;
                                selected.addAll(l);
                                labels.add("Carpeta «" + root + "» · " + l.size() + " archivo(s) · " + Ui.size(total));
                            }
                            refreshSelection();
                        }
                    });
                }
            }).start();
            return;
        }
        List<Uri> uris = new ArrayList<Uri>();
        ClipData cd = data.getClipData();
        if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        for (Uri u : uris) {
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        }
        addUris(uris);
        refreshSelection();
    }

    private void addUris(List<Uri> uris) {
        int bad = 0;
        for (Uri u : uris) {
            UriSource s = UriSource.of(this, u);
            if (s == null) { bad++; continue; }
            selected.add(s);
            labels.add(s.name() + " · " + Ui.size(s.size()));
        }
        if (bad > 0) toast(bad + " elemento(s) no se pudieron leer y se omitieron.");
    }

    private void refreshSelection() {
        if (selBox == null) return;
        selBox.removeAllViews();
        if (loading) { selBox.addView(Ui.text(this, "Leyendo la carpeta…", 14, false, true)); return; }
        if (selected.isEmpty()) {
            selBox.addView(Ui.text(this, "Nada seleccionado todavía. También puedes usar «Compartir → WiFi Share» desde la galería o cualquier app.", 13, false, true));
            return;
        }
        long total = 0;
        for (Transfer.Source s : selected) total += s.size();
        LinearLayout h = Ui.hbox(this);
        h.addView(Ui.text(this, selected.size() + " archivo(s) · " + Ui.size(total), 15, true, false), Ui.weight(1));
        h.addView(Ui.iconButton(this, R.drawable.ic_trash, "Vaciar selección", new View.OnClickListener() {
            @Override public void onClick(View v) { selected.clear(); labels.clear(); refreshSelection(); }
        }));
        selBox.addView(h);
        int max = Math.min(labels.size(), 30);
        for (int i = 0; i < max; i++) selBox.addView(Ui.text(this, "• " + labels.get(i), 13, false, true));
        if (labels.size() > max) selBox.addView(Ui.text(this, "… y " + (labels.size() - max) + " más", 13, false, true));
    }

    private void refreshDevices() {
        if (devBox == null) return;
        devBox.removeAllViews();
        List<Rows.Dev> devs = Rows.devices(App.node());
        int paired = 0;
        for (final Rows.Dev d : devs) {
            if (!d.paired) continue;
            if (peerId == null && d.online) peerId = d.id;
            if (paired++ > 0) devBox.addView(Ui.divider(this));
            boolean sel = d.id.equals(peerId);
            View trailing = sel ? Ui.icon(this, R.drawable.ic_check, ThemeEngine.accent(this), 24) : Rows.dot(this, d.online);
            LinearLayout row = Ui.row(this, Rows.platformIcon(d.platform), d.name, Rows.devSubtitle(d), trailing);
            if (sel) row.setBackground(ThemeEngine.pill(this, ThemeEngine.withAlpha(ThemeEngine.accent(this), 40)));
            Ui.pressable(row);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { peerId = d.id; refreshDevices(); }
            });
            devBox.addView(row);
        }
        if (paired == 0) {
            devBox.addView(Ui.text(this, "Todavía no hay dispositivos vinculados. Vincula tu PC, teléfono o tableta una sola vez (QR, código o IP) y quedará recordado.", 13, false, true));
            devBox.addView(Ui.spacer(this, 8));
            devBox.addView(Ui.button(this, "Vincular dispositivo", R.drawable.ic_link, false, new View.OnClickListener() {
                @Override public void onClick(View v) { startActivity(new Intent(SendActivity.this, ConnectActivity.class)); }
            }), Ui.lp(-2, -2));
        }
    }

    private void send() {
        final WiFiShareNode n = App.node();
        if (n == null) { toast("El servicio aún no está listo."); return; }
        if (loading) { toast("Espera a que termine de leerse la carpeta."); return; }
        if (selected.isEmpty()) { toast("Elige primero los archivos que quieres enviar."); return; }
        if (peerId == null || n.peers.get(peerId) == null) { toast("Elige el dispositivo de destino."); return; }
        final List<Transfer.Source> l = new ArrayList<Transfer.Source>(selected);
        final String pid = peerId;
        Rows.bg(new Runnable() {
            @Override public void run() {
                try { n.sendFiles(pid, l); }
                catch (final Exception e) { Bus.ui(new Runnable() { @Override public void run() { toast("No se pudo iniciar: " + e.getMessage()); } }); }
            }
        });
        selected.clear();
        labels.clear();
        startActivity(new Intent(this, TransfersActivity.class));
        finish();
    }

    @Override public void onEvent(String type, Object payload) {
        if (Bus.DEVICES.equals(type) || Bus.NODE.equals(type)) refreshDevices();
    }
}
