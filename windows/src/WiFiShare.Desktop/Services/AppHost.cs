using System;
using System.IO;
using System.Linq;
using System.Windows;
using WiFiShare.Core;
using WiFiShare.Core.Pairing;
using WiFiShare.Core.Transfer;

namespace WiFiShare.Desktop.Services;

/// <summary>
/// Aloja el nodo WiFi Share (servidor local, descubrimiento, vinculación y transferencias) y reenvía
/// sus eventos al hilo de la interfaz.
/// </summary>
public static class AppHost
{
    public static Settings Settings { get; private set; } = new();
    public static HistoryStore History { get; private set; } = null!;
    public static WiFiShareNode? Node { get; private set; }
    public static WinStorage Storage { get; private set; } = null!;
    public static WinLibrary Library { get; private set; } = null!;
    public static string? StartError { get; private set; }

    public static event Action? DevicesChanged;
    public static event Action<PairingSession>? PairingChanged;
    public static event Action<Transfer>? TransferChanged;
    public static event Action<Transfer>? TransferFinished;
    public static event Action<Transfer>? IncomingOffer;
    public static event Action? NodeChanged;

    public static void Init()
    {
        Directory.CreateDirectory(Settings.DataDir);
        Log.Sink = (l, t, m) =>
        {
            try { File.AppendAllText(Path.Combine(Settings.DataDir, "wifishare.log"), $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} {l}/{t}: {m}{Environment.NewLine}"); }
            catch { }
        };
        RotateLog();
        Settings = Settings.Load();
        History = new HistoryStore();
        Identity.Protect = Dpapi.Protect;
        Identity.Unprotect = Dpapi.Unprotect;
        PeerStore.Protect = Dpapi.Protect;
        PeerStore.Unprotect = Dpapi.Unprotect;
    }

    static void RotateLog()
    {
        try
        {
            var f = Path.Combine(Settings.DataDir, "wifishare.log");
            if (File.Exists(f) && new FileInfo(f).Length > 2 * 1024 * 1024) File.Move(f, f + ".old", true);
        }
        catch { }
    }

    public static void Start()
    {
        try
        {
            var cfg = new NodeConfig
            {
                Platform = "windows",
                Model = "Windows " + Environment.OSVersion.Version.Build + " · " + Environment.MachineName,
                AppVersion = typeof(AppHost).Assembly.GetName().Version?.ToString(3) ?? "1.0.0",
            };
            Settings.ApplyTo(cfg);
            Directory.CreateDirectory(Settings.ReceiveFolder);
            Storage = new WinStorage(Settings);
            Library = new WinLibrary(Settings);
            var node = new WiFiShareNode(Path.Combine(Settings.DataDir, "node"), cfg, Storage, Library);
            node.DevicesChanged += () => Ui(() => DevicesChanged?.Invoke());
            node.Paired += _ => Ui(() => DevicesChanged?.Invoke());
            node.PairingChanged += s => Ui(() => PairingChanged?.Invoke(s));
            node.IncomingOffer += t => Ui(() => IncomingOffer?.Invoke(t));
            node.TransferChanged += t => Ui(() => TransferChanged?.Invoke(t));
            node.TransferFinished += t =>
            {
                History.Record(t);
                Ui(() => TransferFinished?.Invoke(t));
            };
            node.Start();
            Node = node;
            StartError = null;
        }
        catch (Exception e)
        {
            StartError = "No se pudo iniciar el servidor local: " + e.Message;
            Log.E("AppHost", "inicio", e);
        }
        Ui(() => NodeChanged?.Invoke());
    }

    public static void Stop()
    {
        try { Node?.Stop(); } catch { }
        Node = null;
    }

    /// <summary>Guarda los ajustes y los aplica al nodo en marcha.</summary>
    public static void SaveSettings()
    {
        Settings.Save();
        if (Node != null)
        {
            Settings.ApplyTo(Node.Config);
            Node.Transfers.SetMaxConcurrent(Node.Config.MaxConcurrent);
            Library.SetRoots(WinLibrary.Roots(Settings));
        }
    }

    public static void Ui(Action a)
    {
        var d = Application.Current?.Dispatcher;
        if (d == null) return;
        if (d.CheckAccess()) a(); else d.BeginInvoke(a);
    }

    public static string NetworkSummary()
    {
        var ips = WiFiShare.Core.Discovery.DiscoveryService.LocalAddresses();
        return ips.Count == 0 ? "Sin red local" : string.Join(" · ", ips.Take(3));
    }
}
