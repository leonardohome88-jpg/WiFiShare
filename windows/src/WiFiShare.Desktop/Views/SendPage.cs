using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using WiFiShare.Core.Transfer;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Enviar: varios archivos o carpetas completas (también arrastrando), elegir destino y enviar por bloques.</summary>
public sealed class SendPage : PageBase
{
    static readonly List<string> Selected = new();   // se conserva al cambiar de página
    static string? _peer;
    StackPanel _sel = new(), _devs = new();

    protected override string PageTitle => "Enviar archivos";
    protected override string? Subtitle => "Arrastra archivos o carpetas a esta ventana. Se envían sin recomprimir y se verifican con SHA-256.";

    public SendPage()
    {
        On(() => AppHost.DevicesChanged += Devs, () => AppHost.DevicesChanged -= Devs);
        AllowDrop = true;
    }

    public void SelectPeer(string id) { _peer = id; Devs(); }

    public void AddPaths(IEnumerable<string> paths)
    {
        foreach (var p in paths) if (!Selected.Contains(p, StringComparer.OrdinalIgnoreCase)) Selected.Add(p);
        Sel();
    }

    protected override void Build(StackPanel body)
    {
        body.Children.Add(Kit.Section("1 · Qué quieres enviar"));
        var drop = new Border { CornerRadius = new System.Windows.CornerRadius(14), BorderThickness = new Thickness(2), Padding = new Thickness(18), Margin = new Thickness(6) };
        drop.SetResourceReference(Border.BorderBrushProperty, "WS.AccentSoft");
        drop.SetResourceReference(Border.BackgroundProperty, "WS.Card");
        var pick = Kit.V(Kit.Text("Suelta aquí archivos o carpetas", 15, true),
            Kit.H(Kit.Button("Elegir archivos", "folder", false, PickFiles), Kit.Button("Elegir carpeta", "folder", false, PickFolder)));
        drop.Child = pick;
        body.Children.Add(drop);
        _sel = new StackPanel();
        body.Children.Add(Kit.Card(_sel));
        Sel();

        var dh = new DockPanel();
        var scan = Kit.IconButton("refresh", "Buscar dispositivos", () => AppHost.Node?.Scan());
        DockPanel.SetDock(scan, Dock.Right);
        dh.Children.Add(scan);
        dh.Children.Add(Kit.Section("2 · A qué dispositivo"));
        body.Children.Add(dh);
        _devs = new StackPanel();
        body.Children.Add(Kit.Card(_devs));
        Devs();
        var send = Kit.Button("Enviar", "send", true, Send);
        send.Margin = new Thickness(6, 12, 6, 6);
        body.Children.Add(send);
    }

    void PickFiles()
    {
        var dlg = new Microsoft.Win32.OpenFileDialog { Multiselect = true, Title = "Elegir archivos para enviar" };
        if (dlg.ShowDialog(Owner) == true) AddPaths(dlg.FileNames);
    }

    void PickFolder()
    {
        using var dlg = new System.Windows.Forms.FolderBrowserDialog { Description = "Elegir carpeta para enviar (se conserva su estructura)", UseDescriptionForTitle = true };
        if (dlg.ShowDialog() == System.Windows.Forms.DialogResult.OK) AddPaths(new[] { dlg.SelectedPath });
    }

