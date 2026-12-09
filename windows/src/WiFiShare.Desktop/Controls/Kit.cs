using System;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Shapes;
using WiFiShare.Core;

namespace WiFiShare.Desktop.Controls;

/// <summary>Componentes Glassmorphism reutilizables (mismo vocabulario visual que Android: tarjetas, filas, píldoras).</summary>
public static class Kit
{
    public static T Res<T>(FrameworkElement e, DependencyProperty p, string key) where T : FrameworkElement { e.SetResourceReference(p, key); return (T)e; }

    public static TextBlock Text(string s, double size = 14, bool bold = false, bool secondary = false)
    {
        var t = new TextBlock { Text = s, FontSize = size, FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal };
        t.SetResourceReference(TextBlock.ForegroundProperty, secondary ? "WS.TextSecondary" : "WS.Text");
        return t;
    }

    public static TextBlock Title(string s) => Text(s, 26, true);

    public static TextBlock Section(string s)
    {
        var t = Text(s, 15, true);
        t.Margin = new Thickness(8, 18, 8, 4);
        return t;
    }

    public static Border Card(UIElement? child = null, double pad = 18)
    {
        var b = new Border { Child = child, Padding = new Thickness(pad) };
        b.SetResourceReference(FrameworkElement.StyleProperty, "Card");
        return b;
    }

    public static StackPanel V(params UIElement[] kids)
    {
        var s = new StackPanel();
        foreach (var k in kids) s.Children.Add(k);
        return s;
    }

    public static StackPanel H(params UIElement[] kids)
    {
        var s = new StackPanel { Orientation = Orientation.Horizontal };
        foreach (var k in kids) s.Children.Add(k);
        return s;
    }

    public static Button Button(string label, string? icon, bool primary, Action click)
    {
        var content = new StackPanel { Orientation = Orientation.Horizontal };
        if (icon != null)
        {
            var ic = new Icon(icon, 18, primary ? Brushes.White : null) { Margin = new Thickness(0, 0, 8, 0) };
            if (!primary) ic.SetResourceReference(Icon.ForegroundProperty, "WS.Accent");
            content.Children.Add(ic);
        }
        var tb = new TextBlock { Text = label, FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center };
        if (primary) tb.Foreground = Brushes.White; else tb.SetResourceReference(TextBlock.ForegroundProperty, "WS.Text");
        content.Children.Add(tb);
        var b = new Button { Content = content, HorizontalAlignment = HorizontalAlignment.Left };
        b.SetResourceReference(FrameworkElement.StyleProperty, primary ? "AccentButton" : "GlassButton");
        b.Click += (_, _) => click();
        System.Windows.Automation.AutomationProperties.SetName(b, label);
        return b;
    }

    public static Button IconButton(string icon, string tip, Action click)
    {
        var b = new Button { Content = new Icon(icon, 18), ToolTip = tip };
        b.SetResourceReference(FrameworkElement.StyleProperty, "IconButton");
        b.Click += (_, _) => click();
        System.Windows.Automation.AutomationProperties.SetName(b, tip);
        return b;
    }

    /// <summary>Icono en un círculo translúcido del color de acento.</summary>
    public static Border Badge(string icon, double size = 40)
    {
        var ic = new Icon(icon, size / 2);
        ic.SetResourceReference(Icon.ForegroundProperty, "WS.Accent");
        var b = new Border { Width = size, Height = size, CornerRadius = new CornerRadius(size / 2), Child = ic };
        b.SetResourceReference(Border.BackgroundProperty, "WS.AccentSoft");
        return b;
    }

    /// <summary>Fila: icono, título, subtítulo y elemento opcional a la derecha.</summary>
    public static Grid Row(string? icon, string title, string? sub, UIElement? trailing = null)
    {
        var g = new Grid { Margin = new Thickness(0, 6, 0, 6) };
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        if (icon != null)
        {
            var b = Badge(icon);
            b.Margin = new Thickness(0, 0, 12, 0);
            g.Children.Add(b);
        }
        var col = V(Text(title, 14, true));
        ((TextBlock)col.Children[0]).TextTrimming = TextTrimming.CharacterEllipsis;
        ((TextBlock)col.Children[0]).TextWrapping = TextWrapping.NoWrap;
        if (sub != null) col.Children.Add(Text(sub, 12, false, true));
        col.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(col, 1);
        g.Children.Add(col);
        if (trailing != null)
        {
            if (trailing is FrameworkElement fe) fe.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(trailing, 2);
            g.Children.Add(trailing);
        }
        return g;
    }

