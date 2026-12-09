package com.wifishare.app;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Pantalla base: fondo desenfocado, barra superior y contenido desplazable adaptable. */
public abstract class BaseActivity extends Activity implements Bus.Listener {
    protected LinearLayout body;
    protected LinearLayout topBar;
    protected ScrollView scroll;
    private FrameLayout root;
    private String themeKey;

    protected abstract String screenTitle();

    protected abstract void build(LinearLayout body);

    protected boolean showBack() { return true; }

    /** Pantallas con contenido propio a pantalla completa (listas largas) pueden desactivar el ScrollView. */
    protected boolean scrollable() { return true; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        App.get().ensureService();
        rebuild();
    }

    private String currentThemeKey() {
        Prefs p = App.prefs();
        return p.themeMode() + p.preset() + p.customBackground() + p.blur() + p.transparency() + p.accent() + p.cardColor()
                + p.autoPalette() + ThemeEngine.isDark(this) + ThemeEngine.backgroundFile(this).lastModified();
    }

    /** Reconstruye la interfaz (al cambiar tema, tamaño de ventana o datos). */
    protected void rebuild() {
        themeKey = currentThemeKey();
        int scrollY = scroll != null ? scroll.getScrollY() : 0;
        root = new FrameLayout(this);
        root.addView(new Backdrop(this), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout column = Ui.vbox(this);
        column.setFitsSystemWindows(true);
        topBar = Ui.hbox(this);
        int pad = Ui.dp(this, 12);
        topBar.setPadding(pad, Ui.dp(this, 8), pad, Ui.dp(this, 4));
        if (showBack()) {
            topBar.addView(Ui.iconButton(this, R.drawable.ic_chevron_left, "Atrás", new View.OnClickListener() {
                @Override public void onClick(View v) { finish(); }
            }));
        }
        TextView t = Ui.text(this, screenTitle(), 22, true, false);
        t.setPadding(Ui.dp(this, showBack() ? 8 : 4), 0, 0, 0);
        topBar.addView(t, Ui.weight(1));
        addTopActions(topBar);
        column.addView(topBar, Ui.matchWrap());

        body = Ui.vbox(this);
        body.setPadding(pad, 0, pad, Ui.dp(this, 24));
        body.setLayoutTransition(new android.animation.LayoutTransition());
        build(body);
        FrameLayout center = new FrameLayout(this);
        int maxW = Ui.dp(this, 900);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(Math.min(maxW, getResources().getDisplayMetrics().widthPixels), -2, Gravity.CENTER_HORIZONTAL);
        if (scrollable()) {
            scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            center.addView(body, blp);
            scroll.addView(center);
            column.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
            final int y = scrollY;
            scroll.post(new Runnable() { @Override public void run() { scroll.scrollTo(0, y); } });
        } else {
            scroll = null;
            blp.height = -1;
            center.addView(body, blp);
            column.addView(center, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        applySystemBars();
    }

    protected void addTopActions(LinearLayout bar) {}

    private void applySystemBars() {
        View d = getWindow().getDecorView();
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (Build.VERSION.SDK_INT >= 23 && !ThemeEngine.isDark(this)) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26 && !ThemeEngine.isDark(this)) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        d.setSystemUiVisibility(flags);
    }

    @Override protected void onResume() {
        super.onResume();
        Bus.register(this);
        if (!currentThemeKey().equals(themeKey)) rebuild();
    }

    @Override protected void onPause() {
        super.onPause();
        Bus.unregister(this);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        rebuild();
    }

    @Override public void onEvent(String type, Object payload) {}

    @Override public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    // ------------------------------------------------------------------ permisos

    private Runnable afterPermission;

    /** Pide los permisos que falten y ejecuta {@code then} al terminar (concedidos o no). */
    protected void withPermissions(String[] perms, Runnable then) {
        if (Build.VERSION.SDK_INT < 23) { then.run(); return; }
        List<String> missing = new ArrayList<String>();
        for (String p : perms) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        if (missing.isEmpty()) { then.run(); return; }
        afterPermission = then;
        requestPermissions(missing.toArray(new String[0]), 77);
    }

    protected boolean has(String perm) {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 77 && afterPermission != null) {
            Runnable r = afterPermission;
            afterPermission = null;
            r.run();
        }
    }

    protected void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show(); }

    /** Vista de fondo: imagen o degradado desenfocado, escalado con recorte central. */
    static final class Backdrop extends View {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final RectF dst = new RectF();

        Backdrop(Context c) { super(c); }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            Bitmap b = ThemeEngine.background(getContext(), w, h);
            float s = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
            float dw = b.getWidth() * s, dh = b.getHeight() * s;
            dst.set((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2);
            cv.drawBitmap(b, null, dst, paint);
        }
    }
}
