package com.wifishare.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;

import java.io.File;

/**
 * Identidad visual "Windows 11 Glassmorphism" compartida con WiFi Share Desktop:
 * mismos temas predefinidos, colores de acento, opacidad de tarjetas, desenfoque y
 * extracción automática de paleta desde el fondo elegido.
 */
public final class ThemeEngine {

    /** Temas visuales predefinidos (idénticos en Windows: Themes/Presets.cs). */
    public static final String[] PRESET_IDS = {"fluent", "aurora", "atardecer", "bosque", "grafito", "oceano"};
    public static final String[] PRESET_NAMES = {"Fluent azul", "Aurora", "Atardecer", "Bosque", "Grafito", "Océano"};
    private static final int[][] PRESET_LIGHT = {
            {0xFF9CC9FF, 0xFFC7B8FF, 0xFFEAF2FF}, {0xFF7FE3F0, 0xFFB79CFF, 0xFFFFA8D9}, {0xFFFFB38A, 0xFFFFD39A, 0xFFFF9BB5},
            {0xFF9FD8C4, 0xFFC8E6A0, 0xFFE9F5E1}, {0xFFD5D8DD, 0xFFB9BEC6, 0xFFEEF0F3}, {0xFF8FD3FF, 0xFF6FB1E8, 0xFFD5F1FF}};
    private static final int[][] PRESET_DARK = {
            {0xFF0B1A33, 0xFF1B3A6B, 0xFF2F2A5E}, {0xFF06283D, 0xFF3A1C71, 0xFF6A0D5A}, {0xFF3B1F2B, 0xFF6B2D2D, 0xFF8A4B1E},
            {0xFF0E2A24, 0xFF134E5E, 0xFF1F3B1F}, {0xFF16181C, 0xFF24272D, 0xFF33363D}, {0xFF031B2E, 0xFF06425C, 0xFF0A2540}};
    public static final int[] PRESET_ACCENT = {0xFF2F8CFF, 0xFF8B5CF6, 0xFFFF6B4A, 0xFF22A06B, 0xFF6B7280, 0xFF0EA5E9};
    public static final int[] ACCENTS = {0xFF2F8CFF, 0xFF0EA5E9, 0xFF14B8A6, 0xFF22A06B, 0xFF84CC16, 0xFFF59E0B,
            0xFFFF6B4A, 0xFFEF4444, 0xFFEC4899, 0xFF8B5CF6, 0xFF6366F1, 0xFF6B7280};

    private static Bitmap cachedBg;
    private static String cachedKey;
    private static int[] cachedPalette;

    private ThemeEngine() {}

