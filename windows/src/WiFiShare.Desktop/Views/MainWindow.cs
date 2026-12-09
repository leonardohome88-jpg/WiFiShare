using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Ventana principal: fondo Glassmorphism, menú lateral adaptable y páginas.</summary>
public sealed class MainWindow : Window
{
    readonly Dictionary<string, RadioButton> _nav = new();
    readonly List<TextBlock> _navLabels = new();
    readonly ContentControl _host = new();
    readonly Border _sidebar = new();
    TextBlock _status = null!;
    Ellipse _dot = null!;
    StackPanel _brand = null!;
    string _current = "home";
    bool _trayHintShown;

    static readonly (string id, string icon, string label)[] Pages =
    {
        ("home", "wifi", "Inicio"), ("send", "send", "Enviar"), ("devices", "link", "Dispositivos"),
        ("transfers", "download", "Transferencias"), ("library", "library", "Biblioteca"), ("history", "history", "Historial"),
        ("hotspot", "hotspot", "Hotspot"), ("settings", "settings", "Ajustes"),
    };

    public MainWindow()
    {
        Title = "WiFi Share";
        Width = 1180; Height = 760; MinWidth = 520; MinHeight = 480;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        UseLayoutRounding = true;
        try { Icon = BitmapFrame.Create(new Uri("pack://application:,,,/Assets/wifishare.ico")); } catch { }
        AllowDrop = true;
        Drop += OnDrop;

        var root = new Grid();
        var backdrop = new Border();
        backdrop.SetResourceReference(Border.BackgroundProperty, "WS.Backdrop");
        root.Children.Add(backdrop);

        var layout = new Grid();
        layout.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        layout.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        root.Children.Add(layout);

        // ---- menú lateral
        _sidebar.Padding = new Thickness(10, 14, 10, 14);
        _sidebar.SetResourceReference(Border.BackgroundProperty, "WS.Sidebar");
        var side = new DockPanel { LastChildFill = false };
        _brand = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(8, 0, 8, 18) };
        var logo = new Image { Width = 34, Height = 34, Source = new BitmapImage(new Uri("pack://application:,,,/Assets/logo.png")) };
        RenderOptions.SetBitmapScalingMode(logo, BitmapScalingMode.HighQuality);
        _brand.Children.Add(logo);
        var brandText = Kit.Text("WiFi Share", 18, true);
        brandText.Margin = new Thickness(10, 0, 0, 0);
        brandText.VerticalAlignment = VerticalAlignment.Center;
        _brand.Children.Add(brandText);
        _navLabels.Add(brandText);
        DockPanel.SetDock(_brand, Dock.Top);
        side.Children.Add(_brand);
        foreach (var (id, icon, label) in Pages)
        {
            var sp = new StackPanel { Orientation = Orientation.Horizontal };
            var ic = new Icon(icon, 18);
            sp.Children.Add(ic);
            var tb = Kit.Text(label, 14);
            tb.Margin = new Thickness(12, 0, 0, 0);
            tb.TextWrapping = TextWrapping.NoWrap;
            sp.Children.Add(tb);
            _navLabels.Add(tb);
            var rb = new RadioButton { Content = sp, GroupName = "nav", ToolTip = label };
            rb.SetResourceReference(StyleProperty, "NavButton");
            string pid = id;
            rb.Checked += (_, _) => { if (_current != pid) Show(pid); };
            System.Windows.Automation.AutomationProperties.SetName(rb, label);
            DockPanel.SetDock(rb, Dock.Top);
            side.Children.Add(rb);
            _nav[id] = rb;
        }
        var statusRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(6, 10, 6, 0) };
        _dot = Kit.Dot(false);
        _dot.Margin = new Thickness(4, 0, 8, 0);
        statusRow.Children.Add(_dot);
        _status = Kit.Text("Iniciando…", 12, false, true);
        _status.MaxWidth = 170;
        statusRow.Children.Add(_status);
        _navLabels.Add(_status);
        DockPanel.SetDock(statusRow, Dock.Bottom);
        side.Children.Add(statusRow);
        _sidebar.Child = side;
        layout.Children.Add(_sidebar);

        Grid.SetColumn(_host, 1);
        layout.Children.Add(_host);
        Content = root;

        SizeChanged += (_, _) => Adapt();
        SourceInitialized += (_, _) => ThemeService.ApplyWindow(this);
        ThemeService.Changed += () => { ThemeService.ApplyWindow(this); Show(_current, false); };
        AppHost.NodeChanged += UpdateStatus;
        AppHost.DevicesChanged += UpdateStatus;
        var timer = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(5) };
        timer.Tick += (_, _) => UpdateStatus();
        timer.Start();
        _nav["home"].IsChecked = true;
        Show("home");
        UpdateStatus();
    }

    void Adapt()
    {
        bool compact = ActualWidth < 860;
        foreach (var t in _navLabels) t.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        _sidebar.Width = compact ? 64 : 230;
    }

    void UpdateStatus()
    {
        var n = AppHost.Node;
        var ips = WiFiShare.Core.Discovery.DiscoveryService.LocalAddresses();
        if (n == null)
        {
            _status.Text = AppHost.StartError ?? "Iniciando…";
            _dot.Fill = new SolidColorBrush(AppHost.StartError != null ? Color.FromRgb(0xE5, 0x48, 0x4D) : Color.FromRgb(0xF5, 0x9E, 0x0B));
        }
        else if (ips.Count == 0)
        {
            _status.Text = "Sin red local";
            _dot.Fill = new SolidColorBrush(Color.FromRgb(0xF5, 0x9E, 0x0B));
        }
        else
        {
            _status.Text = $"Visible como «{n.Config.DeviceName}»\n{ips[0]}:{n.Port}";
            _dot.Fill = new SolidColorBrush(Color.FromRgb(0x22, 0xC5, 0x5E));
        }
    }

    public void Navigate(string id)
    {
        if (_nav.TryGetValue(id, out var rb)) { rb.IsChecked = true; Show(id); }
    }

    PageBase? _page;

    void Show(string id, bool animate = true)
    {
        _current = id;
        _page?.Detach();
        _page = id switch
        {
            "send" => new SendPage(),
            "devices" => new DevicesPage(),
            "transfers" => new TransfersPage(),
            "library" => new LibraryPage(),
            "history" => new HistoryPage(),
            "hotspot" => new HotspotPage(),
            "settings" => new SettingsPage(),
            _ => new HomePage(),
        };
        _host.Content = _page;
        if (animate)
        {
            _page.Opacity = 0;
            var tt = new TranslateTransform(0, 12);
            _page.RenderTransform = tt;
            var dur = TimeSpan.FromMilliseconds(220);
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            _page.BeginAnimation(OpacityProperty, new DoubleAnimation(1, dur) { EasingFunction = ease });
            tt.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0, dur) { EasingFunction = ease });
        }
    }

    public PageBase? CurrentPage => _page;

    void OnDrop(object sender, DragEventArgs e)
    {
        if (e.Data.GetData(DataFormats.FileDrop) is string[] paths && paths.Length > 0)
        {
            Navigate("send");
            (_page as SendPage)?.AddPaths(paths);
        }
    }

    /// <summary>Abre un enlace wifishare://pair (p. ej. pegado o desde otra app) en la página de dispositivos.</summary>
    public void OpenPairLink(string link)
    {
        Navigate("devices");
        (_page as DevicesPage)?.PairFromLink(link);
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        if (AppHost.Settings.MinimizeToTray)
        {
            e.Cancel = true;
            Hide();
            if (!_trayHintShown)
            {
                _trayHintShown = true;
                ((App)Application.Current).Notify("WiFi Share sigue activo", "Puedes recibir archivos. Ábrelo o ciérralo desde el icono de la bandeja.");
            }
            return;
        }
        base.OnClosing(e);
        ((App)Application.Current).Quit();
    }
}