    /// <summary>Fila clicable con efecto al pasar el ratón.</summary>
    public static Border Clickable(UIElement content, Action click)
    {
        var b = new Border { Child = content, CornerRadius = new CornerRadius(10), Padding = new Thickness(6, 0, 6, 0), Background = Brushes.Transparent, Cursor = System.Windows.Input.Cursors.Hand };
        b.MouseEnter += (_, _) => b.SetResourceReference(Border.BackgroundProperty, "WS.Hover");
        b.MouseLeave += (_, _) => b.Background = Brushes.Transparent;
        b.MouseLeftButtonUp += (_, _) => click();
        return b;
    }

    public static Border Divider()
    {
        var d = new Border { Height = 1, Margin = new Thickness(0, 4, 0, 4) };
        d.SetResourceReference(Border.BackgroundProperty, "WS.Divider");
        return d;
    }

    public static Ellipse Dot(bool on) => new() { Width = 10, Height = 10, Margin = new Thickness(8, 0, 4, 0), Fill = new SolidColorBrush(on ? Color.FromRgb(0x22, 0xC5, 0x5E) : Color.FromRgb(0x9A, 0xA0, 0xA6)) };

    public static TextBox Input(string hint, string value = "")
    {
        var t = new TextBox { Text = value, Tag = hint };
        System.Windows.Automation.AutomationProperties.SetName(t, hint);
        return t;
    }

    public static CheckBox Toggle(string label, bool value, Action<bool> changed)
    {
        var c = new CheckBox { Content = new TextBlock { Text = label, TextWrapping = TextWrapping.Wrap }, IsChecked = value };
        c.SetResourceReference(FrameworkElement.StyleProperty, "Toggle");
        c.Checked += (_, _) => changed(true);
        c.Unchecked += (_, _) => changed(false);
        return c;
    }

    /// <summary>Selector de píldoras (filtros, pestañas).</summary>
    public static WrapPanel Chips(string[] labels, int selected, Action<int> pick)
    {
        var w = new WrapPanel();
        string group = Guid.NewGuid().ToString("N");
        for (int i = 0; i < labels.Length; i++)
        {
            int idx = i;
            var r = new RadioButton { Content = labels[i], GroupName = group, IsChecked = i == selected };
            r.SetResourceReference(FrameworkElement.StyleProperty, "Chip");
            r.Checked += (_, _) => pick(idx);
            w.Children.Add(r);
        }
        return w;
    }

    /// <summary>Cuadrícula adaptable al ancho (UniformGrid recalculado al redimensionar).</summary>
    public static UniformGrid AutoGrid(IEnumerable<UIElement> items, double minWidth)
    {
        var g = new UniformGrid { Columns = 2 };
        foreach (var i in items) g.Children.Add(i);
        g.SizeChanged += (_, e) => g.Columns = Math.Max(1, Math.Min(4, (int)(e.NewSize.Width / minWidth)));
        return g;
    }

    public static Border Spacer(double h) => new() { Height = h };

    public static string Size(long b) => FileUtil.FormatSize(b);

    public static string Speed(long bps) => FileUtil.FormatSize(bps) + "/s";

    public static string Duration(long sec)
    {
        if (sec < 0) return "—";
        if (sec < 60) return sec + " s";
        if (sec < 3600) return $"{sec / 60} min {sec % 60} s";
        return $"{sec / 3600} h {sec % 3600 / 60} min";
    }

    public static string Clock(long ms)
    {
        var t = TimeSpan.FromMilliseconds(ms);
        return t.TotalHours >= 1 ? t.ToString(@"h\:mm\:ss") : t.ToString(@"m\:ss");
    }

    public static DateTime Local(long ms) => DateTimeOffset.FromUnixTimeMilliseconds(ms).LocalDateTime;
}
