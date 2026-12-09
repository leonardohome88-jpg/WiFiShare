using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using WiFiShare.Core;
using WiFiShare.Core.Library;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>
/// Biblioteca multimedia: vídeos e imágenes de este PC o de un dispositivo vinculado. Los vídeos remotos
/// se reproducen por streaming HTTP Range sin descargarlos; las descargas copian el original byte a byte.
/// </summary>
public sealed class LibraryPage : PageBase
{
    static string? _peer;
    static int _kind;
    static readonly string[] Kinds = { "all", "video", "image" };
    List<MediaItem> _items = new();
    UniformGrid _grid = new();
    TextBlock _info = new();
    int _shown, _seq;
    static readonly SemaphoreSlim ThumbGate = new(3);

    protected override string PageTitle => "Biblioteca";
    protected override string? Subtitle => "Vídeos e imágenes originales, sin conversión ni pérdida de calidad.";

    public void SelectSource(string peerId) { _peer = peerId; Rebuild(); }

    protected override void Build(StackPanel body)
    {
        var n = AppHost.Node;
        var peers = n?.Peers.All() ?? new List<Peer>();
        if (_peer != null && peers.All(p => p.DeviceId != _peer)) _peer = null;
        var names = new[] { "Este PC" }.Concat(peers.Select(p => p.Name)).ToArray();
        int sel = _peer == null ? 0 : peers.FindIndex(p => p.DeviceId == _peer) + 1;
        body.Children.Add(Kit.Chips(names, sel, i => { _peer = i == 0 ? null : peers[i - 1].DeviceId; Rebuild(); }));
        body.Children.Add(Kit.Chips(new[] { "Todo", "Vídeos", "Imágenes" }, _kind, i => { _kind = i; Rebuild(); }));
        _info = Kit.Text("Cargando…", 12, false, true);
        _info.Margin = new Thickness(6, 4, 6, 6);
        body.Children.Add(_info);
        _grid = new UniformGrid { Columns = 5 };
        _grid.SizeChanged += (_, e) => _grid.Columns = Math.Max(2, (int)(e.NewSize.Width / 190));
        body.Children.Add(_grid);
        Load();
    }

    void Load()
    {
        int seq = ++_seq;
        var peer = _peer;
        var kind = Kinds[_kind];
        _info.Text = peer == null ? "Leyendo las carpetas de la biblioteca…" : "Pidiendo la biblioteca al otro dispositivo…";
        Task.Run(async () =>
        {
            List<MediaItem> list = new();
            string? err = null;
            try
            {
                if (peer == null) list = AppHost.Library?.List(kind, 0, 20000, out _) ?? new();
                else if (AppHost.Node != null) list = await AppHost.Node.RemoteLibraryAsync(peer, kind);
            }
            catch (Exception e)
            {
                err = e.Message.Contains("library_disabled") || e.Message.Contains("403")
                    ? "Ese dispositivo no comparte su biblioteca (se activa en sus ajustes)."
                    : "No se pudo obtener la biblioteca: " + e.Message + ". ¿Está encendido y en la misma red?";
            }
            AppHost.Ui(() =>
            {
                if (seq != _seq) return;
                _items = list;
                _grid.Children.Clear();
                _shown = 0;
                ShowMore();
                int v = list.Count(i => i.Kind == "video");
                string s = $"{list.Count} elemento(s) · {v} vídeo(s) · {list.Count - v} imagen(es) · {Kit.Size(list.Sum(i => i.Size))}";
                if (peer == null) s += " · carpetas: " + string.Join(", ", WinLibrary.Roots(AppHost.Settings).Select(Path.GetFileName));
                _info.Text = err != null ? err + (list.Count > 0 ? "\n" + s : "") : s;
            });
        });
    }

