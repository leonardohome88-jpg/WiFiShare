using System;
using System.Collections.Generic;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using WiFiShare.Core;
using WiFiShare.Core.Discovery;
using WiFiShare.Core.Pairing;
using WiFiShare.Core.Transfer;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Diálogo modal translúcido con esquinas redondeadas.</summary>
public class GlassDialog : Window
{
    protected readonly StackPanel Panel = new();
    protected readonly StackPanel Buttons = new() { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 16, 0, 0) };

    public GlassDialog(string? title, double width = 460)
    {
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        ResizeMode = ResizeMode.NoResize;
        SizeToContent = SizeToContent.Height;
        Width = width;
        ShowInTaskbar = false;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        var card = new Border { CornerRadius = new CornerRadius(16), Padding = new Thickness(24), Margin = new Thickness(16), BorderThickness = new Thickness(1) };
        card.SetResourceReference(Border.BackgroundProperty, "WS.CardStrong");
        card.SetResourceReference(Border.BorderBrushProperty, "WS.CardBorder");
        card.Effect = new System.Windows.Media.Effects.DropShadowEffect { BlurRadius = 30, ShadowDepth = 6, Opacity = 0.25, Direction = 270 };
        var root = new StackPanel();
        if (title != null)
        {
            var t = Kit.Text(title, 20, true);
            t.Margin = new Thickness(0, 0, 0, 12);
            root.Children.Add(t);
        }
        root.Children.Add(new ScrollViewer { Content = Panel, MaxHeight = 560, VerticalScrollBarVisibility = ScrollBarVisibility.Auto });
        root.Children.Add(Buttons);
        card.Child = root;
        Content = card;
        MouseLeftButtonDown += (_, e) => { if (e.ButtonState == MouseButtonState.Pressed) try { DragMove(); } catch { } };
        KeyDown += (_, e) => { if (e.Key == Key.Escape) Close(); };
    }

    public Button AddButton(string label, bool primary, Action? onClick, bool close = true)
    {
        var b = Kit.Button(label, null, primary, () => { onClick?.Invoke(); if (close) Close(); });
        Buttons.Children.Add(b);
        return b;
    }

    public void Add(UIElement e) => Panel.Children.Add(e);

    public static Window? OwnerWindow() => Application.Current.Windows.OfType<Window>().FirstOrDefault(w => w.IsActive) ?? App.Win;

    public static void Info(string title, string message)
    {
        var d = new GlassDialog(title);
        d.Add(Kit.Text(message, 14, false, true));
        d.AddButton("Aceptar", true, null);
        d.ShowModal();
    }

    public static bool Confirm(string title, string message, string ok)
    {
        bool r = false;
        var d = new GlassDialog(title);
        d.Add(Kit.Text(message, 14, false, true));
        d.AddButton("Cancelar", false, null);
        d.AddButton(ok, true, () => r = true);
        d.ShowModal();
        return r;
    }

    public static string? Ask(string title, string message, string value, bool password = false)
    {
        string? r = null;
        var d = new GlassDialog(title);
        d.Add(Kit.Text(message, 13, false, true));
        Control box = password ? new PasswordBox() : Kit.Input("", value);
        d.Add(box);
        d.AddButton("Cancelar", false, null);
        d.AddButton("Aceptar", true, () => r = box is PasswordBox pb ? pb.Password : ((TextBox)box).Text);
        d.Loaded += (_, _) => box.Focus();
        d.ShowModal();
        return r;
    }

    public void ShowModal()
    {
        var o = OwnerWindow();
        if (o != null && o != this && o.IsVisible) Owner = o; else WindowStartupLocation = WindowStartupLocation.CenterScreen;
        ShowDialog();
    }
}

