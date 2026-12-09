using System;
using System.Collections.Generic;
using System.IO;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using WiFiShare.Core.Library;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Ventana multimedia con barra superior translúcida y pantalla completa (F11).</summary>
public abstract class MediaWindow : Window
{
    protected readonly Grid Root = new() { Background = Brushes.Black };
    protected readonly DockPanel Bar = new() { LastChildFill = true, Background = new SolidColorBrush(Color.FromArgb(0x88, 0, 0, 0)), VerticalAlignment = VerticalAlignment.Top };
    protected readonly StackPanel Actions = new() { Orientation = Orientation.Horizontal };
    protected readonly TextBlock Caption = new() { Foreground = Brushes.White, FontSize = 13, Margin = new Thickness(14, 8, 8, 8), VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis };
    WindowState _prevState;
    WindowStyle _prevStyle;

    protected MediaWindow(string title)
    {
        Title = title;
        Width = 1000; Height = 680; MinWidth = 420; MinHeight = 300;
        Background = Brushes.Black;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        try { Icon = BitmapFrame.Create(new Uri("pack://application:,,,/Assets/wifishare.ico")); } catch { }
        DockPanel.SetDock(Actions, Dock.Right);
        Bar.Children.Add(Actions);
        Bar.Children.Add(Caption);
        Content = Root;
        KeyDown += (_, e) =>
        {
            if (e.Key == Key.F11) ToggleFullscreen();
            else if (e.Key == Key.Escape) { if (WindowStyle == WindowStyle.None) ToggleFullscreen(); else Close(); }
        };
        SourceInitialized += (_, _) => ThemeService.ApplyWindow(this);
    }

    protected void AddBar() { Panel.SetZIndex(Bar, 10); Root.Children.Add(Bar); }

    protected Button Act(string icon, string tip, Action a)
    {
        var b = new Button { Content = new Icon(icon, 18, Brushes.White), ToolTip = tip, Style = (Style)Application.Current.Resources["IconButton"] };
        b.Click += (_, _) => a();
        System.Windows.Automation.AutomationProperties.SetName(b, tip);
        Actions.Children.Add(b);
        return b;
    }

    protected void ToggleFullscreen()
    {
        if (WindowStyle != WindowStyle.None)
        {
            _prevState = WindowState; _prevStyle = WindowStyle;
            WindowStyle = WindowStyle.None;
            WindowState = WindowState.Normal;
            WindowState = WindowState.Maximized;
        }
        else
        {
            WindowStyle = _prevStyle;
            WindowState = _prevState;
        }
    }

    protected static void Toast(string msg) => ((App)Application.Current).Notify("WiFi Share", msg);
}

/// <summary>Visor de imágenes: zoom con rueda/botones, arrastrar, anterior/siguiente, guardar original y enviar.</summary>
public sealed class ImageViewerWindow : MediaWindow
{
    readonly string? _peer;
    readonly List<MediaItem> _items;
    int _index;
    readonly Image _img = new() { Stretch = Stretch.Uniform };
    readonly ScaleTransform _scale = new();
    readonly TranslateTransform _pan = new();
    readonly ProgressBar _busy = new() { IsIndeterminate = true, Width = 160, VerticalAlignment = VerticalAlignment.Center };
    string? _localPath;
    Point? _drag;

