package com.wifishare.app;

import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;

/** Componentes de interfaz Glassmorphism construidos en código (temas dinámicos sin AndroidX). */
public final class Ui {
    private Ui() {}

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static int screenWidthDp(Context c) { return c.getResources().getConfiguration().screenWidthDp; }

    /** Columnas de la cuadrícula según el ancho (teléfono, teléfono horizontal, tableta). */
    public static int columns(Context c, int minDp) { return Math.max(2, Math.min(6, screenWidthDp(c) / minDp)); }

    public static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    public static LinearLayout.LayoutParams matchWrap() { return lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    public static LinearLayout.LayoutParams weight(float w) {
        LinearLayout.LayoutParams p = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = w;
        return p;
    }

    public static LinearLayout vbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static TextView text(Context c, CharSequence s, float sp, boolean bold, boolean secondary) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(secondary ? ThemeEngine.textSecondary(c) : ThemeEngine.text(c));
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    public static TextView title(Context c, CharSequence s) { return text(c, s, 20, true, false); }

    public static TextView section(Context c, CharSequence s) {
        TextView t = text(c, s, 14, true, true);
        t.setAllCaps(false);
        t.setPadding(dp(c, 6), dp(c, 16), dp(c, 6), dp(c, 6));
        return t;
    }

    public static ImageView icon(Context c, int res, int color, int sizeDp) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setColorFilter(color);
        iv.setLayoutParams(lp(dp(c, sizeDp), dp(c, sizeDp)));
        return iv;
    }