/// <summary>Elementos comunes de las páginas: tarjetas de transferencia y lista de dispositivos.</summary>
public static class Rows
{
    public static string StateLabel(Transfer t) => t.State switch
    {
        TransferState.WaitingAccept => $"Esperando a que {t.PeerName} acepte",
        TransferState.AskingUser => "Pendiente de tu confirmación",
        TransferState.Running => $"{t.Percent}% · {Kit.Speed(t.Speed)} · quedan {Kit.Duration(t.EtaSeconds)}",
        TransferState.Retrying => "Conexión perdida · reintentando…" + (t.Error != null ? $" ({t.Error})" : ""),
        TransferState.Interrupted => "Interrumpida · se puede reanudar",
        TransferState.Completed => "Completada en " + Kit.Duration(t.DurationMs / 1000) + (t.DurationMs > 1000 ? " · media " + Kit.Speed(t.TotalBytes * 1000 / t.DurationMs) : ""),
        TransferState.Failed => "Falló" + (t.Error != null ? ": " + t.Error : ""),
        TransferState.Rejected => "Rechazada",
        TransferState.Cancelled => "Cancelada",
        _ => t.State.ToString(),
    };

    static Brush StateBrush(Transfer t) => t.State switch
    {
        TransferState.Completed => new SolidColorBrush(Color.FromRgb(0x22, 0xA0, 0x6B)),
        TransferState.Failed or TransferState.Rejected => new SolidColorBrush(Color.FromRgb(0xE5, 0x48, 0x4D)),
        TransferState.Cancelled or TransferState.Interrupted => new SolidColorBrush(Color.FromRgb(0x9A, 0xA0, 0xA6)),
        TransferState.Retrying => new SolidColorBrush(Color.FromRgb(0xF5, 0x9E, 0x0B)),
        _ => (Brush)Application.Current.Resources["WS.Accent"],
    };

    public static Border Transfer(Transfer t)
    {
        var v = new StackPanel();
        v.Children.Add(Kit.Row(t.Outgoing ? "send" : "receive", (t.Outgoing ? "Para " : "De ") + t.PeerName,
            $"{t.Title} · {t.FilesDone}/{t.Files.Count} archivo(s) · {Kit.Size(t.DoneBytes)} de {Kit.Size(t.TotalBytes)}"));
        var pb = new ProgressBar { Maximum = 1000, Value = t.TotalBytes == 0 ? (t.State == TransferState.Completed ? 1000 : 0) : t.DoneBytes * 1000.0 / t.TotalBytes, Margin = new Thickness(0, 6, 0, 6), Foreground = StateBrush(t) };
        v.Children.Add(pb);
        var foot = new DockPanel();
        var actions = new StackPanel { Orientation = Orientation.Horizontal };
        DockPanel.SetDock(actions, Dock.Right);
        foot.Children.Add(actions);
        foot.Children.Add(Kit.Text(StateLabel(t) + (t.State == TransferState.Running && t.CurrentFile != null ? "\n" + t.CurrentFile : ""), 12, false, true));
        var n = AppHost.Node;
        if (n != null)
        {
            if (!t.State.IsFinal() && t.State != TransferState.AskingUser)
                actions.Children.Add(Kit.Button("Cancelar", "close", false, () => System.Threading.Tasks.Task.Run(() => n.Transfers.Cancel(t.Id))));
            if (t.Outgoing && t.State is TransferState.Failed or TransferState.Interrupted)
                actions.Children.Add(Kit.Button("Reintentar", "refresh", true, () => System.Threading.Tasks.Task.Run(() => n.Transfers.Retry(t.Id))));
            if (t.State == TransferState.AskingUser)
                actions.Children.Add(Kit.Button("Revisar", "check", true, () => PromptWindow.ShowOffer(t)));
            if (!t.Outgoing && t.State == TransferState.Completed)
                actions.Children.Add(Kit.Button("Abrir carpeta", "folder", false, () =>
                {
                    var first = t.Files.FirstOrDefault(f => f.SavedPath != null)?.SavedPath;
                    Shell.Reveal(first ?? AppHost.Settings.ReceiveFolder);
                }));
        }
        v.Children.Add(foot);
        return Kit.Card(v);
    }

    public sealed class Dev
    {
        public string Id = "", Name = "", Platform = "", Host = "";
        public int Port;
        public bool Paired, Online;
        public Peer? Peer;
        public DiscoveredDevice? Found;
    }

