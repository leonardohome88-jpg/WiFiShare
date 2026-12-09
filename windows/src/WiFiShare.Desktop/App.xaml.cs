using System;
using System.IO;
using System.IO.Pipes;
using System.Linq;
using System.Threading;
using System.Windows;
using WiFiShare.Core;
using WiFiShare.Core.Pairing;
using WiFiShare.Core.Transfer;
using WiFiShare.Desktop.Services;
using WiFiShare.Desktop.Views;

namespace WiFiShare.Desktop;

/// <summary>Arranque: instancia única, servicio local, bandeja del sistema y avisos de solicitudes entrantes.</summary>
public partial class App : Application
{
    const string MutexName = "WiFiShare.Desktop.SingleInstance";
    const string PipeName = "WiFiShare.Desktop.Activate";
    Mutex? _mutex;
    System.Windows.Forms.NotifyIcon? _tray;
    public static MainWindow? Win { get; private set; }

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        _mutex = new Mutex(true, MutexName, out bool first);
        if (!first)
        {
            // Ya hay una instancia: se le pide que se muestre (o que procese el enlace wifishare://).
            try
            {
                using var c = new NamedPipeClientStream(".", PipeName, PipeDirection.Out);
                c.Connect(1500);
                using var w = new StreamWriter(c);
                var files = SendArgs(e.Args);
                w.WriteLine(files.Length > 0 ? "send\t" + string.Join("\t", files) : e.Args.FirstOrDefault(a => a.StartsWith("wifishare://")) ?? "show");
            }
            catch { }
            Shutdown();
            return;
        }
        DispatcherUnhandledException += (_, ex) =>
        {
            Log.E("App", "error no controlado", ex.Exception);
            MessageBox.Show("Se produjo un error inesperado:\n" + ex.Exception.Message, "WiFi Share", MessageBoxButton.OK, MessageBoxImage.Warning);
            ex.Handled = true;
        };
        AppHost.Init();
        ThemeService.Apply();
        StartPipeServer();
        CreateTray();
        AppHost.IncomingOffer += OnIncomingOffer;
        AppHost.PairingChanged += OnPairing;
        AppHost.TransferFinished += OnFinished;
        Microsoft.Win32.SystemEvents.UserPreferenceChanged += (_, _) => { if (AppHost.Settings.ThemeMode == 0) Dispatcher.BeginInvoke(ThemeService.Apply); };

        new Thread(AppHost.Start) { IsBackground = true, Name = "ws-start" }.Start();