    void Sel()
    {
        _sel.Children.Clear();
        if (Selected.Count == 0)
        {
            _sel.Children.Add(Kit.Text("Nada seleccionado todavía. También puedes elegir «Enviar con WiFi Share» desde el menú contextual del Explorador.", 13, false, true));
            return;
        }
        var head = new DockPanel();
        var clear = Kit.IconButton("trash", "Vaciar selección", () => { Selected.Clear(); Sel(); });
        DockPanel.SetDock(clear, Dock.Right);
        head.Children.Add(clear);
        long total = 0; int count = 0;
        foreach (var p in Selected) Measure(p, ref total, ref count);
        head.Children.Add(Kit.Text($"{count} archivo(s) · {Kit.Size(total)}", 15, true));
        _sel.Children.Add(head);
        foreach (var p in Selected.Take(40).ToList())
        {
            bool dir = Directory.Exists(p);
            long sz = 0; int c = 0; Measure(p, ref sz, ref c);
            var path = p;
            _sel.Children.Add(Kit.Row(dir ? "folder" : Icons.For(p), Path.GetFileName(p.TrimEnd('\\')), dir ? $"Carpeta · {c} archivo(s) · {Kit.Size(sz)}" : Kit.Size(sz),
                Kit.IconButton("close", "Quitar", () => { Selected.Remove(path); Sel(); })));
        }
        if (Selected.Count > 40) _sel.Children.Add(Kit.Text($"… y {Selected.Count - 40} más", 12, false, true));
    }

    static void Measure(string p, ref long size, ref int count)
    {
        try
        {
            if (File.Exists(p)) { size += new FileInfo(p).Length; count++; return; }
            if (Directory.Exists(p))
                foreach (var f in Directory.EnumerateFiles(p, "*", new EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true }))
                { try { size += new FileInfo(f).Length; count++; } catch { } }
        }
        catch { }
    }

    void Devs()
    {
        _devs.Children.Clear();
        int paired = 0;
        foreach (var d in Rows.Devices().Where(x => x.Paired))
        {
            if (_peer == null && d.Online) _peer = d.Id;
            if (paired++ > 0) _devs.Children.Add(Kit.Divider());
            bool sel = d.Id == _peer;
            UIElement trailing = sel ? new Icon("check", 22) : (UIElement)Kit.Dot(d.Online);
            if (sel) ((Icon)trailing).SetResourceReference(Icon.ForegroundProperty, "WS.Accent");
            var row = Kit.Clickable(Kit.Row(Rows.PlatformIcon(d.Platform), d.Name, Rows.Subtitle(d), trailing), () => { _peer = d.Id; Devs(); });
            if (sel) row.SetResourceReference(Border.BackgroundProperty, "WS.AccentSoft");
            _devs.Children.Add(row);
        }
        if (paired == 0)
        {
            _devs.Children.Add(Kit.Text("Todavía no hay dispositivos vinculados. Vincula tu teléfono, tableta u otro PC una sola vez y quedará recordado.", 13, false, true));
            _devs.Children.Add(Kit.Button("Vincular dispositivo", "link", false, () => App.Win?.Navigate("devices")));
        }
    }

    void Send()
    {
        var n = AppHost.Node;
        if (n == null) { GlassDialog.Info("Enviar", "El servicio aún no está listo."); return; }
        if (Selected.Count == 0) { GlassDialog.Info("Enviar", "Elige primero los archivos o carpetas."); return; }
        if (_peer == null || n.Peers.Get(_peer) == null) { GlassDialog.Info("Enviar", "Elige el dispositivo de destino."); return; }
        var paths = Selected.ToList();
        var peer = _peer;
        System.Threading.Tasks.Task.Run(() =>
        {
            try
            {
                var sources = new List<ISendSource>();
                foreach (var p in paths) FileSource.AddPath(p, null, sources);
                if (sources.Count == 0) throw new InvalidOperationException("no hay archivos legibles");
                n.SendFiles(peer, sources);
            }
            catch (Exception e) { AppHost.Ui(() => GlassDialog.Info("No se pudo enviar", e.Message)); }
        });
        Selected.Clear();
        App.Win?.Navigate("transfers");
    }
}

/// <summary>Icono según el tipo de archivo.</summary>
public static class Icons
{
    public static string For(string name)
    {
        var m = WiFiShare.Core.FileUtil.GuessMime(name);
        return m.StartsWith("image/") ? "image" : m.StartsWith("video/") ? "play" : "folder";
    }
}