    public static List<Dev> Devices()
    {
        var n = AppHost.Node;
        var outList = new List<Dev>();
        if (n == null) return outList;
        var found = n.Discovered();
        foreach (var p in n.Peers.All())
        {
            var d = new Dev { Id = p.DeviceId, Name = p.Name, Platform = p.Platform, Host = p.Host ?? "", Port = p.Port, Paired = true, Peer = p };
            var f = found.FirstOrDefault(x => x.DeviceId == p.DeviceId);
            if (f != null) { d.Online = true; d.Found = f; d.Host = f.Host; d.Port = f.Port; d.Name = f.Name; }
            outList.Add(d);
        }
        foreach (var f in found)
        {
            if (n.Peers.Get(f.DeviceId) != null || n.Peers.IsBlocked(f.DeviceId)) continue;
            outList.Add(new Dev { Id = f.DeviceId, Name = f.Name, Platform = f.Platform, Host = f.Host, Port = f.Port, Online = true, Found = f });
        }
        return outList.OrderByDescending(d => d.Online).ThenByDescending(d => d.Paired).ThenBy(d => d.Name, StringComparer.CurrentCultureIgnoreCase).ToList();
    }

    public static string PlatformLabel(string? p) => p switch { "windows" => "PC con Windows", "android" => "Android", null or "" => "Dispositivo", _ => p };

    public static string PlatformIcon(string? p) => p == "windows" ? "pc" : "phone";

    public static string Subtitle(Dev d) =>
        PlatformLabel(d.Platform) + (d.Online ? " · en línea · " + d.Host : " · no detectado ahora" + (d.Host.Length > 0 ? $" (última IP {d.Host})" : ""))
        + (d.Paired ? " · vinculado" : " · sin vincular");
}

/// <summary>Ventana de confirmación: vinculación entrante (comparar código) o archivos entrantes (aceptar/rechazar).</summary>
public sealed class PromptWindow : GlassDialog
{
    static readonly Dictionary<string, PromptWindow> Open = new();
    readonly string _key;

    PromptWindow(string key, string title) : base(title, 500)
    {
        _key = key;
        Topmost = true;
        ShowInTaskbar = true;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Closed += (_, _) => Open.Remove(_key);
    }

    public static void ShowPairing(PairingSession s)
    {
        string key = "p:" + s.Id;
        if (Open.TryGetValue(key, out var existing)) { existing.Activate(); return; }
        var w = new PromptWindow(key, $"¿Vincular con {s.PeerName}?");
        w.Add(Kit.Text($"{Rows.PlatformLabel(s.PeerPlatform)}{(string.IsNullOrEmpty(s.PeerModel) ? "" : " · " + s.PeerModel)} · IP {s.PeerHost}", 13, false, true));
        if (s.ViaQr) w.Add(Kit.Text("\nEl otro dispositivo escaneó tu código QR.", 14));
        else
        {
            w.Add(Kit.Text("\nComprueba que este código coincide con el que muestra el otro dispositivo:", 14));
            var code = Kit.Text(s.SasDisplay, 44, true);
            code.HorizontalAlignment = HorizontalAlignment.Center;
            code.SetResourceReference(TextBlock.ForegroundProperty, "WS.Accent");
            w.Add(code);
        }
        w.Add(Kit.Text("Huella: " + s.PeerFingerprint, 12, false, true));
        bool answered = false;
        w.AddButton("Rechazar", false, () => { answered = true; AppHost.Node?.Pairing.Respond(s.Id, false); });
        w.AddButton(s.ViaQr ? "Vincular" : "Coinciden", true, () => { answered = true; AppHost.Node?.Pairing.Respond(s.Id, true); });
        Action<PairingSession> watch = x => { if (x.Id == s.Id && x.Finished && !answered) { answered = true; w.Close(); } };
        AppHost.PairingChanged += watch;
        w.Closed += (_, _) => AppHost.PairingChanged -= watch;
        Open[key] = w;
        w.Show();
        w.Activate();
    }

