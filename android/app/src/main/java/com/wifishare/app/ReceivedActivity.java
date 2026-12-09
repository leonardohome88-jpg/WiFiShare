package com.wifishare.app;

import android.content.Intent;
import android.net.Uri;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.wifishare.core.FileUtil;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;

/** Archivos recibidos: navegar por carpetas, abrir, compartir, reenviar, renombrar y eliminar. */
public final class ReceivedActivity extends BaseActivity {
    private File dir;
    private int sort; // 0 fecha, 1 nombre, 2 tamaño

    @Override protected String screenTitle() { return dir == null || dir.equals(AndroidStorage.root(this)) ? "Recibidos" : dir.getName(); }

    @Override protected void build(LinearLayout body) {
        final File root = AndroidStorage.root(this);
        if (dir == null || !dir.getAbsolutePath().startsWith(root.getAbsolutePath())) dir = root;
        LinearLayout info = Ui.card(this);
        info.addView(Ui.text(this, dir.getAbsolutePath(), 12, false, true));
        long[] used = new long[2];
        measure(root, used);
        info.addView(Ui.text(this, "Espacio usado por recibidos: " + Ui.size(used[0]) + " en " + used[1] + " archivo(s) · libre: " + Ui.size(root.getUsableSpace()), 13, true, false));
        body.addView(info);
        body.addView(Rows.chips(this, new String[]{"Más recientes", "Nombre", "Tamaño"}, sort, new Rows.OnPick() {
            @Override public void pick(int i) { sort = i; rebuild(); }
        }));

        LinearLayout list = Ui.card(this);
        if (!dir.equals(root)) {
            LinearLayout up = Ui.row(this, R.drawable.ic_chevron_left, "Carpeta superior", null, null);
            Ui.pressable(up);
            up.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dir = dir.getParentFile(); rebuild(); } });
            list.addView(up);
            list.addView(Ui.divider(this));
        }
        File[] fs = dir.listFiles();
        if (fs == null) fs = new File[0];
        Arrays.sort(fs, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                if (sort == 1) return a.getName().compareToIgnoreCase(b.getName());
                if (sort == 2) return Long.valueOf(b.length()).compareTo(a.length());
                return Long.valueOf(b.lastModified()).compareTo(a.lastModified());
            }
        });
        int n = 0;
        for (final File f : fs) {
            if (f.getName().startsWith(".") || f.getName().endsWith(".part")) continue;
            if (n++ > 0) list.addView(Ui.divider(this));
            String when = DateFormat.getDateFormat(this).format(new Date(f.lastModified()));
            LinearLayout row;
            if (f.isDirectory()) {
                String[] k = f.list();
                row = Ui.row(this, R.drawable.ic_folder, f.getName(), (k == null ? 0 : k.length) + " elemento(s) · " + when, null);
                row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dir = f; rebuild(); } });
            } else {
                row = Ui.row(this, iconFor(f.getName()), f.getName(), Ui.size(f.length()) + " · " + when,
                        Ui.iconButton(this, R.drawable.ic_share, "Opciones", new View.OnClickListener() {
                            @Override public void onClick(View v) { options(f); }
                        }));
                row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { FileShareProvider.open(ReceivedActivity.this, f); } });
            }
            Ui.pressable(row);
            list.addView(row);
        }
        if (n == 0) list.addView(Ui.text(this, "Aquí aparecerán los archivos que recibas.", 13, false, true));
        body.addView(list);
    }

    static int iconFor(String name) {
        String m = FileUtil.guessMime(name);
        if (m.startsWith("image/")) return R.drawable.ic_image;
        if (m.startsWith("video/")) return R.drawable.ic_play;
        return R.drawable.ic_folder;
    }

    private static void measure(File f, long[] acc) {
        File[] k = f.listFiles();
        if (k == null) return;
        for (File c : k) {
            if (c.isDirectory()) measure(c, acc);
            else { acc[0] += c.length(); acc[1]++; }
        }
    }

    private void options(final File f) {
        LinearLayout c = Ui.vbox(this);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        c.addView(Ui.button(this, "Abrir", R.drawable.ic_play, true, new View.OnClickListener() {
            @Override public void onClick(View v) { d[0].dismiss(); FileShareProvider.open(ReceivedActivity.this, f); }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Enviar a otro dispositivo", R.drawable.ic_send, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                d[0].dismiss();
                startActivity(new Intent(ReceivedActivity.this, SendActivity.class).setAction(Intent.ACTION_SEND)
                        .putExtra(Intent.EXTRA_STREAM, FileShareProvider.uriFor(f)));
            }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Compartir con otra app", R.drawable.ic_share, false, new View.OnClickListener() {
            @Override public void onClick(View v) { d[0].dismiss(); FileShareProvider.share(ReceivedActivity.this, f); }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Cambiar nombre", R.drawable.ic_edit, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                d[0].dismiss();
                final EditText e = Ui.input(ReceivedActivity.this, "Nombre", f.getName(), false);
                Ui.dialog(ReceivedActivity.this, "Cambiar nombre", e, "Guardar", new Runnable() {
                    @Override public void run() {
                        String nn = FileUtil.sanitizeName(e.getText().toString().trim());
                        File to = new File(f.getParentFile(), nn);
                        if (nn.length() == 0 || to.exists() || !f.renameTo(to)) toast("No se pudo cambiar el nombre.");
                        rebuild();
                    }
                }, "Cancelar", null);
            }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Eliminar", R.drawable.ic_trash, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                d[0].dismiss();
                Ui.dialog(ReceivedActivity.this, "¿Eliminar " + f.getName() + "?", null, "Eliminar", new Runnable() {
                    @Override public void run() {
                        if (!f.delete()) toast("No se pudo eliminar.");
                        else android.media.MediaScannerConnection.scanFile(ReceivedActivity.this, new String[]{f.getAbsolutePath()}, null, null);
                        rebuild();
                    }
                }, "Cancelar", null);
            }
        }));
        d[0] = Ui.dialog(this, f.getName(), c, null, null, "Cerrar", null);
    }

    @Override public void onBackPressed() {
        File root = AndroidStorage.root(this);
        if (dir != null && !dir.equals(root)) { dir = dir.getParentFile(); rebuild(); }
        else super.onBackPressed();
    }

    @Override public void onEvent(String type, Object payload) {
        if (Bus.HISTORY.equals(type)) rebuild();
    }
}
