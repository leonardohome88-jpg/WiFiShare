using System.Text.Json.Nodes;

namespace WiFiShare.Core;

public sealed class Peer
{
    public string DeviceId = "", Name = "", Platform = "", Model = "", PubKey = "";
    public string? Host;
    public int Port = Protocol.HttpPort;
    public long PairedAt, LastSeen;
    internal byte[] MasterKey = Array.Empty<byte>();
    internal byte[] AuthKey = Array.Empty<byte>();
    public bool Online => Protocol.NowMs() - LastSeen < 30000;
    public override string ToString() => Name;
}

public sealed class BlockedDevice
{
    public string DeviceId = "", Name = "";
    public long Since;
}

/// <summary>Dispositivos vinculados y bloqueados (JSON en %AppData%\WiFiShare).</summary>
public sealed class PeerStore
{
    private readonly string _file;
    private readonly Dictionary<string, Peer> _peers = new();
    private readonly Dictionary<string, BlockedDevice> _blocked = new();
    private readonly object _lock = new();
    /// <summary>Protección opcional de las claves de vínculo en disco.</summary>
    public static Func<byte[], byte[]>? Protect, Unprotect;

    public PeerStore(string file) { _file = file; Load(); }

    private void Load()
    {
        if (!File.Exists(_file)) return;
        try
        {
            var root = JsonNode.Parse(File.ReadAllText(_file))!.AsObject();
            bool prot = (bool?)root["protected"] == true;
            foreach (var n in root["peers"]?.AsArray() ?? new JsonArray())
            {
                var o = n!.AsObject();
                var mk = Codec.UnB64((string)o["masterKey"]!);
                if (prot && Unprotect != null) mk = Unprotect(mk);
                var p = new Peer
                {
                    DeviceId = (string)o["deviceId"]!, Name = (string?)o["name"] ?? "", Platform = (string?)o["platform"] ?? "",
                    Model = (string?)o["model"] ?? "", PubKey = (string?)o["pubKey"] ?? "",
                    Host = string.IsNullOrEmpty((string?)o["host"]) ? null : (string?)o["host"],
                    Port = (int?)o["port"] ?? Protocol.HttpPort, PairedAt = (long?)o["pairedAt"] ?? 0,
                    LastSeen = (long?)o["lastSeen"] ?? 0, MasterKey = mk, AuthKey = WsCrypto.AuthKey(mk),
                };
                _peers[p.DeviceId] = p;
            }
            foreach (var n in root["blocked"]?.AsArray() ?? new JsonArray())
            {
                var b = new BlockedDevice { DeviceId = (string)n!["deviceId"]!, Name = (string?)n["name"] ?? "", Since = (long?)n["since"] ?? 0 };
                _blocked[b.DeviceId] = b;
            }
        }
        catch (Exception e) { Log.W("PeerStore", "no se pudo leer: " + e.Message); }
    }

    private void Save()
    {
        try
        {
            bool prot = Protect != null;
            var arr = new JsonArray();
            foreach (var p in _peers.Values)
                arr.Add(new JsonObject
                {
                    ["deviceId"] = p.DeviceId, ["name"] = p.Name, ["platform"] = p.Platform, ["model"] = p.Model,
                    ["pubKey"] = p.PubKey, ["host"] = p.Host ?? "", ["port"] = p.Port, ["pairedAt"] = p.PairedAt,
                    ["lastSeen"] = p.LastSeen, ["masterKey"] = Codec.B64(prot ? Protect!(p.MasterKey) : p.MasterKey),
                });
            var bl = new JsonArray();
            foreach (var b in _blocked.Values) bl.Add(new JsonObject { ["deviceId"] = b.DeviceId, ["name"] = b.Name, ["since"] = b.Since });
            FileUtil.WriteTextAtomic(_file, new JsonObject { ["protected"] = prot, ["peers"] = arr, ["blocked"] = bl }.ToJsonString());
        }
        catch (Exception e) { Log.W("PeerStore", "no se pudo guardar: " + e.Message); }
    }

    public Peer? Get(string? id) { if (id == null) return null; lock (_lock) return _peers.GetValueOrDefault(id); }
    public List<Peer> All() { lock (_lock) return _peers.Values.ToList(); }
    public bool IsBlocked(string id) { lock (_lock) return _blocked.ContainsKey(id); }
    public List<BlockedDevice> Blocked() { lock (_lock) return _blocked.Values.ToList(); }

    public Peer Add(string id, string name, string platform, string model, string pubKey, byte[] master, string? host, int port)
    {
        lock (_lock)
        {
            var p = new Peer
            {
                DeviceId = id, Name = name, Platform = platform, Model = model, PubKey = pubKey, MasterKey = master,
                AuthKey = WsCrypto.AuthKey(master), Host = host, Port = port, PairedAt = Protocol.NowMs(), LastSeen = Protocol.NowMs(),
            };
            _peers[id] = p;
            Save();
            return p;
        }
    }

    public void Remove(string id) { lock (_lock) if (_peers.Remove(id)) Save(); }

    public void Rename(string id, string name) { lock (_lock) if (_peers.TryGetValue(id, out var p)) { p.Name = name; Save(); } }

    public void Block(string id, string name)
    {
        lock (_lock) { _peers.Remove(id); _blocked[id] = new BlockedDevice { DeviceId = id, Name = name, Since = Protocol.NowMs() }; Save(); }
    }

    public void Unblock(string id) { lock (_lock) if (_blocked.Remove(id)) Save(); }

    public void Touch(string id, string host, int port, string? name)
    {
        lock (_lock)
        {
            if (!_peers.TryGetValue(id, out var p)) return;
            bool changed = p.Host != host || p.Port != port || (!string.IsNullOrEmpty(name) && name != p.Name);
            p.Host = host; p.Port = port;
            if (!string.IsNullOrEmpty(name)) p.Name = name;
            long now = Protocol.NowMs();
            bool stale = now - p.LastSeen > 60000;
            p.LastSeen = now;
            if (changed || stale) Save();
        }
    }
}

public static class Log
{
    public static Action<char, string, string> Sink = (l, t, m) => Console.Error.WriteLine($"{l}/{t}: {m}");
    public static bool Debug;
    public static void D(string t, string m) { if (Debug) Sink('D', t, m); }
    public static void I(string t, string m) => Sink('I', t, m);
    public static void W(string t, string m) => Sink('W', t, m);
    public static void E(string t, string m, Exception? e = null) => Sink('E', t, m + (e == null ? "" : ": " + e.Message));
}