        Win = new MainWindow();
        bool minimized = e.Args.Contains("--minimized");
        if (!minimized) Win.Show();
        if (!AppHost.Settings.FirstRunDone && !minimized) new WelcomeWindow { Owner = Win }.ShowDialog();
        var link = e.Args.FirstOrDefault(a => a.StartsWith("wifishare://"));
        if (link != null) Win.OpenPairLink(link);
        var send = SendArgs(e.Args);
        if (send.Length > 0) SendFiles(send);
    }

    /// <summary>Archivos pasados con «--send» (menú contextual del Explorador «Enviar con WiFi Share»).</summary>
    static string[] SendArgs(string[] args)
    {
        int i = Array.IndexOf(args, "--send");
        return i < 0 ? Array.Empty<string>() : args.Skip(i + 1).Where(a => File.Exists(a) || Directory.Exists(a)).ToArray();
    }

    void SendFiles(string[] paths)
    {
        ShowMain();
        Win?.Navigate("send");
        (Win?.CurrentPage as WiFiShare.Desktop.Views.SendPage)?.AddPaths(paths);
    }

    void StartPipeServer()
    {
        var t = new Thread(() =>
        {
            while (true)
            {
                try
                {
                    using var s = new NamedPipeServerStream(PipeName, PipeDirection.In, 1);
                    s.WaitForConnection();
                    using var r = new StreamReader(s);
                    var msg = r.ReadLine() ?? "show";
                    Dispatcher.BeginInvoke(() =>
                    {
                        ShowMain();
                        if (msg.StartsWith("wifishare://")) Win?.OpenPairLink(msg);
                        else if (msg.StartsWith("send\t")) SendFiles(msg.Split('\t').Skip(1).ToArray());
                    });
                }
                catch { Thread.Sleep(500); }
            }
        }) { IsBackground = true, Name = "ws-pipe" };
        t.Start();
    }

    void CreateTray()
    {
        _tray = new System.Windows.Forms.NotifyIcon
        {
            Text = "WiFi Share",
            Visible = true,
            Icon = LoadIcon(),
        };
        var menu = new System.Windows.Forms.ContextMenuStrip();
        menu.Items.Add("Abrir WiFi Share", null, (_, _) => Dispatcher.BeginInvoke(ShowMain));
        menu.Items.Add("Enviar archivos…", null, (_, _) => Dispatcher.BeginInvoke(() => { ShowMain(); Win?.Navigate("send"); }));
        menu.Items.Add("Abrir carpeta de recibidos", null, (_, _) => Shell.Reveal(AppHost.Settings.ReceiveFolder));
        menu.Items.Add(new System.Windows.Forms.ToolStripSeparator());
        menu.Items.Add("Salir", null, (_, _) => Dispatcher.BeginInvoke(Quit));
        _tray.ContextMenuStrip = menu;
        _tray.DoubleClick += (_, _) => Dispatcher.BeginInvoke(ShowMain);
        _tray.BalloonTipClicked += (_, _) => Dispatcher.BeginInvoke(() => { ShowMain(); if (_balloonTarget != null) Win?.Navigate(_balloonTarget); });
    }

    static System.Drawing.Icon LoadIcon()
    {
        try
        {
            var s = GetResourceStream(new Uri("pack://application:,,,/Assets/wifishare.ico"))?.Stream;
            if (s != null) return new System.Drawing.Icon(s, 32, 32);
        }
        catch { }
        return System.Drawing.SystemIcons.Application;
    }

    string? _balloonTarget;

    /// <summary>Notificación del sistema (Windows 10/11 la muestra como notificación del Centro de actividades).</summary>
    public void Notify(string title, string text, string? target = null)
    {
        if (_tray == null) return;
        _balloonTarget = target;
        _tray.ShowBalloonTip(5000, title, text, System.Windows.Forms.ToolTipIcon.Info);
    }

    public static void ShowMain()
    {
        if (Win == null) return;
        if (!Win.IsVisible) Win.Show();
        if (Win.WindowState == WindowState.Minimized) Win.WindowState = WindowState.Normal;
        Win.Activate();
        Win.Topmost = true;
        Win.Topmost = false;
    }

    void OnIncomingOffer(Transfer t)
    {
        if (t.State != TransferState.AskingUser) return;
        Notify(t.PeerName + " quiere enviarte archivos", $"{t.Files.Count} archivo(s) · {FileUtil.FormatSize(t.TotalBytes)}");
        PromptWindow.ShowOffer(t);
    }

    void OnPairing(PairingSession s)
    {
        if (!s.Incoming || s.State != PairingState.Pending) return;
        Notify("Solicitud de vinculación", $"{s.PeerName} · código {s.SasDisplay}");
        PromptWindow.ShowPairing(s);
    }

    void OnFinished(Transfer t)
    {
        string title = t.State switch
        {
            TransferState.Completed => t.Outgoing ? "Enviado a " + t.PeerName : "Recibido de " + t.PeerName,
            TransferState.Rejected => t.Outgoing ? t.PeerName + " rechazó la transferencia" : "Transferencia rechazada",
            TransferState.Cancelled => "Transferencia cancelada",
            _ => "La transferencia falló",
        };
        Notify(title, $"{t.FilesDone}/{t.Files.Count} archivo(s) · {FileUtil.FormatSize(t.TotalBytes)}" + (t.Error != null ? " · " + t.Error : ""), "transfers");
    }

    public void Quit()
    {
        if (_tray != null) { _tray.Visible = false; _tray.Dispose(); }
        AppHost.Stop();
        Shutdown();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        if (_tray != null) { _tray.Visible = false; _tray.Dispose(); }
        AppHost.Stop();
        base.OnExit(e);
    }
}