    void ShowMore()
    {
        if (_grid.Children.Count > 0 && _grid.Children[^1] is Button more && more.Tag as string == "more") _grid.Children.Remove(more);
        int end = Math.Min(_items.Count, _shown + 300);
        for (int i = _shown; i < end; i++) _grid.Children.Add(Tile(i));
        _shown = end;
        if (_shown < _items.Count)
        {
            var b = Kit.Button($"Mostrar más ({_items.Count - _shown})", "chevron_right", false, ShowMore);
            b.Tag = "more";
            _grid.Children.Add(b);
        }
    }

    UIElement Tile(int index)
    {
        var it = _items[index];
        var img = new Image { Stretch = Stretch.UniformToFill };
        RenderOptions.SetBitmapScalingMode(img, BitmapScalingMode.HighQuality);
        var placeholder = new Icon(it.Kind == "video" ? "play" : "image", 34) { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
        placeholder.SetResourceReference(Icon.ForegroundProperty, "WS.TextSecondary");
        var grid = new Grid { Height = 150, ClipToBounds = true };
        grid.Children.Add(placeholder);
        grid.Children.Add(img);
        var name = new TextBlock { Text = it.Name, Foreground = Brushes.White, FontSize = 11, Margin = new Thickness(8, 6, 8, 0), TextTrimming = TextTrimming.CharacterEllipsis, TextWrapping = TextWrapping.NoWrap, VerticalAlignment = VerticalAlignment.Top,
            Effect = new System.Windows.Media.Effects.DropShadowEffect { BlurRadius = 4, ShadowDepth = 1, Opacity = 0.8 } };
        grid.Children.Add(name);
        if (it.Kind == "video")
        {
            var badge = new Border { Background = new SolidColorBrush(Color.FromArgb(0x99, 0, 0, 0)), CornerRadius = new CornerRadius(8), Padding = new Thickness(6, 2, 6, 2),
                HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(6),
                Child = new TextBlock { Text = "▶ " + (it.Duration > 0 ? Kit.Clock(it.Duration) : ""), Foreground = Brushes.White, FontSize = 11, FontWeight = FontWeights.SemiBold } };
            grid.Children.Add(badge);
        }
        var card = new Border { CornerRadius = new CornerRadius(12), Margin = new Thickness(4), Child = grid, Cursor = System.Windows.Input.Cursors.Hand, BorderThickness = new Thickness(1) };
        card.SetResourceReference(Border.BackgroundProperty, "WS.Card");
        card.SetResourceReference(Border.BorderBrushProperty, "WS.CardBorder");
        grid.Clip = null;
        card.Loaded += (_, _) => card.Clip = new RectangleGeometry(new Rect(0, 0, card.ActualWidth, card.ActualHeight), 12, 12);
        card.SizeChanged += (_, e) => card.Clip = new RectangleGeometry(new Rect(0, 0, e.NewSize.Width, e.NewSize.Height), 12, 12);
        card.ToolTip = $"{it.Name}\n{Kit.Size(it.Size)}" + (it.Width > 0 ? $" · {it.Width}×{it.Height}" : "");
        card.MouseLeftButtonUp += (_, _) => Open(index);
        var peer = _peer;
        int seq = _seq;
        Task.Run(async () =>
        {
            await ThumbGate.WaitAsync();
            try
            {
                if (seq != _seq) return;
                byte[]? jpg = peer == null ? AppHost.Library?.Thumbnail(it.Id) : await AppHost.Node!.RemoteThumbnailAsync(peer, it.Id);
                if (jpg == null) return;
                var bmp = new BitmapImage();
                bmp.BeginInit();
                bmp.CacheOption = BitmapCacheOption.OnLoad;
                bmp.DecodePixelWidth = 320;
                bmp.StreamSource = new MemoryStream(jpg);
                bmp.EndInit();
                bmp.Freeze();
                AppHost.Ui(() => { img.Source = bmp; placeholder.Visibility = Visibility.Collapsed; });
            }
            catch { }
            finally { ThumbGate.Release(); }
        });
        return card;
    }

    void Open(int index)
    {
        var it = _items[index];
        if (it.Kind == "video") new VideoPlayerWindow(_peer, it).Show();
        else new ImageViewerWindow(_peer, _items.Where(i => i.Kind == "image").ToList(), it).Show();
    }
}

/// <summary>Acceso a originales remotos: streaming a disco por bloques de 64 KB (nunca el archivo entero en RAM).</summary>
public static class MediaFetch
{
    static readonly HttpClient Http = new(new SocketsHttpHandler { UseProxy = false, ConnectTimeout = TimeSpan.FromSeconds(8) }) { Timeout = Timeout.InfiniteTimeSpan };

