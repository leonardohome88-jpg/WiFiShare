package com.wifishare.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.wifishare.core.library.Library;

import java.io.File;

/**
 * Visor de imágenes: pantalla completa, zoom, navegación entre imágenes, descarga del original
 * (sin recomprimir) y compartir/enviar a otro dispositivo.
 */
public final class ImageViewerActivity extends Activity {
    private ZoomImageView img;
    private TextView title;
    private ProgressBar spinner;
    private LinearLayout bars;
    private int index;
    private int seq;
    private File current;   // archivo local con el original (si ya está disponible)

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        index = getIntent().getIntExtra("index", 0);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        img = new ZoomImageView(this);
        root.addView(img, new FrameLayout.LayoutParams(-1, -1));
        spinner = new ProgressBar(this);
        root.addView(spinner, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        bars = Ui.vbox(this);
        LinearLayout top = Ui.hbox(this);
        top.setPadding(Ui.dp(this, 8), Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 8));
        top.setBackgroundColor(0x66000000);
        top.addView(dark(Ui.iconButton(this, R.drawable.ic_chevron_left, "Cerrar", new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        })));
        title = Ui.text(this, "", 14, true, false);
        title.setTextColor(0xFFFFFFFF);
        title.setPadding(Ui.dp(this, 10), 0, 0, 0);
        top.addView(title, Ui.weight(1));
        top.addView(dark(Ui.iconButton(this, R.drawable.ic_download, "Guardar original", new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        })));
        top.addView(dark(Ui.iconButton(this, R.drawable.ic_share, "Compartir", new View.OnClickListener() {
            @Override public void onClick(View v) { share(); }
        })));
        top.addView(dark(Ui.iconButton(this, R.drawable.ic_send, "Enviar a un dispositivo", new View.OnClickListener() {
            @Override public void onClick(View v) { sendToDevice(); }
        })));
        bars.addView(top, Ui.matchWrap());
        root.addView(bars, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout nav = Ui.hbox(this);
        nav.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 24));
        nav.addView(dark(Ui.iconButton(this, R.drawable.ic_chevron_left, "Anterior", new View.OnClickListener() {
            @Override public void onClick(View v) { move(-1); }
        })));
        nav.addView(new View(this), Ui.weight(1));
        nav.addView(dark(Ui.iconButton(this, R.drawable.ic_chevron_right, "Siguiente", new View.OnClickListener() {
            @Override public void onClick(View v) { move(1); }
        })));
        root.addView(nav, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        final View navF = nav;
        img.setNav(new ZoomImageView.Nav() {
            @Override public void next() { move(1); }
            @Override public void prev() { move(-1); }
            @Override public void tap() {
                int v = bars.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE;
                bars.setVisibility(v);
                navF.setVisibility(v);
            }
        });
        setContentView(root);
        show();
    }

    private View dark(android.widget.ImageView v) {
        v.setColorFilter(0xFFFFFFFF);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(0x33FFFFFF);
        v.setBackground(g);
        return v;
    }

    private Library.Item item() {
        if (Media.sessionItems.isEmpty()) return null;
        index = Math.max(0, Math.min(index, Media.sessionItems.size() - 1));
        return Media.sessionItems.get(index);
    }

    private void move(int d) {
        int n = index + d;
        while (n >= 0 && n < Media.sessionItems.size() && !"image".equals(Media.sessionItems.get(n).kind)) n += d;
        if (n < 0 || n >= Media.sessionItems.size()) return;
        index = n;
        show();
    }

    private void show() {
        final Library.Item it = item();
        if (it == null) { finish(); return; }
        final int my = ++seq;
        current = null;
        title.setText(it.name + "\n" + Ui.size(it.size) + (it.width > 0 ? " · " + it.width + "×" + it.height : ""));
        spinner.setVisibility(View.VISIBLE);
        Bitmap t = Media.cachedThumb((Media.sessionPeer == null ? "local" : Media.sessionPeer) + "/" + it.id);
        img.setImageBitmap(t);
        final String peer = Media.sessionPeer;
        final int maxSide = Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels) * 2;
        Media.pool.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                File f = null;
                String err = null;
                try {
                    Uri u;
                    if (peer == null) u = new MediaLibrary(ImageViewerActivity.this).localUri(it.id);
                    else { f = Media.fetchToCache(ImageViewerActivity.this, peer, it, null); u = Uri.fromFile(f); }
                    if (u != null) b = Media.decodeSampled(ImageViewerActivity.this, u, Math.min(maxSide, 4096));
                    if (b == null) err = "No se puede mostrar esta imagen";
                } catch (Exception e) { err = "Error: " + e.getMessage(); }
                final Bitmap fb = b;
                final File ff = f;
                final String fe = err;
                Bus.ui(new Runnable() {
                    @Override public void run() {
                        if (my != seq || isFinishing()) return;
                        spinner.setVisibility(View.GONE);
                        current = ff;
                        if (fb != null) img.setImageBitmap(fb);
                        if (fe != null) Ui.dialog(ImageViewerActivity.this, "Imagen", Ui.text(ImageViewerActivity.this, fe, 14, false, true), "Cerrar", null, null, null);
                    }
                });
            }
        });
    }

    private void save() {
        final Library.Item it = item();
        if (it == null) return;
        if (Media.sessionPeer == null) { toast("Esta imagen ya está en este dispositivo."); return; }
        toast("Guardando el original…");
        final String peer = Media.sessionPeer;
        Rows.bg(new Runnable() {
            @Override public void run() {
                String msg;
                try { msg = "Guardado en " + Media.saveToReceived(ImageViewerActivity.this, peer, it, null).getAbsolutePath(); }
                catch (Exception e) { msg = "No se pudo guardar: " + e.getMessage(); }
                final String m = msg;
                Bus.ui(new Runnable() { @Override public void run() { toast(m); } });
            }
        });
    }

    private Uri shareUri() {
        Library.Item it = item();
        if (it == null) return null;
        if (Media.sessionPeer == null) return new MediaLibrary(this).localUri(it.id);
        return current == null ? null : FileShareProvider.uriFor(current);
    }

    private void share() {
        Uri u = shareUri();
        Library.Item it = item();
        if (u == null || it == null) { toast("Espera a que la imagen termine de cargarse."); return; }
        if ("file".equals(u.getScheme())) u = FileShareProvider.uriFor(new File(u.getPath()));
        Intent i = new Intent(Intent.ACTION_SEND).setType(it.mime).putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Compartir imagen"));
    }

    private void sendToDevice() {
        Uri u = shareUri();
        if (u == null) { toast("Espera a que la imagen termine de cargarse."); return; }
        startActivity(new Intent(this, SendActivity.class).setAction(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u));
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show(); }
}