    public ImageViewerWindow(string? peer, List<MediaItem> items, MediaItem start) : base("Imagen")
    {
        _peer = peer;
        _items = items;
        _index = Math.Max(0, items.IndexOf(start));
        var tg = new TransformGroup();
        tg.Children.Add(_scale);
        tg.Children.Add(_pan);
        _img.RenderTransform = tg;
        _img.RenderTransformOrigin = new Point(0.5, 0.5);
        RenderOptions.SetBitmapScalingMode(_img, BitmapScalingMode.HighQuality);
        Root.Children.Add(_img);
        Root.Children.Add(_busy);
        var prev = NavButton("chevron_left", "Anterior", HorizontalAlignment.Left, () => Move(-1));
        var next = NavButton("chevron_right", "Siguiente", HorizontalAlignment.Right, () => Move(1));
        Root.Children.Add(prev);
        Root.Children.Add(next);
        Act("search", "Ajustar a la ventana", ResetZoom);
        if (_peer != null) Act("download", "Guardar el original en Recibidos", Save);
        else Act("folder", "Mostrar en el Explorador", () => { if (_localPath != null) Shell.Reveal(_localPath); });
        Act("send", "Enviar a un dispositivo", SendToDevice);
        Act("fullscreen", "Pantalla completa (F11)", ToggleFullscreen);
        AddBar();
        MouseWheel += (_, e) => Zoom(e.Delta > 0 ? 1.15 : 1 / 1.15);
        _img.MouseLeftButtonDown += (_, e) => { if (e.ClickCount == 2) { if (_scale.ScaleX > 1.01) ResetZoom(); else Zoom(2.5); } else { _drag = e.GetPosition(this); _img.CaptureMouse(); } };
        _img.MouseMove += (_, e) =>
        {
            if (_drag == null || _scale.ScaleX <= 1.01) return;
            var p = e.GetPosition(this);
            _pan.X += p.X - _drag.Value.X; _pan.Y += p.Y - _drag.Value.Y;
            _drag = p;
        };
        _img.MouseLeftButtonUp += (_, _) => { _drag = null; _img.ReleaseMouseCapture(); };
        KeyDown += (_, e) => { if (e.Key == Key.Left) Move(-1); else if (e.Key == Key.Right) Move(1); };
        Show(_index);
    }

    Button NavButton(string icon, string tip, HorizontalAlignment h, Action a)
    {
        var b = new Button { Content = new Icon(icon, 26, Brushes.White), ToolTip = tip, HorizontalAlignment = h, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(12),
            Style = (Style)Application.Current.Resources["IconButton"], Background = new SolidColorBrush(Color.FromArgb(0x55, 0, 0, 0)) };
        b.Click += (_, _) => a();
        Panel.SetZIndex(b, 5);
        return b;
    }

    void Zoom(double f)
    {
        double s = Math.Clamp(_scale.ScaleX * f, 1, 10);
        _scale.ScaleX = _scale.ScaleY = s;
        if (s <= 1.01) { _pan.X = _pan.Y = 0; }
    }

    void ResetZoom() { _scale.ScaleX = _scale.ScaleY = 1; _pan.X = _pan.Y = 0; }

    void Move(int d)
    {
        int n = _index + d;
        if (n < 0 || n >= _items.Count) return;
        Show(n);
    }

    async void Show(int i)
    {
        _index = i;
        var it = _items[i];
        ResetZoom();
        _localPath = null;
        Caption.Text = $"{it.Name} · {Kit.Size(it.Size)}" + (it.Width > 0 ? $" · {it.Width}×{it.Height}" : "") + $"   ({i + 1}/{_items.Count})";
        Title = it.Name;
        _busy.Visibility = Visibility.Visible;
        try
        {
            string path = _peer == null ? (AppHost.Library.PathOf(it.Id) ?? throw new FileNotFoundException()) : await MediaFetch.ToCacheAsync(_peer, it);
            if (_index != i) return;
            _localPath = path;
            var bmp = await Task.Run(() =>
            {
                var b = new BitmapImage();
                b.BeginInit();
                b.CacheOption = BitmapCacheOption.OnLoad;
                b.CreateOptions = BitmapCreateOptions.IgnoreColorProfile;
                b.UriSource = new Uri(path);
                b.DecodePixelWidth = 4096;   // solo para mostrar; el archivo original no se modifica
                b.EndInit();
                b.Freeze();
                return b;
            });
            if (_index == i) _img.Source = bmp;
        }
        catch (Exception e) { Caption.Text = it.Name + " · no se puede mostrar: " + e.Message; }
        finally { if (_index == i) _busy.Visibility = Visibility.Collapsed; }
    }