    public static string CacheDir => Path.Combine(Path.GetTempPath(), "WiFiShare", "media");

    /// <summary>Ruta local con el original (caché temporal), para ver imágenes remotas.</summary>
    public static async Task<string> ToCacheAsync(string peer, MediaItem it, IProgress<double>? p = null)
    {
        Directory.CreateDirectory(CacheDir);
        var name = Codec.Hex(WsCrypto.Sha256(Codec.Utf8(peer + "/" + it.Id)), 0, 10) + "-" + FileUtil.SanitizeName(it.Name);
        var f = Path.Combine(CacheDir, name);
        if (File.Exists(f) && new FileInfo(f).Length == it.Size) return f;
        Trim();
        await DownloadAsync(peer, it, f + ".part", p);
        File.Move(f + ".part", f, true);
        return f;
    }

    /// <summary>Guarda el original en la carpeta de recibidos (organizada por tipo) sin pérdida de calidad.</summary>
    public static async Task<string> SaveAsync(string peer, MediaItem it, IProgress<double>? p = null)
    {
        var s = AppHost.Settings;
        var dir = s.Organize ? Path.Combine(s.ReceiveFolder, FileUtil.Category(it.Name, it.Mime)) : s.ReceiveFolder;
        Directory.CreateDirectory(dir);
        var dst = FileUtil.UniqueFile(dir, FileUtil.SanitizeName(it.Name));
        var cached = Path.Combine(CacheDir, Codec.Hex(WsCrypto.Sha256(Codec.Utf8(peer + "/" + it.Id)), 0, 10) + "-" + FileUtil.SanitizeName(it.Name));
        if (File.Exists(cached) && new FileInfo(cached).Length == it.Size) File.Copy(cached, dst + ".part", true);
        else await DownloadAsync(peer, it, dst + ".part", p);
        File.Move(dst + ".part", dst);
        return dst;
    }

    static async Task DownloadAsync(string peer, MediaItem it, string outPath, IProgress<double>? p)
    {
        var n = AppHost.Node ?? throw new InvalidOperationException("servicio no iniciado");
        try
        {
            using var resp = await Http.GetAsync(n.StreamUrl(peer, it.Id), HttpCompletionOption.ResponseHeadersRead);
            resp.EnsureSuccessStatusCode();
            await using var src = await resp.Content.ReadAsStreamAsync();
            await using var dst = new FileStream(outPath, FileMode.Create, FileAccess.Write, FileShare.None, 1 << 16);
            var buf = new byte[1 << 16];
            long done = 0;
            int r;
            while ((r = await src.ReadAsync(buf)) > 0)
            {
                await dst.WriteAsync(buf.AsMemory(0, r));
                done += r;
                p?.Report(it.Size > 0 ? done / (double)it.Size : 0);
            }
            if (it.Size > 0 && done != it.Size) throw new IOException("descarga incompleta");
        }
        catch { try { File.Delete(outPath); } catch { } throw; }
    }

    static void Trim()
    {
        try
        {
            var files = new DirectoryInfo(CacheDir).GetFiles().OrderBy(f => f.LastAccessTimeUtc).ToList();
            long total = files.Sum(f => f.Length);
            foreach (var f in files)
            {
                if (total < 400L * 1024 * 1024) break;
                total -= f.Length;
                try { f.Delete(); } catch { }
            }
        }
        catch { }
    }
}
