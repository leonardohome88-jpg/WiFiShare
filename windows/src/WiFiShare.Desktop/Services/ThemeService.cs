using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Microsoft.Win32;

namespace WiFiShare.Desktop.Services;

/// <summary>
/// Motor visual Glassmorphism, equivalente a ThemeEngine de Android: mismos temas, colores de acento,
/// transparencia, desenfoque y extracción automática de paleta. En Windows 11 (22H2+) puede usar el
/// material Mica del sistema detrás de las tarjetas translúcidas.
/// </summary>
public static class ThemeService
{
    public static readonly string[] PresetIds = { "fluent", "aurora", "atardecer", "bosque", "grafito", "oceano" };
    public static readonly string[] PresetNames = { "Fluent azul", "Aurora", "Atardecer", "Bosque", "Grafito", "Océano" };
    static readonly uint[][] PresetLight =
    {
        new uint[] { 0xFF9CC9FF, 0xFFC7B8FF, 0xFFEAF2FF }, new uint[] { 0xFF7FE3F0, 0xFFB79CFF, 0xFFFFA8D9 }, new uint[] { 0xFFFFB38A, 0xFFFFD39A, 0xFFFF9BB5 },
        new uint[] { 0xFF9FD8C4, 0xFFC8E6A0, 0xFFE9F5E1 }, new uint[] { 0xFFD5D8DD, 0xFFB9BEC6, 0xFFEEF0F3 }, new uint[] { 0xFF8FD3FF, 0xFF6FB1E8, 0xFFD5F1FF },
    };
    static readonly uint[][] PresetDark =
    {
        new uint[] { 0xFF0B1A33, 0xFF1B3A6B, 0xFF2F2A5E }, new uint[] { 0xFF06283D, 0xFF3A1C71, 0xFF6A0D5A }, new uint[] { 0xFF3B1F2B, 0xFF6B2D2D, 0xFF8A4B1E },
        new uint[] { 0xFF0E2A24, 0xFF134E5E, 0xFF1F3B1F }, new uint[] { 0xFF16181C, 0xFF24272D, 0xFF33363D }, new uint[] { 0xFF031B2E, 0xFF06425C, 0xFF0A2540 },
    };
    public static readonly uint[] PresetAccent = { 0xFF2F8CFF, 0xFF8B5CF6, 0xFFFF6B4A, 0xFF22A06B, 0xFF6B7280, 0xFF0EA5E9 };
    public static readonly uint[] Accents = { 0xFF2F8CFF, 0xFF0EA5E9, 0xFF14B8A6, 0xFF22A06B, 0xFF84CC16, 0xFFF59E0B,
                                              0xFFFF6B4A, 0xFFEF4444, 0xFFEC4899, 0xFF8B5CF6, 0xFF6366F1, 0xFF6B7280 };
    public static readonly uint[] CardColors = { 0, 0xFFFFFFFF, 0xFF1E2128, 0xFFE8F1FF, 0xFFF3E8FF, 0xFFFFEEE6, 0xFFE6F6EE, 0xFF0F1B2D, 0xFF2A1730 };

    static Settings S => AppHost.Settings;
    static uint[]? _palette;
    static string? _paletteKey;

    public static event Action? Changed;

    public static bool SystemIsDark()
    {
        try
        {
            using var k = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            return k?.GetValue("AppsUseLightTheme") is int v && v == 0;
        }
        catch { return false; }
    }

    public static bool IsDark => S.ThemeMode == 2 || (S.ThemeMode == 0 && SystemIsDark());

    static int PresetIndex() { int i = Array.IndexOf(PresetIds, S.Preset); return i < 0 ? 0 : i; }

    public static Color C(uint argb) => Color.FromArgb((byte)(argb >> 24), (byte)(argb >> 16), (byte)(argb >> 8), (byte)argb);
    public static Color WithAlpha(Color c, byte a) => Color.FromArgb(a, c.R, c.G, c.B);
    static Color Blend(Color a, Color b, double t) =>
        Color.FromRgb((byte)(a.R * (1 - t) + b.R * t), (byte)(a.G * (1 - t) + b.G * t), (byte)(a.B * (1 - t) + b.B * t));

    public static Color Accent
    {
        get
        {
            if (S.Accent != 0) return C(S.Accent);
            if (S.CustomBackground && S.AutoPalette && Palette() is { } p) return C(p[0]);
            return C(PresetAccent[PresetIndex()]);
        }
    }

    public static Color CardBase
    {
        get
        {
            if (S.CardColor != 0) return C(S.CardColor | 0xFF000000);
            if (S.CustomBackground && S.AutoPalette && Palette() is { } p)
                return IsDark ? Blend(C(p[1]), C(0xFF101418), 0.75) : Blend(C(p[1]), Colors.White, 0.85);
            return IsDark ? C(0xFF1E2128) : Colors.White;
        }
    }

