using System.Text.Json.Nodes;

namespace WiFiShare.Core.Library;

public sealed class MediaItem
{
    public string Id = "", Name = "", Kind = "", Mime = "";
    public long Size, MTime, Duration;
    public int Width, Height;

    public JsonObject ToJson() => new()
    {
        ["id"] = Id, ["name"] = Name, ["kind"] = Kind, ["mime"] = Mime, ["size"] = Size, ["mtime"] = MTime,
        ["duration"] = Duration, ["width"] = Width, ["height"] = Height,
    };

    public static MediaItem FromJson(JsonObject o) => new()
    {
        Id = (string?)o["id"] ?? "", Name = (string?)o["name"] ?? "", Kind = (string?)o["kind"] ?? "", Mime = (string?)o["mime"] ?? "",
        Size = (long?)o["size"] ?? 0, MTime = (long?)o["mtime"] ?? 0, Duration = (long?)o["duration"] ?? 0,
        Width = (int?)o["width"] ?? 0, Height = (int?)o["height"] ?? 0,
    };
}

public interface IMediaContent
{
    long Length { get; }
    string Mime { get; }
    string Name { get; }
    Stream OpenAt(long offset);
}

public interface ILibrary
{
    List<MediaItem> List(string kind, int offset, int limit, out int total);
    byte[]? Thumbnail(string id);
    IMediaContent? Open(string id);
}

/// <summary>
/// Biblioteca basada en carpetas compartidas. Los id son hashes de la ruta (no se expone la ruta).
/// Las miniaturas y metadatos (duración/resolución) los aporta la plataforma mediante delegados.
/// </summary>
public class FolderLibrary : ILibrary
{
    private List<string> _roots;
    private readonly Dictionary<string, string> _index = new();
    private long _indexedAt;
    private readonly object _lock = new();
    public Func<string, byte[]?>? ThumbnailProvider;
    public Action<string, MediaItem>? MetadataProvider;
    private readonly Dictionary<string, MediaItem> _metaCache = new();

    public FolderLibrary(IEnumerable<string> roots) => _roots = roots.ToList();

    public void SetRoots(IEnumerable<string> roots) { lock (_lock) { _roots = roots.ToList(); _indexedAt = 0; } }

    public static string? KindOf(string name)
    {
        var m = FileUtil.GuessMime(name);
        return m.StartsWith("video/") ? "video" : m.StartsWith("image/") ? "image" : null;
    }

    private void Reindex()
    {
        if (Environment.TickCount64 - _indexedAt < 15000 && _indexedAt != 0) return;
        _index.Clear();
        foreach (var r in _roots) Walk(r, 0);
        _indexedAt = Environment.TickCount64;
    }

    private void Walk(string path, int depth)
    {
        if (depth > 8 || _index.Count > 50000) return;
        try
        {
            if (Directory.Exists(path))
            {
                if (Path.GetFileName(path).StartsWith('.')) return;
                foreach (var e in Directory.EnumerateFileSystemEntries(path)) Walk(e, depth + 1);
            }
            else if (File.Exists(path) && KindOf(path) != null)
                _index[Codec.Hex(WsCrypto.Sha256(Codec.Utf8(Path.GetFullPath(path))), 0, 12)] = path;
        }
        catch (UnauthorizedAccessException) { }
        catch (IOException) { }
    }

    public List<MediaItem> List(string kind, int offset, int limit, out int total)
    {
        List<MediaItem> all;
        lock (_lock)
        {
            Reindex();
            all = new List<MediaItem>();
            foreach (var (id, path) in _index)
            {
                var k = KindOf(path)!;
                if (kind != "all" && kind != k) continue;
                var fi = new FileInfo(path);
                if (!fi.Exists) continue;
                var item = new MediaItem
                {
                    Id = id, Name = fi.Name, Kind = k, Mime = FileUtil.GuessMime(fi.Name), Size = fi.Length,
                    MTime = new DateTimeOffset(fi.LastWriteTimeUtc).ToUnixTimeMilliseconds(),
                };
                var key = id + ":" + item.Size + ":" + item.MTime;
                if (_metaCache.TryGetValue(key, out var cached)) { item.Duration = cached.Duration; item.Width = cached.Width; item.Height = cached.Height; }
                all.Add(item);
            }
        }
        all.Sort((a, b) => b.MTime.CompareTo(a.MTime));
        total = all.Count;
        var page = all.Skip(offset).Take(limit).ToList();
        if (MetadataProvider != null)
            foreach (var it in page.Where(i => i.Duration == 0 && i.Width == 0))
            {
                string? path; lock (_lock) _index.TryGetValue(it.Id, out path);
                if (path == null) continue;
                try { MetadataProvider(path, it); } catch { }
                lock (_lock) _metaCache[it.Id + ":" + it.Size + ":" + it.MTime] = it;
            }
        return page;
    }

    protected string? Resolve(string id) { lock (_lock) { Reindex(); return _index.GetValueOrDefault(id); } }

    public byte[]? Thumbnail(string id)
    {
        var p = Resolve(id);
        return p == null || ThumbnailProvider == null ? null : ThumbnailProvider(p);
    }

    public IMediaContent? Open(string id)
    {
        var p = Resolve(id);
        return p == null || !File.Exists(p) ? null : new FileContent(p);
    }

    private sealed class FileContent : IMediaContent
    {
        private readonly string _p;
        public FileContent(string p) => _p = p;
        public long Length => new FileInfo(_p).Length;
        public string Mime => FileUtil.GuessMime(_p);
        public string Name => Path.GetFileName(_p);
        public Stream OpenAt(long offset)
        {
            var fs = new FileStream(_p, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, 1 << 16);
            fs.Position = offset;
            return fs;
        }
    }
}