    public static boolean isDark(Context c) {
        int m = App.prefs().themeMode();
        if (m == 1) return false;
        if (m == 2) return true;
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private static int presetIndex() {
        String p = App.prefs().preset();
        for (int i = 0; i < PRESET_IDS.length; i++) if (PRESET_IDS[i].equals(p)) return i;
        return 0;
    }

    public static File backgroundFile(Context c) { return new File(c.getFilesDir(), "background.jpg"); }

    /** Color de acento efectivo: elegido por el usuario, extraído del fondo o el del tema. */
    public static int accent(Context c) {
        Prefs p = App.prefs();
        if (p.accent() != 0) return p.accent();
        if (p.customBackground() && p.autoPalette()) {
            int[] pal = palette(c);
            if (pal != null) return pal[0];
        }
        return PRESET_ACCENT[presetIndex()];
    }

    public static int text(Context c) { return isDark(c) ? 0xFFFFFFFF : 0xFF1B1B1F; }
    public static int textSecondary(Context c) { return isDark(c) ? 0xB3FFFFFF : 0xFF5B5F66; }

    /** Color base de las tarjetas translúcidas. */
    public static int cardBase(Context c) {
        Prefs p = App.prefs();
        if (p.cardColor() != 0) return p.cardColor() | 0xFF000000;
        if (p.customBackground() && p.autoPalette()) {
            int[] pal = palette(c);
            if (pal != null) return isDark(c) ? blend(pal[1], 0xFF101418, 0.75f) : blend(pal[1], 0xFFFFFFFF, 0.85f);
        }
        return isDark(c) ? 0xFF1E2128 : 0xFFFFFFFF;
    }

    /** Opacidad (0–255) de las tarjetas según el ajuste de transparencia. */
    public static int cardAlpha() { return (int) (255 * (1f - App.prefs().transparency() / 100f) * 0.92f + 18); }

    public static GradientDrawable glass(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        int base = cardBase(c);
        g.setColor(Color.argb(Math.min(255, cardAlpha()), Color.red(base), Color.green(base), Color.blue(base)));
        g.setCornerRadius(Ui.dp(c, radiusDp));
        g.setStroke(Math.max(1, Ui.dp(c, 1)), isDark(c) ? 0x33FFFFFF : 0x66FFFFFF);
        return g;
    }

    public static GradientDrawable pill(Context c, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(Ui.dp(c, 24));
        return g;
    }

    public static int blend(int a, int b, float t) {
        return Color.argb(255,
                (int) (Color.red(a) * (1 - t) + Color.red(b) * t),
                (int) (Color.green(a) * (1 - t) + Color.green(b) * t),
                (int) (Color.blue(a) * (1 - t) + Color.blue(b) * t));
    }

    public static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    public static void invalidate() {
        cachedBg = null;
        cachedKey = null;
        cachedPalette = null;
    }

    /**
     * Fondo de la aplicación ya desenfocado, a baja resolución (se escala al dibujar).
     * Se calcula una vez y se reutiliza en todas las pantallas.
     */
    public static synchronized Bitmap background(Context c, int w, int h) {
        Prefs p = App.prefs();
        boolean dark = isDark(c);
        String key = p.preset() + dark + p.customBackground() + p.blur() + (w > h) + backgroundFile(c).lastModified();
        if (cachedBg != null && key.equals(cachedKey)) return cachedBg;
        int bw = Math.max(64, w / 4), bh = Math.max(64, h / 4);
        Bitmap out = null;
        if (p.customBackground() && backgroundFile(c).exists()) {
            Bitmap src = decodeSampled(backgroundFile(c), bw, bh);
            if (src != null) {
                out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(out);
                float scale = Math.max(bw / (float) src.getWidth(), bh / (float) src.getHeight());
                float dw = src.getWidth() * scale, dh = src.getHeight() * scale;
                cv.drawBitmap(src, null, new android.graphics.RectF((bw - dw) / 2, (bh - dh) / 2, (bw + dw) / 2, (bh + dh) / 2),
                        new Paint(Paint.FILTER_BITMAP_FLAG));
                src.recycle();
                Paint scrim = new Paint();
                scrim.setColor(dark ? 0x59000000 : 0x40FFFFFF);
                cv.drawRect(0, 0, bw, bh, scrim);
            }
        }
        if (out == null) out = gradient(bw, bh, (dark ? PRESET_DARK : PRESET_LIGHT)[presetIndex()]);
        int radius = Math.round(p.blur() * bw / 360f);
        if (radius > 0) StackBlur.blur(out, Math.min(25, radius));
        cachedBg = out;
        cachedKey = key;
        return out;
    }

    /** Degradado con "iluminación" suave (manchas radiales), estilo Fluent. */
    static Bitmap gradient(int w, int h, int[] cols) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        pt.setShader(new LinearGradient(0, 0, w, h, cols[0], cols[1], Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, pt);
        pt.setShader(new RadialGradient(w * 0.85f, h * 0.15f, Math.max(w, h) * 0.6f, withAlpha(cols[2], 200), 0x00000000, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, pt);
        pt.setShader(new RadialGradient(w * 0.1f, h * 0.9f, Math.max(w, h) * 0.5f, withAlpha(cols[1], 160), 0x00000000, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, pt);
        return b;
    }

    static Bitmap decodeSampled(File f, int reqW, int reqH) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        int s = 1;
        while (o.outWidth / (s * 2) >= reqW && o.outHeight / (s * 2) >= reqH) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /**
     * Paleta armoniosa a partir del fondo: [acento vivo, tono dominante].
     * Mismo algoritmo que Windows (ThemeService.ExtractPalette): histograma de 12 tonos ×
     * 3 niveles de luminosidad ponderado por saturación.
     */
    public static synchronized int[] palette(Context c) {
        if (cachedPalette != null) return cachedPalette;
        File f = backgroundFile(c);
        if (!f.exists()) return null;
        Bitmap b = decodeSampled(f, 48, 48);
        if (b == null) return null;
        Bitmap s = Bitmap.createScaledBitmap(b, 48, 48, true);
        int[] px = new int[48 * 48];
        s.getPixels(px, 0, 48, 0, 0, 48, 48);
        cachedPalette = extractPalette(px);
        return cachedPalette;
    }

    public static int[] extractPalette(int[] px) {
        float[] weight = new float[36];
        float[][] sum = new float[36][3];
        float[] dominantW = new float[36];
        float[] hsv = new float[3];
        for (int p : px) {
            Color.colorToHSV(p, hsv);
            int bucket = ((int) (hsv[0] / 30f) % 12) * 3 + Math.min(2, (int) (hsv[2] * 3));
            float w = hsv[1] * hsv[1] * (0.3f + hsv[2]);
            weight[bucket] += w;
            dominantW[bucket] += 1;
            sum[bucket][0] += Color.red(p);
            sum[bucket][1] += Color.green(p);
            sum[bucket][2] += Color.blue(p);
        }
        int best = 0, dom = 0;
        for (int i = 1; i < 36; i++) {
            if (weight[i] > weight[best]) best = i;
            if (dominantW[i] > dominantW[dom]) dom = i;
        }
        int accent = avg(sum[best], dominantW[best]);
        int dominant = avg(sum[dom], dominantW[dom]);
        // Normaliza el acento para que sea legible sobre tarjetas claras y oscuras.
        Color.colorToHSV(accent, hsv);
        if (weight[best] < 1f) { hsv[0] = 212; hsv[1] = 0.8f; }
        hsv[1] = Math.max(0.55f, Math.min(0.9f, hsv[1]));
        hsv[2] = Math.max(0.65f, Math.min(0.95f, hsv[2]));
        return new int[]{Color.HSVToColor(hsv), dominant};
    }

    private static int avg(float[] s, float n) {
        if (n <= 0) return 0xFF2F8CFF;
        return Color.rgb((int) (s[0] / n), (int) (s[1] / n), (int) (s[2] / n));
    }
}
