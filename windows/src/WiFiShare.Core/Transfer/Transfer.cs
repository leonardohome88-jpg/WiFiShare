namespace WiFiShare.Core.Transfer;

public enum TransferState { WaitingAccept, AskingUser, Running, Retrying, Interrupted, Completed, Failed, Rejected, Cancelled }
public enum FileState { Waiting, Running, Uploaded, Verified, Duplicate, Failed }

public static class TransferStateExt
{
    public static bool IsFinal(this TransferState s) =>
        s is TransferState.Completed or TransferState.Failed or TransferState.Rejected or TransferState.Cancelled;

    public static string Label(this TransferState s) => s switch
    {
        TransferState.WaitingAccept => "Esperando aceptación",
        TransferState.AskingUser => "Pendiente de tu respuesta",
        TransferState.Running => "En curso",
        TransferState.Retrying => "Reconectando",
        TransferState.Interrupted => "Interrumpida",
        TransferState.Completed => "Completada",
        TransferState.Failed => "Error",
        TransferState.Rejected => "Rechazada",
        TransferState.Cancelled => "Cancelada",
        _ => s.ToString(),
    };
}

/// <summary>Origen de un archivo a enviar.</summary>
public interface ISendSource
{
    string Name { get; }
    string RelPath { get; }
    long Size { get; }
    string Mime { get; }
    long MTime { get; }
    Stream Open();
}

public sealed class FileSource : ISendSource
{
    private readonly FileInfo _f;
    public FileSource(string path, string? relPath = null) { _f = new FileInfo(path); RelPath = relPath ?? _f.Name; }
    public string Name => _f.Name;
    public string RelPath { get; }
    public long Size => _f.Length;
    public string Mime => FileUtil.GuessMime(_f.Name);
    public long MTime => new DateTimeOffset(_f.LastWriteTimeUtc).ToUnixTimeMilliseconds();
    public Stream Open() => new FileStream(_f.FullName, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, 1 << 16, FileOptions.SequentialScan);

    /// <summary>Expande carpetas recursivamente manteniendo la estructura relativa.</summary>
    public static void AddPath(string path, string? prefix, List<ISendSource> output)
    {
        var name = Path.GetFileName(path.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar));
        var rel = prefix == null ? name : prefix + "/" + name;
        if (Directory.Exists(path))
        {
            IEnumerable<string> entries;
            try { entries = Directory.EnumerateFileSystemEntries(path).OrderBy(x => x, StringComparer.Ordinal).ToList(); }
            catch (UnauthorizedAccessException) { return; }
            foreach (var e in entries)
            {
                var attr = File.GetAttributes(e);
                if ((attr & (FileAttributes.Hidden | FileAttributes.System)) == (FileAttributes.Hidden | FileAttributes.System)) continue;
                AddPath(e, rel, output);
            }
        }
        else if (File.Exists(path)) output.Add(new FileSource(path, rel));
    }
}

public sealed class FileEntry
{
    public string FileId = "", Name = "", RelPath = "", Mime = "";
    public long Size, MTime;
    public long Done;
    public volatile FileState State = FileState.Waiting;
    public string? SavedPath, Error;
    internal ISendSource? Source;
    internal string? PartPath;
    internal string? UploadedHash;
    internal bool Busy;
    public bool Finished => State is FileState.Verified or FileState.Duplicate;
}

/// <summary>Transferencia tal como la ve la interfaz.</summary>
public sealed class Transfer
{
    public string Id { get; }
    public bool Outgoing { get; }
    public string PeerId { get; }
    public string PeerName { get; set; }
    public List<FileEntry> Files { get; } = new();
    public long TotalBytes { get; internal set; }
    public volatile TransferState State;
    public string? Error { get; internal set; }
    public string? CurrentFile { get; internal set; }
    public long CreatedAt { get; } = Protocol.NowMs();
    public long StartedAt { get; internal set; }
    public long FinishedAt { get; internal set; }
    internal readonly SpeedMeter Meter = new();
    internal volatile bool CancelRequested;
    internal long LastActivity = Protocol.NowMs();
    internal int ChunkSize;
    internal CancellationTokenSource Cts = new();

    internal Transfer(string id, bool outgoing, string peerId, string peerName)
    { Id = id; Outgoing = outgoing; PeerId = peerId; PeerName = peerName; }

    public long DoneBytes { get { lock (Files) return Files.Sum(f => f.Finished ? f.Size : Interlocked.Read(ref f.Done)); } }
    public int Percent => TotalBytes <= 0 ? (State == TransferState.Completed ? 100 : 0) : (int)Math.Min(100, DoneBytes * 100 / TotalBytes);
    public long Speed => State == TransferState.Running ? Meter.BytesPerSecond() : 0;
    public long EtaSeconds { get { var s = Speed; return s <= 0 ? -1 : (TotalBytes - DoneBytes) / s; } }
    public long DurationMs => StartedAt == 0 ? 0 : (FinishedAt > 0 ? FinishedAt : Protocol.NowMs()) - StartedAt;
    public int FilesDone { get { lock (Files) return Files.Count(f => f.Finished); } }
    public string Title => Files.Count == 0 ? "" : Files.Count == 1 ? Files[0].Name : $"{Files[0].Name} y {Files.Count - 1} más";
}

internal sealed class SpeedMeter
{
    private readonly long[] _t = new long[64], _b = new long[64];
    private int _head, _count;

    public void Add(long n)
    {
        lock (this)
        {
            long now = Environment.TickCount64;
            int last = (_head - 1 + _t.Length) % _t.Length;
            if (_count > 0 && now - _t[last] < 100) { _b[last] += n; return; }
            _t[_head] = now; _b[_head] = n;
            _head = (_head + 1) % _t.Length;
            if (_count < _t.Length) _count++;
        }
    }

    public long BytesPerSecond()
    {
        lock (this)
        {
            long now = Environment.TickCount64, sum = 0, oldest = now;
            for (int i = 0; i < _count; i++)
            {
                int idx = (_head - 1 - i + _t.Length) % _t.Length;
                if (now - _t[idx] > 3000) break;
                sum += _b[idx]; oldest = _t[idx];
            }
            return sum * 1000 / Math.Max(now - oldest, 500);
        }
    }
}

/// <summary>Dónde guarda la plataforma lo recibido.</summary>
public interface IReceiveStorage
{
    string PartialDir { get; }
    string DestinationDir(string[] relDirs, string name, string mime, string senderName);
    void OnSaved(string path, string mime);
}