    /// <summary>Opacidad de las tarjetas (misma fórmula que Android).</summary>
    public static byte CardAlpha => (byte)Math.Min(255, (int)(255 * (1f - S.Transparency / 100f) * 0.92f + 18));

    /// <summary>Aplica el tema a los recursos dinámicos de toda la aplicación.</summary>
    public static void Apply()
    {
        var r = Application.Current.Resources;
        bool dark = IsDark;
        var text = dark ? Colors.White : C(0xFF1B1B1F);
        var acc = Accent;
        var card = CardBase;
        r["WS.Text"] = Frozen(text);
        r["WS.TextSecondary"] = Frozen(dark ? C(0xB3FFFFFF) : C(0xFF5B5F66));
        r["WS.Accent"] = Frozen(acc);
        r["WS.AccentSoft"] = Frozen(WithAlpha(acc, 48));
        r["WS.AccentHover"] = Frozen(Blend(acc, dark ? Colors.White : Colors.Black, 0.12));
        r["WS.Card"] = Frozen(WithAlpha(card, CardAlpha));
        r["WS.CardStrong"] = Frozen(WithAlpha(card, 245));
        r["WS.CardBorder"] = Frozen(dark ? C(0x33FFFFFF) : C(0x66FFFFFF));
        r["WS.Divider"] = Frozen(dark ? C(0x1FFFFFFF) : C(0x1F000000));
        r["WS.Hover"] = Frozen(WithAlpha(text, 20));
        r["WS.Input"] = Frozen(WithAlpha(card, (byte)Math.Min(255, CardAlpha + 40)));
        r["WS.Sidebar"] = Frozen(WithAlpha(card, (byte)(CardAlpha / 2)));
        r["WS.AccentColor"] = acc;
        r["WS.Backdrop"] = BuildBackdropBrush(dark);
        Changed?.Invoke();
    }

    static SolidColorBrush Frozen(Color c) { var b = new SolidColorBrush(c); b.Freeze(); return b; }

    /// <summary>true si Windows 11 22H2+ y el usuario lo desea: se usa Mica detrás de la interfaz.</summary>
    public static bool UseSystemBackdrop => S.SystemBackdrop && !S.CustomBackground && Environment.OSVersion.Version.Build >= 22621;

    static Brush BuildBackdropBrush(bool dark)
    {
        if (UseSystemBackdrop)
        {
            // Mica visible a través de un velo de color del tema.
            var cols = (dark ? PresetDark : PresetLight)[PresetIndex()];
            var g = new LinearGradientBrush(WithAlpha(C(cols[0]), 110), WithAlpha(C(cols[1]), 90), 45);
            g.Freeze();
            return g;
        }
        var bmp = Background(dark, 480, 300);
        var ib = new ImageBrush(bmp) { Stretch = Stretch.UniformToFill };
        ib.Freeze();
        return ib;
    }

    /// <summary>Fondo a baja resolución ya desenfocado: imagen propia o degradado del tema.</summary>
    static BitmapSource Background(bool dark, int w, int h)
    {
        int[]? px = null;
        if (S.CustomBackground && File.Exists(Settings.BackgroundFile))
        {
            try { px = LoadCover(Settings.BackgroundFile, w, h, dark); } catch { }
        }
        px ??= Gradient(w, h, (dark ? PresetDark : PresetLight)[PresetIndex()]);
        int radius = (int)Math.Round(S.Blur * w / 360f);
        if (radius > 0) BoxBlur(px, w, h, Math.Min(25, radius));
        var bmp = BitmapSource.Create(w, h, 96, 96, PixelFormats.Bgra32, null, px, w * 4);
        bmp.Freeze();
        return bmp;
    }

    static int[] LoadCover(string file, int w, int h, bool dark)
    {
        var src = new BitmapImage();
        src.BeginInit();
        src.CacheOption = BitmapCacheOption.OnLoad;
        src.UriSource = new Uri(file);
        src.DecodePixelWidth = w * 2;
        src.EndInit();
        var dv = new DrawingVisual();
        using (var dc = dv.RenderOpen())
        {
            double scale = Math.Max(w / (double)src.PixelWidth, h / (double)src.PixelHeight);
            double dw = src.PixelWidth * scale, dh = src.PixelHeight * scale;
            dc.DrawImage(src, new Rect((w - dw) / 2, (h - dh) / 2, dw, dh));
            dc.DrawRectangle(new SolidColorBrush(dark ? C(0x59000000) : C(0x40FFFFFF)), null, new Rect(0, 0, w, h));
        }
        var rtb = new RenderTargetBitmap(w, h, 96, 96, PixelFormats.Pbgra32);
        rtb.Render(dv);
        var px = new int[w * h];
        rtb.CopyPixels(px, w * 4, 0);
        return px;
    }

