using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using WiFiShare.Core;
using WiFiShare.Core.Pairing;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>
/// Dispositivos: mostrar el QR / IP / huella de este PC (para que el teléfono lo vincule), vincular
/// dispositivos detectados o por IP / enlace, comparar el código de 6 dígitos y gestionar los vinculados.
/// </summary>
public sealed class DevicesPage : PageBase
{
    StackPanel _found = new(), _paired = new();
    System.Windows.Controls.Image _qr = new();
    TextBlock _qrInfo = new();
    readonly DispatcherTimer _renew = new() { Interval = TimeSpan.FromMilliseconds(Protocol.QrTokenTtlMs - 30000) };
    PairingSession? _current;
    GlassDialog? _pairDialog;
    StackPanel? _pairContent;
    string? _fp, _tk;

    protected override string PageTitle => "Dispositivos";
    protected override string? Subtitle => "Vincula una vez tu teléfono, tableta u otro PC: quedará recordado.";

    public DevicesPage()
    {
        On(() => AppHost.DevicesChanged += List, () => AppHost.DevicesChanged -= List);
        On(() => AppHost.NodeChanged += Rebuild, () => AppHost.NodeChanged -= Rebuild);
        On(() => AppHost.PairingChanged += OnPairing, () => AppHost.PairingChanged -= OnPairing);
        _renew.Tick += (_, _) => RefreshQr();
        On(() => _renew.Start(), () => _renew.Stop());
    }

    protected override void Build(StackPanel body)
    {
        var n = AppHost.Node;
        // ---- este equipo: QR, IP y huella
        var g = new Grid();
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition());
        var qrBox = new Border { Background = System.Windows.Media.Brushes.White, CornerRadius = new CornerRadius(12), Padding = new Thickness(8), Margin = new Thickness(0, 0, 20, 0), VerticalAlignment = VerticalAlignment.Top };
        _qr = new System.Windows.Controls.Image { Width = 200, Height = 200 };
        System.Windows.Media.RenderOptions.SetBitmapScalingMode(_qr, System.Windows.Media.BitmapScalingMode.NearestNeighbor);
        qrBox.Child = _qr;
        g.Children.Add(qrBox);
        var info = Kit.V(Kit.Text("Recibir / vincular este PC", 13, false, true), Kit.Text(AppHost.Settings.DeviceName, 22, true),
            Kit.Text("En el teléfono: WiFi Share › Conectar con Windows › Escanear QR.", 14));
        var ips = WiFiShare.Core.Discovery.DiscoveryService.LocalAddresses();
        if (ips.Count == 0) info.Children.Add(Kit.Text("Sin red local. Conéctate a una Wi-Fi o activa el Hotspot.", 14, true));
        foreach (var ip in ips) info.Children.Add(Kit.Row("wifi", ip + (n != null ? " : " + n.Port : ""), "Dirección para «Conectar por IP»"));
        info.Children.Add(Kit.Text("Huella de seguridad: " + (n?.Identity.Fingerprint ?? "—"), 13, true));
        _qrInfo = Kit.Text("", 12, false, true);
        info.Children.Add(_qrInfo);
        Grid.SetColumn(info, 1);
        g.Children.Add(info);
        body.Children.Add(Kit.Card(g));
        RefreshQr();