    /** Icono dentro de un círculo translúcido del color de acento. */
    public static View iconBadge(Context c, int res, int sizeDp) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        int acc = ThemeEngine.accent(c);
        bg.setColor(ThemeEngine.withAlpha(acc, 48));
        f.setBackground(bg);
        ImageView iv = icon(c, res, acc, sizeDp / 2 + 2);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(c, sizeDp / 2f + 2), dp(c, sizeDp / 2f + 2), Gravity.CENTER);
        f.addView(iv, p);
        f.setLayoutParams(lp(dp(c, sizeDp), dp(c, sizeDp)));
        return f;
    }

    /** Tarjeta translúcida (vidrio) con bordes redondeados. */
    public static LinearLayout card(Context c) {
        LinearLayout l = vbox(c);
        l.setBackground(ThemeEngine.glass(c, 20));
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 6));
        l.setLayoutParams(lp);
        l.setElevation(dp(c, 1));
        return l;
    }

    /** Respuesta táctil sutil: la vista se encoge un 3 % al pulsarla (animación de hardware). */
    public static void pressable(View v) {
        v.setClickable(true);
        v.setFocusable(true);
        StateListAnimator sla = new StateListAnimator();
        sla.addState(new int[]{android.R.attr.state_pressed}, ObjectAnimator.ofPropertyValuesHolder(v,
                android.animation.PropertyValuesHolder.ofFloat("scaleX", 0.97f),
                android.animation.PropertyValuesHolder.ofFloat("scaleY", 0.97f)).setDuration(90));
        sla.addState(new int[]{}, ObjectAnimator.ofPropertyValuesHolder(v,
                android.animation.PropertyValuesHolder.ofFloat("scaleX", 1f),
                android.animation.PropertyValuesHolder.ofFloat("scaleY", 1f)).setDuration(140));
        v.setStateListAnimator(sla);
    }

    /** Botón tipo píldora. primary = relleno con el color de acento. */
    public static LinearLayout button(Context c, String label, int iconRes, boolean primary, View.OnClickListener click) {
        LinearLayout b = hbox(c);
        b.setGravity(Gravity.CENTER);
        int acc = ThemeEngine.accent(c);
        if (primary) b.setBackground(ThemeEngine.pill(c, acc));
        else {
            GradientDrawable g = ThemeEngine.glass(c, 24);
            b.setBackground(g);
        }
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        b.setMinimumHeight(dp(c, 44));
        int fg = primary ? 0xFFFFFFFF : ThemeEngine.text(c);
        if (iconRes != 0) {
            ImageView iv = icon(c, iconRes, primary ? 0xFFFFFFFF : acc, 20);
            LinearLayout.LayoutParams p = lp(dp(c, 20), dp(c, 20));
            p.rightMargin = dp(c, 8);
            b.addView(iv, p);
        }
        TextView t = text(c, label, 15, true, false);
        t.setTextColor(fg);
        b.addView(t);
        pressable(b);
        b.setOnClickListener(click);
        b.setContentDescription(label);
        return b;
    }

    /** Mosaico del panel principal. */
    public static LinearLayout tile(Context c, int iconRes, String title, String sub, View.OnClickListener click) {
        LinearLayout t = card(c);
        t.setGravity(Gravity.START);
        t.addView(iconBadge(c, iconRes, 44));
        TextView h = text(c, title, 15, true, false);
        h.setPadding(0, dp(c, 10), 0, 0);
        t.addView(h);
        if (sub != null) {
            TextView s = text(c, sub, 12, false, true);
            s.setMaxLines(2);
            t.addView(s);
        }
        pressable(t);
        t.setOnClickListener(click);
        t.setContentDescription(title);
        return t;
    }

    /** Fila de lista con icono, título, subtítulo y vista opcional a la derecha. */
    public static LinearLayout row(Context c, int iconRes, String title, String sub, View trailing) {
        LinearLayout r = hbox(c);
        r.setPadding(dp(c, 4), dp(c, 8), dp(c, 4), dp(c, 8));
        if (iconRes != 0) {
            View b = iconBadge(c, iconRes, 40);
            LinearLayout.LayoutParams p = lp(dp(c, 40), dp(c, 40));
            p.rightMargin = dp(c, 12);
            r.addView(b, p);
        }
        LinearLayout col = vbox(c);
        TextView t = text(c, title, 15, true, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        col.addView(t);
        if (sub != null) {
            TextView s = text(c, sub, 12, false, true);
            s.setMaxLines(2);
            col.addView(s);
        }
        r.addView(col, weight(1));
        if (trailing != null) r.addView(trailing);
        return r;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(ThemeEngine.isDark(c) ? 0x1FFFFFFF : 0x1F000000);
        LinearLayout.LayoutParams p = lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        p.setMargins(0, dp(c, 4), 0, dp(c, 4));
        v.setLayoutParams(p);
        return v;
    }

    public static View spacer(Context c, int dpH) {
        View v = new View(c);
        v.setLayoutParams(lp(1, dp(c, dpH)));
        return v;
    }

    public static ImageView iconButton(Context c, int res, String desc, View.OnClickListener click) {
        ImageView iv = icon(c, res, ThemeEngine.text(c), 24);
        iv.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
        iv.setLayoutParams(lp(dp(c, 42), dp(c, 42)));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(ThemeEngine.isDark(c) ? 0x1AFFFFFF : 0x33FFFFFF);
        iv.setBackground(g);
        iv.setContentDescription(desc);
        iv.setOnClickListener(click);
        pressable(iv);
        return iv;
    }

    public static EditText input(Context c, String hint, String value, boolean password) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setTextColor(ThemeEngine.text(c));
        e.setHintTextColor(ThemeEngine.textSecondary(c));
        e.setSingleLine(true);
        e.setBackground(ThemeEngine.glass(c, 12));
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setLayoutParams(matchWrap());
        return e;
    }

    public static Switch toggle(Context c, String label, boolean checked) {
        Switch s = new Switch(c);
        s.setText(label);
        s.setTextColor(ThemeEngine.text(c));
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        s.setChecked(checked);
        s.setPadding(dp(c, 4), dp(c, 10), dp(c, 4), dp(c, 10));
        int acc = ThemeEngine.accent(c);
        if (Build.VERSION.SDK_INT >= 23) {
            int[][] st = {{android.R.attr.state_checked}, {}};
            s.setThumbTintList(new ColorStateList(st, new int[]{acc, 0xFFE0E0E0}));
            s.setTrackTintList(new ColorStateList(st, new int[]{ThemeEngine.withAlpha(acc, 120), 0x55888888}));
        }
        return s;
    }

    public static SeekBar slider(Context c, int max, int value) {
        SeekBar s = new SeekBar(c);
        s.setMax(max);
        s.setProgress(value);
        int acc = ThemeEngine.accent(c);
        s.setProgressTintList(ColorStateList.valueOf(acc));
        s.setThumbTintList(ColorStateList.valueOf(acc));
        s.setLayoutParams(matchWrap());
        return s;
    }

    /** Barra de progreso redondeada con el color de acento. */
    public static final class Progress extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float value;
        private final RectF r = new RectF();

        public Progress(Context c) {
            super(c);
            track.setColor(ThemeEngine.isDark(c) ? 0x26FFFFFF : 0x1F000000);
            fill.setColor(ThemeEngine.accent(c));
            setLayoutParams(lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 6)));
        }

        public void set(float v, int color) {
            value = Math.max(0, Math.min(1, v));
            fill.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            float h = getHeight(), rad = h / 2;
            r.set(0, 0, getWidth(), h);
            cv.drawRoundRect(r, rad, rad, track);
            if (value > 0) {
                r.set(0, 0, Math.max(h, getWidth() * value), h);
                cv.drawRoundRect(r, rad, rad, fill);
            }
        }
    }

    /** Diálogo con tarjeta de vidrio. Devuelve el diálogo ya mostrado. */
    public static Dialog dialog(Activity a, String title, View content, String okLabel, final Runnable onOk, String cancelLabel, final Runnable onCancel) {
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = card(a);
        card.setBackground(dialogBg(a));
        if (title != null) {
            TextView t = title(a, title);
            t.setPadding(0, 0, 0, dp(a, 12));
            card.addView(t);
        }
        if (content != null) {
            ScrollView sv = new ScrollView(a);
            sv.addView(content);
            card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            ((LinearLayout.LayoutParams) sv.getLayoutParams()).height = ViewGroup.LayoutParams.WRAP_CONTENT;
            ((LinearLayout.LayoutParams) sv.getLayoutParams()).weight = 0;
        }
        LinearLayout btns = hbox(a);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, dp(a, 16), 0, 0);
        if (cancelLabel != null) {
            LinearLayout cb = button(a, cancelLabel, 0, false, new View.OnClickListener() {
                @Override public void onClick(View v) { d.dismiss(); if (onCancel != null) onCancel.run(); }
            });
            btns.addView(cb);
        }
        if (okLabel != null) {
            LinearLayout ob = button(a, okLabel, 0, true, new View.OnClickListener() {
                @Override public void onClick(View v) { d.dismiss(); if (onOk != null) onOk.run(); }
            });
            LinearLayout.LayoutParams p = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.leftMargin = dp(a, 8);
            btns.addView(ob, p);
        }
        card.addView(btns);
        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(dp(a, 460), a.getResources().getDisplayMetrics().widthPixels - dp(a, 32)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        if (!a.isFinishing()) d.show();
        return d;
    }

    /** Fondo de diálogo: más opaco que las tarjetas para garantizar legibilidad. */
    public static GradientDrawable dialogBg(Context c) {
        GradientDrawable g = new GradientDrawable();
        int base = ThemeEngine.cardBase(c);
        g.setColor(ThemeEngine.withAlpha(base, 245));
        g.setCornerRadius(dp(c, 24));
        g.setStroke(dp(c, 1), ThemeEngine.isDark(c) ? 0x33FFFFFF : 0x22000000);
        return g;
    }

    public static String size(long b) {
        if (b < 1024) return b + " B";
        double v = b;
        String[] u = {"KB", "MB", "GB", "TB"};
        int i = -1;
        do { v /= 1024; i++; } while (v >= 1024 && i < u.length - 1);
        return String.format(Locale.getDefault(), v < 10 ? "%.1f %s" : "%.0f %s", v, u[i]);
    }

    public static String speed(long bps) { return size(bps) + "/s"; }

    public static String duration(long sec) {
        if (sec < 0) return "—";
        if (sec < 60) return sec + " s";
        if (sec < 3600) return (sec / 60) + " min " + (sec % 60) + " s";
        return (sec / 3600) + " h " + ((sec % 3600) / 60) + " min";
    }

    public static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

}
