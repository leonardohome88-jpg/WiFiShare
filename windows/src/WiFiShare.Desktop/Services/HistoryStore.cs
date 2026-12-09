using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;
using WiFiShare.Core;
using WiFiShare.Core.Transfer;

namespace WiFiShare.Desktop.Services;

public sealed class HistoryFile
{
    public string RelPath { get; set; } = "";
    public long Size { get; set; }
    public string State { get; set; } = "";
    public string? SavedPath { get; set; }
}

public sealed class HistoryEntry
{
    public string Id { get; set; } = "";
    public bool Incoming { get; set; }
    public string PeerId { get; set; } = "";
    public string PeerName { get; set; } = "";
    public string Title { get; set; } = "";
    public int FileCount { get; set; }
    public long TotalBytes { get; set; }
    public string State { get; set; } = "";
    public long StartedAt { get; set; }
    public long FinishedAt { get; set; }
    public long DurationMs { get; set; }
    public string? Error { get; set; }
    public List<HistoryFile> Files { get; set; } = new();
}

/// <summary>Historial de transferencias (JSON local, máx. 5000 registros).</summary>
public sealed class HistoryStore
{
    private readonly string _file = Path.Combine(Settings.DataDir, "history.json");
    private readonly List<HistoryEntry> _items = new();
    private readonly object _lock = new();

    public HistoryStore()
    {
        try
        {
            if (File.Exists(_file))
                _items.AddRange(JsonSerializer.Deserialize<List<HistoryEntry>>(File.ReadAllText(_file)) ?? new());
        }
        catch (Exception e) { Log.W("History", "historial ilegible: " + e.Message); }
    }

    public void Record(Transfer t)
    {
        var e = new HistoryEntry
        {
            Id = t.Id, Incoming = !t.Outgoing, PeerId = t.PeerId, PeerName = t.PeerName, Title = t.Title,
            FileCount = t.Files.Count, TotalBytes = t.TotalBytes, State = t.State.ToString(),
            StartedAt = t.StartedAt == 0 ? t.CreatedAt : t.StartedAt,
            FinishedAt = t.FinishedAt == 0 ? Protocol.NowMs() : t.FinishedAt,
            DurationMs = t.DurationMs, Error = t.Error,
        };
        lock (t.Files)
            foreach (var f in t.Files.Take(2000))
                e.Files.Add(new HistoryFile { RelPath = f.RelPath, Size = f.Size, State = f.State.ToString(), SavedPath = f.SavedPath });
        lock (_lock)
        {
            _items.RemoveAll(x => x.Id == e.Id);
            _items.Add(e);
            if (_items.Count > 5000) _items.RemoveRange(0, _items.Count - 5000);
            Save();
        }
    }

    /// <param name="direction">all | in | out</param>
    /// <param name="state">all | Completed | Failed | Cancelled | Rejected</param>
    /// <param name="sort">date | size | name | peer</param>
    public List<HistoryEntry> Query(string search, string direction, string state, string sort, bool asc)
    {
        lock (_lock)
        {
            IEnumerable<HistoryEntry> q = _items;
            if (!string.IsNullOrWhiteSpace(search))
            {
                var s = search.Trim();
                q = q.Where(e => e.Title.Contains(s, StringComparison.CurrentCultureIgnoreCase)
                              || e.PeerName.Contains(s, StringComparison.CurrentCultureIgnoreCase)
                              || e.Files.Any(f => f.RelPath.Contains(s, StringComparison.CurrentCultureIgnoreCase)));
            }
            if (direction == "in") q = q.Where(e => e.Incoming);
            else if (direction == "out") q = q.Where(e => !e.Incoming);
            if (state != "all") q = q.Where(e => e.State == state);
            Func<HistoryEntry, object> key = sort switch
            {
                "size" => e => e.TotalBytes,
                "name" => e => e.Title.ToLowerInvariant(),
                "peer" => e => e.PeerName.ToLowerInvariant(),
                _ => e => e.FinishedAt,
            };
            return (asc ? q.OrderBy(key) : q.OrderByDescending(key)).ToList();
        }
    }

    public (long received, long sent) Totals()
    {
        lock (_lock)
            return (_items.Where(e => e.Incoming && e.State == "Completed").Sum(e => e.TotalBytes),
                    _items.Where(e => !e.Incoming && e.State == "Completed").Sum(e => e.TotalBytes));
    }

    public void Delete(string id) { lock (_lock) { _items.RemoveAll(e => e.Id == id); Save(); } }

    public void Clear() { lock (_lock) { _items.Clear(); Save(); } }

    private void Save()
    {
        try
        {
            Directory.CreateDirectory(Settings.DataDir);
            FileUtil.WriteTextAtomic(_file, JsonSerializer.Serialize(_items));
        }
        catch (Exception e) { Log.W("History", "no se pudo guardar: " + e.Message); }
    }
}
