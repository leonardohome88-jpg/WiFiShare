using System;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Controls;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Página base: título, contenido desplazable centrado (máx. 1100 px) y suscripción segura a eventos.</summary>
public abstract class PageBase : UserControl
{
    protected StackPanel Body = new();
    readonly List<Action> _detach = new();
    protected ScrollViewer Scroller = new();

    protected abstract string PageTitle { get; }
    protected virtual string? Subtitle => null;
    protected abstract void Build(StackPanel body);
    protected virtual UIElement? HeaderActions() => null;
    protected virtual bool Scrollable => true;

    protected PageBase()
    {
        Loaded += (_, _) => { if (Body.Children.Count == 0) Rebuild(); };
    }

    public void Rebuild()
    {
        double offset = Scroller.VerticalOffset;
        var outer = new Grid { Margin = new Thickness(24, 20, 24, 0) };
        outer.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        outer.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var head = new Grid { Margin = new Thickness(6, 0, 6, 8) };
        head.ColumnDefinitions.Add(new ColumnDefinition());
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var titles = Kit.V(Kit.Title(PageTitle));
        if (Subtitle != null) titles.Children.Add(Kit.Text(Subtitle, 13, false, true));
        head.Children.Add(titles);
        if (HeaderActions() is { } actions) { Grid.SetColumn(actions, 1); head.Children.Add(actions); }
        outer.Children.Add(head);

        Body = new StackPanel { MaxWidth = 1100, Margin = new Thickness(0, 0, 0, 24) };
        Build(Body);
        if (Scrollable)
        {
            Scroller = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = Body, PanningMode = PanningMode.VerticalOnly };
            Grid.SetRow(Scroller, 1);
            outer.Children.Add(Scroller);
            Scroller.ScrollToVerticalOffset(offset);
        }
        else
        {
            Grid.SetRow(Body, 1);
            Body.Margin = new Thickness(0);
            outer.Children.Add(Body);
        }
        Content = outer;
    }

    /// <summary>Suscribe un manejador que se elimina al salir de la página.</summary>
    protected void On(Action subscribe, Action unsubscribe)
    {
        subscribe();
        _detach.Add(unsubscribe);
    }

    public void Detach()
    {
        foreach (var d in _detach) d();
        _detach.Clear();
    }

    protected Window Owner => Window.GetWindow(this) ?? Application.Current.MainWindow!;
}