        // ---- vincular
        var dh = new DockPanel();
        var acts = Kit.H(Kit.Button("Conectar por IP", "link", false, ManualDialog), Kit.Button("Pegar enlace", "qr", false, PasteLink),
            Kit.IconButton("refresh", "Buscar de nuevo", () => AppHost.Node?.Scan()));
        DockPanel.SetDock(acts, Dock.Right);
        dh.Children.Add(acts);
        dh.Children.Add(Kit.Section("Detectados en la red"));
        body.Children.Add(dh);
        _found = new StackPanel();
        body.Children.Add(Kit.Card(_found));
        body.Children.Add(Kit.Section("Dispositivos vinculados"));
        _paired = new StackPanel();
        body.Children.Add(Kit.Card(_paired));
        List();
    }

    void RefreshQr()
    {
        var n = AppHost.Node;
        if (n == null) { _qrInfo.Text = "Iniciando el servicio…"; return; }
        var ips = WiFiShare.Core.Discovery.DiscoveryService.LocalAddresses();
        if (ips.Count == 0) { _qr.Source = null; _qrInfo.Text = "Sin red local: no hay dirección que compartir."; return; }
        _qr.Source = Qr.Make(n.Pairing.QrPayload(ips, n.Pairing.NewQrToken()));
        _qrInfo.Text = "El QR es válido 5 minutos y para un solo uso (se renueva solo).\n"
            + (string.IsNullOrEmpty(AppHost.Settings.Password) ? "Sin contraseña de vinculación." : "Este PC pide contraseña al vincular sin QR.");
    }

    void List()
    {
        _found.Children.Clear();
        _paired.Children.Clear();
        var n = AppHost.Node;
        int f = 0, p = 0;
        foreach (var d in Rows.Devices())
        {
            var dd = d;
            if (!d.Paired)
            {
                if (f++ > 0) _found.Children.Add(Kit.Divider());
                _found.Children.Add(Kit.Row(Rows.PlatformIcon(d.Platform), d.Name, $"{Rows.PlatformLabel(d.Platform)} · {d.Host} · huella {d.Found?.Fingerprint}",
                    Kit.Button("Vincular", "link", true, () => StartPair(dd.Host, dd.Port, dd.Found?.Fingerprint, null, null))));
            }
            else
            {
                if (p++ > 0) _paired.Children.Add(Kit.Divider());
                _paired.Children.Add(Kit.Clickable(Kit.Row(Rows.PlatformIcon(d.Platform), d.Name, Rows.Subtitle(d), Kit.Dot(d.Online)), () => Manage(dd)));
            }
        }
        if (f == 0) _found.Children.Add(Kit.Text(n == null ? "Iniciando…"
            : "Ningún dispositivo nuevo detectado. Si la red es «Pública» en Windows, es de invitados o aísla los clientes, usa el QR o la IP.", 13, false, true));
        if (p == 0) _paired.Children.Add(Kit.Text("Aún no hay dispositivos vinculados.", 13, false, true));
        if (n != null)
            foreach (var b in n.Peers.Blocked())
            {
                _paired.Children.Add(Kit.Divider());
                var id = b.DeviceId;
                _paired.Children.Add(Kit.Row("block", b.Name, "Bloqueado: sus conexiones se rechazan", Kit.Button("Desbloquear", null, false, () => { n.Peers.Unblock(id); List(); })));
            }
    }

    // ------------------------------------------------------------------ vinculación

    public void PairFromLink(string text)
    {
        var m = PairingManager.ParseQr(text.Trim());
        if (m == null) { GlassDialog.Info("Enlace no válido", "No es un enlace de vinculación de WiFi Share (wifishare://pair?…)."); return; }
        var hosts = m["h"].Split(',', StringSplitOptions.RemoveEmptyEntries);
        int port = int.TryParse(m.GetValueOrDefault("p"), out var pp) ? pp : Protocol.HttpPort;
        var fp = m.GetValueOrDefault("fp");
        var tk = m.GetValueOrDefault("tk");
        ShowPairDialog("Buscando " + (m.GetValueOrDefault("n") ?? "el dispositivo") + "…", null);
        Task.Run(async () =>
        {
            string? ok = null;
            foreach (var h in hosts)
            {
                try { await WsClient.InfoAsync(h.Trim(), port); ok = h.Trim(); break; } catch { }
            }
            AppHost.Ui(() =>
            {
                if (ok == null) ShowPairDialog("No se puede llegar al dispositivo", $"Ninguna de sus direcciones ({string.Join(", ", hosts)}) responde desde esta red.");
                else StartPair(ok, port, fp, tk, null);
            });
        });
    }

    public void StartPair(string host, int port, string? fp, string? token, string? password)
    {
        var n = AppHost.Node;
        if (n == null) { GlassDialog.Info("Vinculación", "El servicio aún no está listo."); return; }
        if (string.IsNullOrWhiteSpace(host)) return;
        _fp = fp; _tk = token;
        _current = n.Pairing.PairOutgoing(host.Trim(), port, fp, token, password);
        ShowPairDialog("Conectando con " + host + "…", null);
    }

    void ShowPairDialog(string title, string? msg)
    {
        if (_pairDialog == null)
        {
            _pairDialog = new GlassDialog("Vinculación", 480);
            _pairContent = new StackPanel();
            _pairDialog.Add(_pairContent);
            _pairDialog.AddButton("Cerrar", false, null);
            _pairDialog.Closed += (_, _) =>
            {
                var s = _current;
                _current = null;
                _pairDialog = null;
                if (s != null && !s.Finished) AppHost.Node?.Pairing.ConfirmOutgoing(s, false);
            };
            var o = GlassDialog.OwnerWindow();
            if (o != null) _pairDialog.Owner = o;
            _pairDialog.Show();
        }
        _pairContent!.Children.Clear();
        _pairContent.Children.Add(Kit.Text(title, 17, true));
        if (msg != null) { var t = Kit.Text(msg, 14, false, true); t.Margin = new Thickness(0, 8, 0, 0); _pairContent.Children.Add(t); }
    }

    void OnPairing(PairingSession s)
    {
        if (s != _current || _pairDialog == null) return;
        switch (s.State)
        {
            case PairingState.Connecting:
            case PairingState.AwaitingReveal:
                ShowPairDialog("Conectando con " + s.PeerHost + "…", null);
                break;
            case PairingState.Pending:
            case PairingState.Accepted:
                if (s.ViaQr) ShowPairDialog("Vinculando con " + s.PeerName + "…", "La identidad se verificó con el código QR.");
                else if (!s.LocalConfirmed)
                {
                    ShowPairDialog($"¿Ves este mismo código en {s.PeerName}?", null);
                    var code = Kit.Text(s.SasDisplay, 44, true);
                    code.HorizontalAlignment = HorizontalAlignment.Center;
                    code.SetResourceReference(TextBlock.ForegroundProperty, "WS.Accent");
                    _pairContent!.Children.Add(code);
                    _pairContent.Children.Add(Kit.Text("Confírmalo aquí y también en el otro dispositivo. Huella: " + s.PeerFingerprint, 12, false, true));
                    var b = Kit.H(Kit.Button("No coincide", "close", false, () => AppHost.Node?.Pairing.ConfirmOutgoing(s, false)),
                                  Kit.Button("Coincide", "check", true, () => AppHost.Node?.Pairing.ConfirmOutgoing(s, true)));
                    b.HorizontalAlignment = HorizontalAlignment.Right;
                    _pairContent.Children.Add(b);
                }
                else ShowPairDialog($"Esperando confirmación en {s.PeerName}…", $"Código {s.SasDisplay}. Acepta la solicitud en el otro dispositivo.");
                break;
            case PairingState.Paired:
                ShowPairDialog("Vinculado con " + s.PeerName, "Ya podéis enviaros archivos en ambas direcciones. El dispositivo quedará recordado.");
                var id = s.PeerDeviceId!;
                _pairContent!.Children.Add(Kit.Button("Enviar archivos", "send", true, () =>
                {
                    _pairDialog?.Close();
                    App.Win?.Navigate("send");
                    (App.Win?.CurrentPage as SendPage)?.SelectPeer(id);
                }));
                _current = null;
                List();
                break;
            default:
                _current = null;
                if (s.Error == "password_required")
                {
                    _pairDialog?.Close();
                    var pw = GlassDialog.Ask("Contraseña de vinculación", $"{s.PeerName ?? s.PeerHost} está protegido con contraseña.", "", true);
                    if (!string.IsNullOrEmpty(pw)) StartPair(s.PeerHost!, s.PeerPort, _fp, _tk, pw);
                    return;
                }
                var msg = s.Error ?? (s.State == PairingState.Rejected ? "El otro dispositivo rechazó la vinculación." : "La vinculación no se completó.");
                if (msg.Contains("password")) msg = "Contraseña incorrecta.";
                ShowPairDialog(s.State == PairingState.Cancelled ? "Vinculación cancelada" : "No se pudo vincular", msg);
                break;
        }
    }

    void ManualDialog()
    {
        var d = new GlassDialog("Conectar por IP");
        d.Add(Kit.Text($"Escribe la IP que muestra WiFi Share en el otro dispositivo (por ejemplo 192.168.1.20). Puerto normal: {Protocol.HttpPort}.", 13, false, true));
        var ip = Kit.Input("Dirección IP");
        var port = Kit.Input("Puerto", Protocol.HttpPort.ToString());
        var pw = new PasswordBox();
        d.Add(ip); d.Add(port);
        d.Add(Kit.Text("Contraseña (solo si el otro equipo la pide)", 12, false, true));
        d.Add(pw);
        d.AddButton("Cancelar", false, null);
        d.AddButton("Conectar", true, () =>
        {
            var h = ip.Text.Trim();
            int p = int.TryParse(port.Text.Trim(), out var x) ? x : Protocol.HttpPort;
            if (h.Count(c => c == ':') == 1) { int.TryParse(h[(h.IndexOf(':') + 1)..], out p); h = h[..h.IndexOf(':')]; }
            Dispatcher.BeginInvoke(() => StartPair(h, p, null, null, pw.Password.Length == 0 ? null : pw.Password));
        });
        d.Loaded += (_, _) => ip.Focus();
        d.ShowModal();
    }

    void PasteLink()
    {
        string clip = "";
        try { clip = Clipboard.GetText(); } catch { }
        var t = GlassDialog.Ask("Pegar enlace de vinculación", "Pega el enlace wifishare://pair?… (el contenido del QR del otro dispositivo).", clip.StartsWith("wifishare://") ? clip : "");
        if (!string.IsNullOrWhiteSpace(t)) PairFromLink(t);
    }

    // ------------------------------------------------------------------ gestión

    void Manage(Rows.Dev d)
    {
        var n = AppHost.Node;
        var p = n?.Peers.Get(d.Id);
        if (n == null || p == null) return;
        var dlg = new GlassDialog(p.Name, 480);
        dlg.Add(Kit.Text($"{Rows.PlatformLabel(p.Platform)}{(string.IsNullOrEmpty(p.Model) ? "" : " · " + p.Model)}\nÚltima IP: {p.Host}:{p.Port}\n"
            + $"Vinculado: {Kit.Local(p.PairedAt):g}" + (p.LastSeen > 0 ? $"\nVisto: {Kit.Local(p.LastSeen):g}" : "")
            + "\nHuella: " + WsCrypto.FingerprintOf(Codec.UnB64(p.PubKey)), 13, false, true));
        var acts = new WrapPanel { Margin = new Thickness(0, 12, 0, 0) };
        acts.Children.Add(Kit.Button("Enviar archivos", "send", true, () => { dlg.Close(); App.Win?.Navigate("send"); (App.Win?.CurrentPage as SendPage)?.SelectPeer(p.DeviceId); }));
        acts.Children.Add(Kit.Button("Ver su biblioteca", "library", false, () => { dlg.Close(); App.Win?.Navigate("library"); (App.Win?.CurrentPage as LibraryPage)?.SelectSource(p.DeviceId); }));
        acts.Children.Add(Kit.Button("Probar conexión", "refresh", false, async () =>
        {
            bool ok = await n.PingAsync(p.DeviceId);
            GlassDialog.Info(p.Name, ok ? "Responde correctamente." : "No responde. ¿Está abierto WiFi Share y en la misma red?");
            List();
        }));
        acts.Children.Add(Kit.Button("Cambiar nombre", "edit", false, () =>
        {
            var name = GlassDialog.Ask("Nombre del dispositivo", "Nombre con el que lo verás en este PC.", p.Name);
            if (!string.IsNullOrWhiteSpace(name)) { n.Peers.Rename(p.DeviceId, name.Trim()); dlg.Close(); List(); }
        }));
        acts.Children.Add(Kit.Button("Desvincular", "trash", false, async () =>
        {
            if (!GlassDialog.Confirm("¿Desvincular " + p.Name + "?", "Habrá que volver a vincularlo para intercambiar archivos.", "Desvincular")) return;
            dlg.Close();
            await n.UnpairAsync(p.DeviceId, false);
            List();
        }));
        acts.Children.Add(Kit.Button("Bloquear", "block", false, async () =>
        {
            if (!GlassDialog.Confirm("¿Bloquear " + p.Name + "?", "Se elimina el vínculo y se rechazarán sus conexiones hasta que lo desbloquees.", "Bloquear")) return;
            dlg.Close();
            await n.UnpairAsync(p.DeviceId, true);
            List();
        }));
        dlg.Add(acts);
        dlg.AddButton("Cerrar", false, null);
        dlg.ShowModal();
    }
}
