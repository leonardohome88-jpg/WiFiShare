using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Shapes;

namespace WiFiShare.Desktop.Controls;

/// <summary>
/// Icono vectorial de WiFi Share (mismas geometrías que los VectorDrawable de Android,
/// generadas desde branding/icons.json). Trazo + relleno opcional, coloreados con Foreground.
/// </summary>
public sealed class Icon : Grid
{
    public static readonly DependencyProperty NameKeyProperty = DependencyProperty.Register(
        nameof(Kind), typeof(string), typeof(Icon), new PropertyMetadata("", (d, _) => ((Icon)d).Rebuild()));

    public static readonly DependencyProperty ForegroundProperty = DependencyProperty.Register(
        nameof(Foreground), typeof(Brush), typeof(Icon), new FrameworkPropertyMetadata(Brushes.Black, FrameworkPropertyMetadataOptions.Inherits, (d, _) => ((Icon)d).Rebuild()));

    public string Kind { get => (string)GetValue(NameKeyProperty); set => SetValue(NameKeyProperty, value); }
    public Brush Foreground { get => (Brush)GetValue(ForegroundProperty); set => SetValue(ForegroundProperty, value); }

    public Icon()
    {
        Width = 20;
        Height = 20;
        SnapsToDevicePixels = true;
    }

    public Icon(string kind, double size = 20, Brush? fg = null) : this()
    {
        Width = Height = size;
        if (fg != null) Foreground = fg;
        else SetResourceReference(ForegroundProperty, "WS.Text");
        Kind = kind;
    }

    private void Rebuild()
    {
        Children.Clear();
        var vb = new Viewbox { Stretch = Stretch.Uniform };
        var canvas = new Canvas { Width = 24, Height = 24 };
        if (TryFindResource("IconStroke." + Kind) is Geometry g)
            canvas.Children.Add(new Path
            {
                Data = g, Stroke = Foreground, StrokeThickness = 2,
                StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round,
            });
        if (TryFindResource("IconFill." + Kind) is Geometry f)
            canvas.Children.Add(new Path { Data = f, Fill = Foreground });
        vb.Child = canvas;
        Children.Add(vb);
    }
}