    static int[] Gradient(int w, int h, uint[] cols)
    {
        var dv = new DrawingVisual();
        using (var dc = dv.RenderOpen())
        {
            dc.DrawRectangle(new LinearGradientBrush(C(cols[0]), C(cols[1]), new Point(0, 0), new Point(1, 1)), null, new Rect(0, 0, w, h));
            var r1 = new RadialGradientBrush(WithAlpha(C(cols[2]), 200), Colors.Transparent)
            { Center = new Point(0.85, 0.15), GradientOrigin = new Point(0.85, 0.15), RadiusX = 0.6 * Math.Max(w, h) / w, RadiusY = 0.6 * Math.Max(w, h) / h };
            dc.DrawRectangle(r1, null, new Rect(0, 0, w, h));
            var r2 = new RadialGradientBrush(WithAlpha(C(cols[1]), 160), Colors.Transparent)
            { Center = new Point(0.1, 0.9), GradientOrigin = new Point(0.1, 0.9), RadiusX = 0.5 * Math.Max(w, h) / w, RadiusY = 0.5 * Math.Max(w, h) / h };
            dc.DrawRectangle(r2, null, new Rect(0, 0, w, h));
        }
        var rtb = new RenderTargetBitmap(w, h, 96, 96, PixelFormats.Pbgra32);
        rtb.Render(dv);
        var px = new int[w * h];
        rtb.CopyPixels(px, w * 4, 0);
        return px;
    }

    /// <summary>Desenfoque gaussiano aproximado (3 pasadas de caja) sobre píxeles BGRA.</summary>
    static void BoxBlur(int[] px, int w, int h, int r)
    {
        var tmp = new int[px.Length];
        for (int pass = 0; pass < 3; pass++)
        {
            BlurLine(px, tmp, w, h, r, true);
            BlurLine(tmp, px, h, w, r, false);
        }
    }

