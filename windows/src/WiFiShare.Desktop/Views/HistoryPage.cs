using System;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Historial: enviados y recibidos, con búsqueda, filtros y orden; detalle con archivos y duración.</summary>
public sealed class HistoryPage : PageBase
{
    static readonly string[] Dirs = { "all", "in", "out" };
    static readonly string[] States = { "all", "Completed", "Failed", "Cancelled", "Rejected" };
    static readonly string[] Sorts = { "date", "size", "name", "peer" };
    static int _dir, _state, _sort;
    static bool _asc;
    static string _search = "";
    StackPanel _list = new();
    TextBlock _totals = new();

    protected override string PageTitle => "Historial";

    public HistoryPage()
    {
        On(() => AppHost.TransferFinished += Fin, () => AppHost.TransferFinished -= Fin);
    }

    void Fin(WiFiShare.Core.Transfer.Transfer _) => Fill();

    protected override UIElement? HeaderActions() => Kit.Button("Borrar historial", "trash", false, () =>
    {
        if (GlassDialog.Confirm("¿Borrar todo el historial?", "Se eliminan los registros, no los archivos recibidos.", "Borrar")) { AppHost.History.Clear(); Fill(); }
    });

    protected override void Build(StackPanel body)
    {
        var search = Kit.Input("Buscar por archivo o dispositivo", _search);
        search.TextChanged += (_, _) => { _search = search.Text; Fill(); };
        var filters = Kit.V(search,
            Kit.Chips(new[] { "Todas", "Recibidas", "Enviadas" }, _dir, i => { _dir = i; Fill(); }),
            Kit.Chips(new[] { "Cualquier estado", "Completadas", "Fallidas", "Canceladas", "Rechazadas" }, _state, i => { _state = i; Fill(); }),
            Kit.H(Kit.Chips(new[] { "Fecha", "Tamaño", "Nombre", "Dispositivo" }, _sort, i => { _sort = i; Fill(); }),
                  Kit.Chips(new[] { "Descendente", "Ascendente" }, _asc ? 1 : 0, i => { _asc = i == 1; Fill(); })));
        _totals = Kit.Text("", 12, false, true);
        filters.Children.Add(_totals);
        body.Children.Add(Kit.Card(filters));
        _list = new StackPanel();
        body.Children.Add(_list);
        Fill();
    }

    static string StateName(string s) => s switch
    {
        "Completed" => "Completada", "Failed" => "Fallida", "Cancelled" => "Cancelada", "Rejected" => "Rechazada", _ => s,
    };

    void Fill()
    {
        _list.Children.Clear();
        var (rin, rout) = AppHost.History.Totals();
        long used = 0;
        try
        {
            if (Directory.Exists(AppHost.Settings.ReceiveFolder))
                used = Directory.EnumerateFiles(AppHost.Settings.ReceiveFolder, "*", new EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true })
                    .Sum(f => { try { return new FileInfo(f).Length; } catch { return 0L; } });
        }
        catch { }
        _totals.Text = $"Total recibido: {Kit.Size(rin)} · enviado: {Kit.Size(rout)} · espacio usado por la carpeta de recibidos: {Kit.Size(used)}";
        var es = AppHost.History.Query(_search, Dirs[_dir], States[_state], Sorts[_sort], _asc);
        if (es.Count == 0) { _list.Children.Add(Kit.Card(Kit.Text(_search.Length > 0 ? $"Sin resultados para «{_search}»." : "El historial está vacío.", 13, false, true))); return; }
        var card = new StackPanel();
        bool first = true;
        foreach (var e in es.Take(500))
        {
            if (!first) card.Children.Add(Kit.Divider());
            first = false;
            var ee = e;
            card.Children.Add(Kit.Clickable(Kit.Row(e.Incoming ? "receive" : "send", e.Title,
                $"{(e.Incoming ? "De " : "Para ")}{e.PeerName} · {Kit.Local(e.FinishedAt):g}\n{e.FileCount} archivo(s) · {Kit.Size(e.TotalBytes)} · {StateName(e.State)}"
                + (e.DurationMs > 0 ? " · " + Kit.Duration(e.DurationMs / 1000) : "")), () => Details(ee)));
        }
        if (es.Count > 500) card.Children.Add(Kit.Text($"… {es.Count - 500} registros más (afina la búsqueda)", 12, false, true));
        _list.Children.Add(Kit.Card(card));
    }

    void Details(HistoryEntry e)
    {
        var d = new GlassDialog(e.Title, 560);
        d.Add(Kit.Text($"{(e.Incoming ? "Origen" : "Destino")}: {e.PeerName}\nInicio: {Kit.Local(e.StartedAt):G}\nFin: {Kit.Local(e.FinishedAt):G}\n"
            + $"Duración: {Kit.Duration(e.DurationMs / 1000)}\nTamaño: {Kit.Size(e.TotalBytes)}" + (e.DurationMs > 1000 ? $" · media {Kit.Speed(e.TotalBytes * 1000 / e.DurationMs)}" : "")
            + $"\nEstado: {StateName(e.State)}" + (e.Error != null ? $" ({e.Error})" : ""), 13, false, true));
        foreach (var f in e.Files.Take(200))
        {
            var saved = f.SavedPath;
            UIElement? open = saved != null && File.Exists(saved) ? Kit.IconButton("folder", "Mostrar en el Explorador", () => Shell.Reveal(saved)) : null;
            string st = f.State switch { "Verified" => "íntegro (SHA-256 verificado)", "Duplicate" => "ya existía (no se duplicó)", "Failed" => "falló", _ => "incompleto" };
            d.Add(Kit.Row(null, f.RelPath, Kit.Size(f.Size) + " · " + st, open));
        }
        d.AddButton("Eliminar registro", false, () => { AppHost.History.Delete(e.Id); Fill(); });
        d.AddButton("Cerrar", true, null);
        d.ShowModal();
    }
}
