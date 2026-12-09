using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Punto de acceso móvil de Windows: estado, nombre/contraseña, QR para unirse y clientes conectados.</summary>
public sealed class HotspotPage : PageBase
{
    Hotspot.Status _st = new() { Message = "Consultando…" };
    bool _busy;
    string? _key;

    protected override string PageTitle => "Hotspot de Windows";
    protected override string? Subtitle => "Crea una red Wi-Fi desde este PC para conectar el teléfono sin router.";

    public HotspotPage()
    {
        var t = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(5) };
        t.Tick += (_, _) => Load();
        On(t.Start, t.Stop);
                Load();
    }

    void Load()
    {
        System.Threading.Tasks.Task.Run(() =>
        {
            var s = Hotspot.Query();
            AppHost.Ui(() =>
            {
                string key = $"{s.Supported}|{s.On}|{s.Ssid}|{s.Passphrase}|{s.Clients}|{s.Message}";
                bool changed = key != _key;
                _st = s; _key = key;
                if (changed && !_busy) Rebuild();
            });
        });
    }

    protected override void Build(StackPanel body)
    {
        var s = _st;
        var head = Kit.Row("hotspot", s.On ? "Punto de acceso activo" : s.Supported ? "Punto de acceso desactivado" : "Punto de acceso no disponible",
            s.On ? $"Red «{s.Ssid}» · {s.Clients} de {s.MaxClients} dispositivo(s) conectados" : s.Message ?? "Puedes activarlo desde aquí.");
        var card = Kit.V(head);
        if (s.Supported)
        {
            var ssid = Kit.Input("Nombre de la red", s.Ssid ?? "");
            var pass = Kit.Input("Contraseña (mín. 8 caracteres)", s.Passphrase ?? "");
            card.Children.Add(Kit.Text("Nombre de la red", 13, true));
            card.Children.Add(ssid);
            card.Children.Add(Kit.Text("Contraseña", 13, true));
            card.Children.Add(pass);
            var b = s.On
                ? Kit.H(Kit.Button("Aplicar cambios", "check", false, () => Start(ssid.Text, pass.Text)), Kit.Button("Desactivar", "close", false, Stop))
                : Kit.H(Kit.Button("Activar punto de acceso", "hotspot", true, () => Start(ssid.Text, pass.Text)));
            card.Children.Add(b);
        }
        card.Children.Add(Kit.Button("Abrir Configuración de Windows", "settings", false, Hotspot.OpenSettings));
        body.Children.Add(Kit.Card(card));

        if (s.On && s.Ssid != null)
        {
            var g = new Grid();
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            g.ColumnDefinitions.Add(new ColumnDefinition());
            var qr = new Border { Background = System.Windows.Media.Brushes.White, CornerRadius = new CornerRadius(12), Padding = new Thickness(8), Margin = new Thickness(0, 0, 20, 0),
                Child = new System.Windows.Controls.Image { Width = 180, Height = 180, Source = Qr.Make(Qr.WifiPayload(s.Ssid, s.Passphrase)) } };
            g.Children.Add(qr);
            var ips = WiFiShare.Core.Discovery.DiscoveryService.LocalAddresses();
            var info = Kit.V(Kit.Text("Conectar el teléfono", 16, true),
                Kit.Text("1. Escanea este QR con la cámara del teléfono (o elige la red en sus ajustes Wi-Fi).\n2. Abre WiFi Share en el teléfono: este PC aparecerá en «Dispositivos disponibles».\n3. Si no aparece, usa Conectar por IP con alguna de estas direcciones:", 13, false, true),
                Kit.Text(string.Join("\n", ips.Select(i => i + ":" + (AppHost.Node?.Port ?? 47620))), 15, true));
            if (s.ClientNames.Length > 0) info.Children.Add(Kit.Text("\nConectados: " + string.Join(", ", s.ClientNames), 13, false, true));
            Grid.SetColumn(info, 1);
            g.Children.Add(info);
            body.Children.Add(Kit.Card(g));
        }

        body.Children.Add(Kit.Section("Si Windows no permite activarlo desde aquí"));
        body.Children.Add(Kit.Card(Kit.Text(
            "1. Abre Configuración › Red e Internet › Zona con cobertura inalámbrica móvil (Punto de acceso móvil).\n"
            + "2. Elige compartir por Wi-Fi, edita el nombre y la contraseña y actívalo.\n"
            + "3. Windows 10/11 solo lo activa si el PC tiene alguna conexión (Ethernet o Wi-Fi) y el adaptador lo admite.\n"
            + "Alternativa sin router: crea el hotspot en el teléfono Android (WiFi Share › Crear Hotspot) y conecta el PC a esa red.", 13, false, true)));
    }

    async void Start(string ssid, string pass)
    {
        _busy = true;
        var err = await Hotspot.StartAsync(ssid, pass);
        _busy = false;
        if (err != null) GlassDialog.Info("Punto de acceso", err + "\n\nPuedes activarlo manualmente en Configuración de Windows.");
        await System.Threading.Tasks.Task.Delay(1500);
        AppHost.Node?.Scan();
        Load();
    }

    async void Stop()
    {
        var err = await Hotspot.StopAsync();
        if (err != null) GlassDialog.Info("Punto de acceso", err);
        Load();
    }
}
