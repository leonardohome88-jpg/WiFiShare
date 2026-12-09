using System;
using System.Linq;
using System.Windows.Controls;
using WiFiShare.Core.Transfer;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Transferencias de esta sesión: progreso, MB/s, tiempo restante, cancelar y reintentar.</summary>
public sealed class TransfersPage : PageBase
{
    StackPanel _list = new();
    DateTime _last;

    protected override string PageTitle => "Transferencias";
    protected override string? Subtitle => "Las terminadas quedan guardadas en el Historial.";

    public TransfersPage()
    {
        On(() => AppHost.TransferChanged += Changed, () => AppHost.TransferChanged -= Changed);
        On(() => AppHost.TransferFinished += Changed, () => AppHost.TransferFinished -= Changed);
        On(() => AppHost.IncomingOffer += Changed, () => AppHost.IncomingOffer -= Changed);
        var timer = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        timer.Tick += (_, _) => { if (AppHost.Node?.Transfers.List().Any(t => t.State == TransferState.Running) == true) Fill(); };
        On(timer.Start, timer.Stop);
    }

    protected override System.Windows.UIElement? HeaderActions() =>
        Kit.H(Kit.Button("Limpiar terminadas", "trash", false, () => { AppHost.Node?.Transfers.ClearFinished(); Fill(); }),
              Kit.Button("Abrir recibidos", "folder", false, () => Shell.Reveal(AppHost.Settings.ReceiveFolder)));

    void Changed(Transfer t)
    {
        if (t.State == TransferState.Running && (DateTime.Now - _last).TotalMilliseconds < 500) return;
        Fill();
    }

    protected override void Build(StackPanel body)
    {
        _list = new StackPanel();
        body.Children.Add(_list);
        Fill();
    }

    void Fill()
    {
        _last = DateTime.Now;
        _list.Children.Clear();
        var ts = AppHost.Node?.Transfers.List().OrderByDescending(t => t.CreatedAt).ToList();
        if (ts == null || ts.Count == 0)
        {
            _list.Children.Add(Kit.Card(Kit.Text("No hay transferencias en esta sesión.", 13, false, true)));
            return;
        }
        foreach (var t in ts) _list.Children.Add(Rows.Transfer(t));
    }
}
