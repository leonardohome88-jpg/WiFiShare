using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media.Imaging;
using WiFiShare.Core.Transfer;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Inicio: identidad y estado, accesos rápidos, dispositivos disponibles y transferencias activas.</summary>
public sealed class HomePage : PageBase
{
    StackPanel _devices = new(), _transfers = new();
    DateTime _last;

    protected override string PageTitle => "Inicio";
    protected override string? Subtitle => "Comparte sin límites, sin cables y sin Internet.";

    public HomePage()
    {
        On(() => AppHost.DevicesChanged += Devices, () => AppHost.DevicesChanged -= Devices);
        On(() => AppHost.NodeChanged += Rebuild, () => AppHost.NodeChanged -= Rebuild);
        On(() => AppHost.TransferChanged += Changed, () => AppHost.TransferChanged -= Changed);
        On(() => AppHost.TransferFinished += Changed, () => AppHost.TransferFinished -= Changed);
        On(() => AppHost.IncomingOffer += Changed, () => AppHost.IncomingOffer -= Changed);
    }

    void Changed(Transfer t)
    {
        if (t.State == TransferState.Running && (DateTime.Now - _last).TotalMilliseconds < 500) return;
        Transfers();
    }

    protected override void Build(StackPanel body)
    {
        var n = AppHost.Node;
        var g = new Grid();
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition());
        var logo = new System.Windows.Controls.Image { Width = 64, Height = 64, Source = new BitmapImage(new Uri("pack://application:,,,/Assets/logo.png")), Margin = new Thickness(0, 0, 16, 0) };
        g.Children.Add(logo);
        var ips = WiFiShare.Core.Discovery.DiscoveryService.LocalAddresses();
        var info = Kit.V(Kit.Text(AppHost.Settings.DeviceName, 22, true),
            Kit.Text(n == null ? (AppHost.StartError ?? "Iniciando el servidor local…")
                     : ips.Count == 0 ? "Sin red local: conéctate a una Wi-Fi o activa un hotspot"
                     : "Listo para compartir · " + string.Join(" · ", ips.Select(i => i + ":" + n.Port)), 13, false, true));
        if (n != null) info.Children.Add(Kit.Text("Huella de seguridad: " + n.Identity.Fingerprint, 12, false, true));
        Grid.SetColumn(info, 1);
        g.Children.Add(info);
        body.Children.Add(Kit.Card(g));

        var tiles = new UIElement[]
        {
            Tile("send", "Enviar archivos", "Archivos, carpetas, vídeos o fotos", "send"),
            Tile("receive", "Recibir archivos", "Muestra tu QR, código e IP", "devices"),
            Tile("phone", "Conectar dispositivo", "Android, tableta u otro PC", "devices"),
            Tile("hotspot", "Hotspot de Windows", "Red propia sin router", "hotspot"),
            Tile("library", "Biblioteca", "Vídeos e imágenes en streaming", "library"),
            Tile("history", "Historial", "Buscar, filtrar y ordenar", "history"),
        };
        body.Children.Add(Kit.AutoGrid(tiles, 250));

        var dh = new DockPanel();
        var scan = Kit.IconButton("refresh", "Buscar dispositivos", () => AppHost.Node?.Scan());
        DockPanel.SetDock(scan, Dock.Right);
        dh.Children.Add(scan);
        dh.Children.Add(Kit.Section("Dispositivos disponibles"));
        body.Children.Add(dh);
        _devices = new StackPanel();
        body.Children.Add(Kit.Card(_devices));
        body.Children.Add(Kit.Section("Transferencias activas"));
        _transfers = new StackPanel();
        body.Children.Add(_transfers);
        Devices();
        Transfers();
    }

    UIElement Tile(string icon, string title, string sub, string target)
    {
        var v = Kit.V(Kit.Badge(icon, 44), Kit.Text(title, 15, true), Kit.Text(sub, 12, false, true));
        ((FrameworkElement)v.Children[0]).HorizontalAlignment = HorizontalAlignment.Left;
        ((FrameworkElement)v.Children[1]).Margin = new Thickness(0, 10, 0, 0);
        var card = Kit.Card(v);
        card.Cursor = System.Windows.Input.Cursors.Hand;
        card.MouseLeftButtonUp += (_, _) => App.Win?.Navigate(target);
        card.MouseEnter += (_, _) => card.SetResourceReference(Border.BorderBrushProperty, "WS.Accent");
        card.MouseLeave += (_, _) => card.SetResourceReference(Border.BorderBrushProperty, "WS.CardBorder");
        return card;
    }

    void Devices()
    {
        _devices.Children.Clear();
        var devs = Rows.Devices();
        if (devs.Count == 0)
        {
            _devices.Children.Add(Kit.Text(AppHost.Node == null ? "Esperando al servicio…"
                : "No se han detectado dispositivos. Abre WiFi Share en el teléfono o en otro PC dentro de la misma red, o vincúlalo por QR, código o IP en «Dispositivos».", 13, false, true));
            return;
        }
        bool first = true;
        foreach (var d in devs)
        {
            if (!first) _devices.Children.Add(Kit.Divider());
            first = false;
            var row = Kit.Row(Rows.PlatformIcon(d.Platform), d.Name, Rows.Subtitle(d), Kit.Dot(d.Online));
            var dd = d;
            _devices.Children.Add(Kit.Clickable(row, () =>
            {
                if (dd.Paired) { App.Win?.Navigate("send"); (App.Win?.CurrentPage as SendPage)?.SelectPeer(dd.Id); }
                else { App.Win?.Navigate("devices"); (App.Win?.CurrentPage as DevicesPage)?.StartPair(dd.Host, dd.Port, dd.Found?.Fingerprint, null, null); }
            }));
        }
    }

    void Transfers()
    {
        _last = DateTime.Now;
        _transfers.Children.Clear();
        var list = AppHost.Node?.Transfers.List().Where(t => !t.State.IsFinal() || WiFiShare.Core.Protocol.NowMs() - t.FinishedAt < 60000).OrderByDescending(t => t.CreatedAt).ToList();
        if (list == null || list.Count == 0) { _transfers.Children.Add(Kit.Card(Kit.Text("No hay transferencias en curso.", 13, false, true))); return; }
        foreach (var t in list) _transfers.Children.Add(Rows.Transfer(t));
    }
}