    // Desenfoca filas de src y escribe en dst traspuesto (así la segunda llamada trata columnas).
    static void BlurLine(int[] src, int[] dst, int w, int h, int r, bool fromRows)
    {
        int div = r * 2 + 1;
        for (int y = 0; y < h; y++)
        {
            int sa = 0, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++)
            {
                int p = src[y * w + Math.Clamp(i, 0, w - 1)];
                sa += (p >> 24) & 255; sr += (p >> 16) & 255; sg += (p >> 8) & 255; sb += p & 255;
            }
            for (int x = 0; x < w; x++)
            {
                dst[x * h + y] = ((sa / div) << 24) | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int pOut = src[y * w + Math.Clamp(x - r, 0, w - 1)], pIn = src[y * w + Math.Clamp(x + r + 1, 0, w - 1)];
                sa += ((pIn >> 24) & 255) - ((pOut >> 24) & 255);
                sr += ((pIn >> 16) & 255) - ((pOut >> 16) & 255);
                sg += ((pIn >> 8) & 255) - ((pOut >> 8) & 255);
                sb += (pIn & 255) - (pOut & 255);
            }
        }
    }

    // ------------------------------------------------------------------ paleta automática

    public static void InvalidatePalette() { _palette = null; _paletteKey = null; }

    static uint[]? Palette()
    {
        var f = Settings.BackgroundFile;
        if (!File.Exists(f)) return null;
        string key = f + File.GetLastWriteTimeUtc(f).Ticks;
        if (_palette != null && key == _paletteKey) return _palette;
        try
        {
            var src = new BitmapImage();
            src.BeginInit();
            src.CacheOption = BitmapCacheOption.OnLoad;
            src.UriSource = new Uri(f);
            src.DecodePixelWidth = 48;
            src.EndInit();
            var scaled = new TransformedBitmap(src, new ScaleTransform(48.0 / src.PixelWidth, 48.0 / src.PixelHeight));
            var conv = new FormatConvertedBitmap(scaled, PixelFormats.Bgra32, null, 0);
            int w = conv.PixelWidth, h = conv.PixelHeight;
            var px = new int[w * h];
            conv.CopyPixels(px, w * 4, 0);
            _palette = ExtractPalette(px);
            _paletteKey = key;
            return _palette;
        }
        catch { return null; }
    }

    /// <summary>Idéntico a ThemeEngine.extractPalette de Android: [acento vivo, tono dominante].</summary>
    public static uint[] ExtractPalette(int[] px)
    {
        var weight = new float[36];
        var sum = new float[36, 3];
        var count = new float[36];
        foreach (int p in px)
        {
            int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            ToHsv(r, g, b, out float hh, out float ss, out float vv);
            int bucket = ((int)(hh / 30f) % 12) * 3 + Math.Min(2, (int)(vv * 3));
            weight[bucket] += ss * ss * (0.3f + vv);
            count[bucket] += 1;
            sum[bucket, 0] += r; sum[bucket, 1] += g; sum[bucket, 2] += b;
        }
        int best = 0, dom = 0;
        for (int i = 1; i < 36; i++)
        {
            if (weight[i] > weight[best]) best = i;
            if (count[i] > count[dom]) dom = i;
        }
        uint Avg(int i) => count[i] <= 0 ? 0xFF2F8CFF
            : 0xFF000000 | ((uint)(sum[i, 0] / count[i]) << 16) | ((uint)(sum[i, 1] / count[i]) << 8) | (uint)(sum[i, 2] / count[i]);
        uint accent = Avg(best), dominant = Avg(dom);
        ToHsv((int)(accent >> 16) & 255, (int)(accent >> 8) & 255, (int)accent & 255, out float h2, out float s2, out float v2);
        if (weight[best] < 1f) { h2 = 212; s2 = 0.8f; }
        s2 = Math.Clamp(s2, 0.55f, 0.9f);
        v2 = Math.Clamp(v2, 0.65f, 0.95f);
        return new[] { FromHsv(h2, s2, v2), dominant };
    }

    static void ToHsv(int r, int g, int b, out float h, out float s, out float v)
    {
        float rf = r / 255f, gf = g / 255f, bf = b / 255f;
        float max = Math.Max(rf, Math.Max(gf, bf)), min = Math.Min(rf, Math.Min(gf, bf)), d = max - min;
        v = max;
        s = max == 0 ? 0 : d / max;
        if (d == 0) h = 0;
        else if (max == rf) h = 60 * (((gf - bf) / d) % 6);
        else if (max == gf) h = 60 * ((bf - rf) / d + 2);
        else h = 60 * ((rf - gf) / d + 4);
        if (h < 0) h += 360;
    }

    static uint FromHsv(float h, float s, float v)
    {
        float c = v * s, x = c * (1 - Math.Abs(h / 60f % 2 - 1)), m = v - c;
        float r, g, b;
        if (h < 60) { r = c; g = x; b = 0; } else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; } else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; } else { r = c; g = 0; b = x; }
        return 0xFF000000 | ((uint)Math.Round((r + m) * 255) << 16) | ((uint)Math.Round((g + m) * 255) << 8) | (uint)Math.Round((b + m) * 255);
    }

    // ------------------------------------------------------------------ ventana (Mica / modo oscuro de la barra)

    [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);
    [DllImport("dwmapi.dll")] static extern int DwmExtendFrameIntoClientArea(IntPtr hwnd, ref Margins m);
    [StructLayout(LayoutKind.Sequential)] struct Margins { public int L, R, T, B; }

    /// <summary>Barra de título oscura/clara, esquinas redondeadas y material Mica (Windows 11).</summary>
    public static void ApplyWindow(Window w)
    {
        var hwnd = new WindowInteropHelper(w).Handle;
        if (hwnd == IntPtr.Zero) return;
        int dark = IsDark ? 1 : 0;
        DwmSetWindowAttribute(hwnd, 20, ref dark, 4);          // DWMWA_USE_IMMERSIVE_DARK_MODE
        int round = 2;
        DwmSetWindowAttribute(hwnd, 33, ref round, 4);         // DWMWA_WINDOW_CORNER_PREFERENCE = redondeadas
        var src = HwndSource.FromHwnd(hwnd);
        if (UseSystemBackdrop)
        {
            if (src?.CompositionTarget != null) src.CompositionTarget.BackgroundColor = Colors.Transparent;
            var m = new Margins { L = -1, R = -1, T = -1, B = -1 };
            DwmExtendFrameIntoClientArea(hwnd, ref m);
            int mica = 2;                                       // DWMSBT_MAINWINDOW (Mica)
            DwmSetWindowAttribute(hwnd, 38, ref mica, 4);       // DWMWA_SYSTEMBACKDROP_TYPE
            w.Background = Brushes.Transparent;
        }
        else
        {
            int none = 1;
            if (Environment.OSVersion.Version.Build >= 22621) DwmSetWindowAttribute(hwnd, 38, ref none, 4);
            w.Background = IsDark ? new SolidColorBrush(C(0xFF101418)) : new SolidColorBrush(C(0xFFF3F5F9));
        }
    }
}