    public static void ShowOffer(Transfer t)
    {
        string key = "t:" + t.Id;
        if (Open.TryGetValue(key, out var existing)) { existing.Activate(); return; }
        if (t.State != TransferState.AskingUser) return;
        var w = new PromptWindow(key, $"{t.PeerName} quiere enviarte archivos");
        w.Add(Kit.Text($"{t.Files.Count} archivo(s) · {Kit.Size(t.TotalBytes)}", 16, true));
        var list = string.Join("\n", t.Files.Take(8).Select(f => $"• {f.RelPath}  ({Kit.Size(f.Size)})"));
        if (t.Files.Count > 8) list += $"\n… y {t.Files.Count - 8} más";
        var lt = Kit.Text(list, 13, false, true);
        lt.Margin = new Thickness(0, 8, 0, 8);
        w.Add(lt);
        w.Add(Kit.Text("Se guardarán en " + AppHost.Settings.ReceiveFolder, 12, false, true));
        bool answered = false;
        w.AddButton("Rechazar", false, () => { answered = true; System.Threading.Tasks.Task.Run(() => AppHost.Node?.Transfers.Reject(t.Id)); });
        w.AddButton("Aceptar", true, () =>
        {
            answered = true;
            System.Threading.Tasks.Task.Run(() => AppHost.Node?.Transfers.Accept(t.Id));
            App.ShowMain();
            App.Win?.Navigate("transfers");
        });
        Action<Transfer> watch = x => { if (x.Id == t.Id && x.State != TransferState.AskingUser && !answered) { answered = true; w.Close(); } };
        AppHost.TransferChanged += watch;
        AppHost.TransferFinished += watch;
        w.Closed += (_, _) => { AppHost.TransferChanged -= watch; AppHost.TransferFinished -= watch; };
        Open[key] = w;
        w.Show();
        w.Activate();
    }
}

/// <summary>Configuración inicial (primer arranque): nombre, carpeta de recibidos y cortafuegos.</summary>
public sealed class WelcomeWindow : GlassDialog
{
    public WelcomeWindow() : base("Bienvenido a WiFi Share", 560)
    {
        var s = AppHost.Settings;
        Add(Kit.Text("Comparte sin límites, sin cables y sin Internet.", 15, true));
        Add(Kit.Text("\nTodo ocurre en tu red local (router o hotspot): sin nube ni servidores externos.\n", 13, false, true));
        Add(Kit.Text("Nombre de este equipo", 13, true));
        var name = Kit.Input("Nombre visible", s.DeviceName);
        Add(name);
        Add(Kit.Text("Carpeta para los archivos recibidos", 13, true));
        var folder = Kit.Input("Carpeta", s.ReceiveFolder);
        var row = new DockPanel();
        var pick = Kit.Button("Elegir…", "folder", false, () =>
        {
            using var dlg = new System.Windows.Forms.FolderBrowserDialog { SelectedPath = folder.Text, ShowNewFolderButton = true };
            if (dlg.ShowDialog() == System.Windows.Forms.DialogResult.OK) folder.Text = dlg.SelectedPath;
        });
        DockPanel.SetDock(pick, Dock.Right);
        row.Children.Add(pick);
        row.Children.Add(folder);
        Add(row);
        bool fw = Firewall.RulesPresent();
        Add(Kit.Text(fw ? "\n✓ El Firewall de Windows ya permite WiFi Share en redes privadas."
                        : "\nEl Firewall de Windows aún no permite que otros dispositivos te encuentren. Pulsa «Permitir en el firewall» (pedirá permiso de administrador). Si Windows pregunta al iniciar, elige «Redes privadas».", 13, false, true));
        if (!fw) Add(Kit.Button("Permitir en el firewall", "shield", false, () =>
        {
            GlassDialog.Info("Firewall", Firewall.Repair() ? "Reglas creadas correctamente." : "No se pudieron crear las reglas (¿se canceló el permiso de administrador?).");
        }));
        Add(Kit.Text("\nRecuerda: la red debe estar marcada como «Privada» en Windows para que la detección automática funcione.", 12, false, true));
        AddButton("Empezar", true, () =>
        {
            if (!string.IsNullOrWhiteSpace(name.Text)) s.DeviceName = name.Text.Trim();
            if (!string.IsNullOrWhiteSpace(folder.Text)) s.ReceiveFolder = folder.Text.Trim();
            s.FirstRunDone = true;
            AppHost.SaveSettings();
        });
    }
}