    async void Save()
    {
        if (_peer == null) return;
        var it = _items[_index];
        try { Toast("Guardado en " + await MediaFetch.SaveAsync(_peer, it)); }
        catch (Exception e) { GlassDialog.Info("No se pudo guardar", e.Message); }
    }

    void SendToDevice()
    {
        if (_localPath == null) { GlassDialog.Info("Enviar", "Espera a que la imagen termine de cargarse."); return; }
        App.ShowMain();
        App.Win?.Navigate("send");
        (App.Win?.CurrentPage as SendPage)?.AddPaths(new[] { _localPath });
    }
}

/// <summary>Reproductor: streaming HTTP Range desde el otro dispositivo o archivo local; adelantar, retroceder y pantalla completa.</summary>
public sealed class VideoPlayerWindow : MediaWindow
{
    readonly MediaElement _me = new() { LoadedBehavior = MediaState.Manual, UnloadedBehavior = MediaState.Close, Stretch = Stretch.Uniform };
    readonly Slider _seek = new() { Minimum = 0, Maximum = 1, VerticalAlignment = VerticalAlignment.Center, IsMoveToPointEnabled = true };
    readonly TextBlock _time = new() { Foreground = Brushes.White, Margin = new Thickness(10, 0, 10, 0), VerticalAlignment = VerticalAlignment.Center, FontSize = 12 };
    readonly Button _play;
    readonly ProgressBar _busy = new() { IsIndeterminate = true, Width = 160, VerticalAlignment = VerticalAlignment.Center };
    readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromMilliseconds(400) };
    readonly string? _peer;
    readonly MediaItem _item;
    bool _playing, _dragging;

    public VideoPlayerWindow(string? peer, MediaItem it) : base(it.Name)
    {
        _peer = peer;
        _item = it;
        Root.Children.Add(_me);
        Root.Children.Add(_busy);
        Caption.Text = it.Name + " · " + Kit.Size(it.Size) + (peer != null ? " · streaming" : "");
        if (peer != null) Act("download", "Guardar el original en Recibidos", Save);
        Act("fullscreen", "Pantalla completa (F11)", ToggleFullscreen);
        AddBar();

        var controls = new DockPanel { VerticalAlignment = VerticalAlignment.Bottom, Background = new SolidColorBrush(Color.FromArgb(0x88, 0, 0, 0)), Margin = new Thickness(0) };
        _play = new Button { Content = new Icon("play", 20, Brushes.White), ToolTip = "Reproducir / pausa (Espacio)", Style = (Style)Application.Current.Resources["IconButton"] };
        _play.Click += (_, _) => TogglePlay();
        var back = new Button { Content = new TextBlock { Text = "−10 s", Foreground = Brushes.White }, Style = (Style)Application.Current.Resources["IconButton"], ToolTip = "Retroceder 10 s (←)" };
        back.Click += (_, _) => Jump(-10);
        var fwd = new Button { Content = new TextBlock { Text = "+10 s", Foreground = Brushes.White }, Style = (Style)Application.Current.Resources["IconButton"], ToolTip = "Adelantar 10 s (→)" };
        fwd.Click += (_, _) => Jump(10);
        var vol = new Slider { Minimum = 0, Maximum = 1, Value = 0.8, Width = 90, VerticalAlignment = VerticalAlignment.Center, ToolTip = "Volumen" };
        vol.ValueChanged += (_, e) => _me.Volume = e.NewValue;
        var left = new StackPanel { Orientation = Orientation.Horizontal };
        left.Children.Add(_play); left.Children.Add(back); left.Children.Add(fwd);
        var right = new StackPanel { Orientation = Orientation.Horizontal };
        right.Children.Add(_time); right.Children.Add(vol);
        DockPanel.SetDock(left, Dock.Left);
        DockPanel.SetDock(right, Dock.Right);
        controls.Children.Add(left);
        controls.Children.Add(right);
        controls.Children.Add(_seek);
        Panel.SetZIndex(controls, 10);
        Root.Children.Add(controls);

        _seek.AddHandler(Thumb.DragStartedEvent, new DragStartedEventHandler((_, _) => _dragging = true));
        _seek.AddHandler(Thumb.DragCompletedEvent, new DragCompletedEventHandler((_, _) => { _dragging = false; _me.Position = TimeSpan.FromSeconds(_seek.Value); }));
        _seek.PreviewMouseLeftButtonUp += (_, _) => { if (!_dragging) _me.Position = TimeSpan.FromSeconds(_seek.Value); };
        _me.MediaOpened += (_, _) =>
        {
            _busy.Visibility = Visibility.Collapsed;
            if (_me.NaturalDuration.HasTimeSpan) _seek.Maximum = _me.NaturalDuration.TimeSpan.TotalSeconds;
            Caption.Text = $"{it.Name} · {(_me.NaturalDuration.HasTimeSpan ? Kit.Clock((long)_me.NaturalDuration.TimeSpan.TotalMilliseconds) : "")} · {_me.NaturalVideoWidth}×{_me.NaturalVideoHeight} · {Kit.Size(it.Size)}" + (peer != null ? " · streaming" : "");
        };
        _me.MediaFailed += (_, e) =>
        {
            _busy.Visibility = Visibility.Collapsed;
            GlassDialog.Info("No se puede reproducir", "Windows no tiene el códec para este formato o la conexión se interrumpió (" + e.ErrorException?.Message + ")."
                + (peer != null ? " Puedes guardar el original y abrirlo con otro reproductor." : ""));
        };
        _me.BufferingStarted += (_, _) => _busy.Visibility = Visibility.Visible;
        _me.BufferingEnded += (_, _) => _busy.Visibility = Visibility.Collapsed;
        _me.MediaEnded += (_, _) => { _playing = false; _me.Pause(); _me.Position = TimeSpan.Zero; _play.Content = new Icon("play", 20, Brushes.White); };
        _timer.Tick += (_, _) =>
        {
            if (!_dragging) _seek.Value = _me.Position.TotalSeconds;
            _time.Text = Kit.Clock((long)_me.Position.TotalMilliseconds) + (_me.NaturalDuration.HasTimeSpan ? " / " + Kit.Clock((long)_me.NaturalDuration.TimeSpan.TotalMilliseconds) : "");
        };
        _timer.Start();
        KeyDown += (_, e) =>
        {
            if (e.Key == Key.Space) TogglePlay();
            else if (e.Key == Key.Left) Jump(-10);
            else if (e.Key == Key.Right) Jump(10);
        };
        Root.MouseLeftButtonDown += (_, e) => { if (e.ClickCount == 2) ToggleFullscreen(); };
        Closed += (_, _) => { _timer.Stop(); _me.Close(); };
        Start();
    }

    void Start()
    {
        try
        {
            string src = _peer == null ? (AppHost.Library.PathOf(_item.Id) ?? throw new FileNotFoundException("ya no existe"))
                                       : AppHost.Node!.StreamUrl(_peer, _item.Id);
            _me.Source = new Uri(src);
            _me.Volume = 0.8;
            _me.Play();
            _playing = true;
            _play.Content = new TextBlock { Text = "❚❚", Foreground = Brushes.White, FontSize = 14 };
        }
        catch (Exception e) { GlassDialog.Info("No se puede reproducir", e.Message); }
    }

    void TogglePlay()
    {
        if (_playing) { _me.Pause(); _play.Content = new Icon("play", 20, Brushes.White); }
        else { _me.Play(); _play.Content = new TextBlock { Text = "❚❚", Foreground = Brushes.White, FontSize = 14 }; }
        _playing = !_playing;
    }

    void Jump(int sec)
    {
        var p = _me.Position + TimeSpan.FromSeconds(sec);
        if (p < TimeSpan.Zero) p = TimeSpan.Zero;
        _me.Position = p;
    }

    async void Save()
    {
        if (_peer == null) return;
        Toast("Guardando el original en segundo plano…");
        try { Toast("Vídeo guardado en " + await MediaFetch.SaveAsync(_peer, _item)); }
        catch (Exception e) { GlassDialog.Info("No se pudo guardar", e.Message); }
    }
}
