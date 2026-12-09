package com.wifishare.app;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wifishare.core.PeerStore;
import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.library.Library;

import java.util.ArrayList;
import java.util.List;

/**
 * Biblioteca multimedia: vídeos e imágenes de este dispositivo o de un dispositivo vinculado.
 * Las miniaturas se cargan bajo demanda; los vídeos remotos se reproducen por streaming (HTTP Range)
 * sin descargarlos completos.
 */
public final class LibraryActivity extends BaseActivity {
    private static final String[] KINDS = {"all", "video", "image"};
    private String peer;   // null = este dispositivo
    private int kind;
    private final List<Library.Item> items = new ArrayList<Library.Item>();
    private TextView info;
    private GridView grid;
    private Adapter adapter;
    private int loadSeq;

    @Override protected String screenTitle() { return "Biblioteca"; }

    @Override protected boolean scrollable() { return false; }

    @Override protected void onCreate(android.os.Bundle b) {
        peer = getIntent().getStringExtra("peer");
        super.onCreate(b);
    }

    @Override protected void build(LinearLayout body) {
        WiFiShareNode n = App.node();
        final List<PeerStore.Peer> peers = n == null ? new ArrayList<PeerStore.Peer>() : n.peers.all();
        String[] src = new String[peers.size() + 1];
        src[0] = "Este dispositivo";
        int sel = 0;
        for (int i = 0; i < peers.size(); i++) {
            src[i + 1] = peers.get(i).name;
            if (peers.get(i).deviceId.equals(peer)) sel = i + 1;
        }
        if (sel == 0) peer = null;
        body.addView(Rows.chips(this, src, sel, new Rows.OnPick() {
            @Override public void pick(int i) { peer = i == 0 ? null : peers.get(i - 1).deviceId; rebuild(); }
        }));
        body.addView(Rows.chips(this, new String[]{"Todo", "Vídeos", "Imágenes"}, kind, new Rows.OnPick() {
            @Override public void pick(int i) { kind = i; rebuild(); }
        }));
        info = Ui.text(this, "Cargando…", 12, false, true);
        info.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), 0, Ui.dp(this, 6));
        body.addView(info);
        grid = new GridView(this);
        int cols = Math.max(3, Ui.screenWidthDp(this) / 120);
        grid.setNumColumns(cols);
        grid.setHorizontalSpacing(Ui.dp(this, 6));
        grid.setVerticalSpacing(Ui.dp(this, 6));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setClipToPadding(false);
        grid.setPadding(0, 0, 0, Ui.dp(this, 24));
        adapter = new Adapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> p, View v, int pos, long id) { openItem(pos); }
        });
        body.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));
        load();
    }

    private void load() {
        final int seq = ++loadSeq;
        final String p = peer;
        final String k = KINDS[kind];
        if (p == null) {
            String[] perms = Build.VERSION.SDK_INT >= 33
                    ? new String[]{"android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO"}
                    : new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE};
            withPermissions(perms, new Runnable() { @Override public void run() { fetch(seq, null, k); } });
        } else fetch(seq, p, k);
    }

    private void fetch(final int seq, final String p, final String k) {
        info.setText(p == null ? "Leyendo la galería…" : "Pidiendo la biblioteca al otro dispositivo…");
        Media.pool.execute(new Runnable() {
            @Override public void run() {
                List<Library.Item> l = new ArrayList<Library.Item>();
                String err = null;
                try {
                    if (p == null) {
                        MediaLibrary ml = new MediaLibrary(LibraryActivity.this);
                        int[] tot = new int[1];
                        l = ml.list(k, 0, 20000, tot);
                        if (!ml.hasGalleryPermission()) err = "Sin permiso de galería: solo se muestran los archivos recibidos.";
                    } else {
                        WiFiShareNode n = App.node();
                        if (n == null) throw new Exception("servicio no iniciado");
                        l = n.remoteLibrary(p, k);
                    }
                } catch (Exception e) {
                    String m = e.getMessage() == null ? e.toString() : e.getMessage();
                    err = m.contains("library_disabled") || m.contains("403") ? "Ese dispositivo no comparte su biblioteca (puede activarse en sus ajustes)."
                            : "No se pudo obtener la biblioteca: " + m + ". ¿Está encendido y en la misma red?";
                }
                final List<Library.Item> fl = l;
                final String fe = err;
                Bus.ui(new Runnable() {
                    @Override public void run() {
                        if (seq != loadSeq) return;
                        items.clear();
                        items.addAll(fl);
                        adapter.notifyDataSetChanged();
                        long total = 0;
                        int v = 0;
                        for (Library.Item i : fl) { total += i.size; if ("video".equals(i.kind)) v++; }
                        String s = fl.size() + " elemento(s) · " + v + " vídeo(s) · " + (fl.size() - v) + " imagen(es) · " + Ui.size(total);
                        info.setText(fe != null ? fe + (fl.isEmpty() ? "" : "\n" + s) : s);
                    }
                });
            }
        });
    }

    private void openItem(int pos) {
        if (pos < 0 || pos >= items.size()) return;
        Library.Item it = items.get(pos);
        Media.sessionPeer = peer;
        Media.sessionItems = new ArrayList<Library.Item>(items);
        if ("video".equals(it.kind)) startActivity(new Intent(this, VideoPlayerActivity.class).putExtra("index", pos));
        else startActivity(new Intent(this, ImageViewerActivity.class).putExtra("index", pos));
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int pos, View cv, ViewGroup parent) {
            Holder h;
            if (cv == null) {
                h = new Holder();
                FrameLayout f = new FrameLayout(LibraryActivity.this);
                GradientDrawable bg = ThemeEngine.glass(LibraryActivity.this, 14);
                f.setBackground(bg);
                f.setClipToOutline(true);
                h.img = new ImageView(LibraryActivity.this);
                h.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                f.addView(h.img, new FrameLayout.LayoutParams(-1, -1));
                h.badge = Ui.text(LibraryActivity.this, "", 11, true, false);
                h.badge.setTextColor(0xFFFFFFFF);
                h.badge.setBackground(ThemeEngine.pill(LibraryActivity.this, 0x99000000));
                h.badge.setPadding(Ui.dp(LibraryActivity.this, 6), Ui.dp(LibraryActivity.this, 2), Ui.dp(LibraryActivity.this, 6), Ui.dp(LibraryActivity.this, 2));
                FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
                bl.setMargins(0, 0, Ui.dp(LibraryActivity.this, 6), Ui.dp(LibraryActivity.this, 6));
                f.addView(h.badge, bl);
                h.name = Ui.text(LibraryActivity.this, "", 10, false, false);
                h.name.setTextColor(0xFFFFFFFF);
                h.name.setShadowLayer(4, 0, 1, 0xCC000000);
                h.name.setSingleLine(true);
                FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
                h.name.setPadding(Ui.dp(LibraryActivity.this, 6), Ui.dp(LibraryActivity.this, 4), Ui.dp(LibraryActivity.this, 6), 0);
                f.addView(h.name, nl);
                int w = (getResources().getDisplayMetrics().widthPixels - Ui.dp(LibraryActivity.this, 40)) / grid.getNumColumns();
                f.setLayoutParams(new AbsListView.LayoutParams(-1, Math.min(w, Ui.dp(LibraryActivity.this, 200))));
                f.setTag(h);
                cv = f;
            } else h = (Holder) cv.getTag();
            final Library.Item it = items.get(pos);
            h.name.setText(it.name);
            boolean video = "video".equals(it.kind);
            h.badge.setVisibility(video ? View.VISIBLE : View.GONE);
            h.badge.setText("▶ " + Media.durationLabel(it.duration));
            final String key = (peer == null ? "local" : peer) + "/" + it.id;
            h.key = key;
            Bitmap b = Media.cachedThumb(key);
            h.img.setImageBitmap(b);
            if (b == null) {
                h.img.setImageResource(video ? R.drawable.ic_play : R.drawable.ic_image);
                h.img.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                h.img.setColorFilter(ThemeEngine.textSecondary(LibraryActivity.this));
                final Holder fh = h;
                final String p = peer;
                Media.pool.execute(new Runnable() {
                    @Override public void run() {
                        if (!key.equals(fh.key)) return;
                        final Bitmap tb = Media.thumb(LibraryActivity.this, p, it);
                        if (tb != null) Bus.ui(new Runnable() {
                            @Override public void run() {
                                if (!key.equals(fh.key)) return;
                                fh.img.clearColorFilter();
                                fh.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                fh.img.setImageBitmap(tb);
                            }
                        });
                    }
                });
            } else {
                h.img.clearColorFilter();
                h.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            }
            return cv;
        }
    }

    private static final class Holder {
        ImageView img;
        TextView badge, name;
        volatile String key;
    }
}
