using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;

namespace WiFiShare.Core.Discovery;

public sealed class DiscoveredDevice
{
    public string DeviceId = "", Name = "", Platform = "", Fingerprint = "", Host = "";
    public int Port;
    public long LastSeen;
    public override string ToString() => $"{Name} ({Platform}) {Host}:{Port}";
}

/// <summary>Descubrimiento UDP multicast + broadcast (PROTOCOL.md §3).</summary>
public sealed class DiscoveryService
{
    private readonly Func<JsonObject> _self;
    private readonly string _selfId;
    private readonly int _port;
    private readonly Dictionary<string, DiscoveredDevice> _devices = new();
    private Socket? _sock;
    private volatile bool _running;
    public event Action? DevicesChanged;

    public DiscoveryService(string selfId, Func<JsonObject> selfInfo, int port = Protocol.DiscoveryPort)
    {
        _selfId = selfId; _self = selfInfo; _port = port;
    }

    public void Start()
    {
        if (_running) return;
        var s = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
        s.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        s.EnableBroadcast = true;
        s.Bind(new IPEndPoint(IPAddress.Any, _port));
        s.SetSocketOption(SocketOptionLevel.IP, SocketOptionName.MulticastTimeToLive, 4);
        _sock = s;
        JoinGroups();
        _running = true;
        new Thread(ReceiveLoop) { IsBackground = true, Name = "ws-disc-rx" }.Start();
        new Thread(AnnounceLoop) { IsBackground = true, Name = "ws-disc-tx" }.Start();
    }

    public void Stop()
    {
        _running = false;
        try { _sock?.Close(); } catch { }
    }

    public void Scan() => Send("query", null);

    public List<DiscoveredDevice> Devices()
    {
        lock (_devices) { Prune(); return _devices.Values.ToList(); }
    }

    private void Prune()
    {
        long now = Protocol.NowMs();
        foreach (var id in _devices.Values.Where(d => now - d.LastSeen > Protocol.DeviceTimeoutMs).Select(d => d.DeviceId).ToList())
            _devices.Remove(id);
    }

    private readonly HashSet<string> _joined = new();

    private void JoinGroups()
    {
        var group = IPAddress.Parse(Protocol.MulticastGroup);
        foreach (var (addr, _) in LocalIPv4WithMask())
        {
            if (_joined.Contains(addr.ToString())) continue;
            try
            {
                _sock!.SetSocketOption(SocketOptionLevel.IP, SocketOptionName.AddMembership, new MulticastOption(group, addr));
                _joined.Add(addr.ToString());
            }
            catch { }
        }
    }

    private void Send(string type, IPEndPoint? unicast)
    {
        var s = _sock;
        if (s == null) return;
        var msg = _self();
        msg["wsp"] = 1; msg["t"] = type;
        var data = Encoding.UTF8.GetBytes(msg.ToJsonString());
        var targets = new HashSet<IPEndPoint>();
        if (unicast != null) targets.Add(unicast);
        else
        {
            targets.Add(new IPEndPoint(IPAddress.Parse(Protocol.MulticastGroup), _port));
            targets.Add(new IPEndPoint(IPAddress.Broadcast, _port));
            foreach (var (a, m) in LocalIPv4WithMask())
            {
                var ab = a.GetAddressBytes(); var mb = m.GetAddressBytes(); var bc = new byte[4];
                for (int i = 0; i < 4; i++) bc[i] = (byte)(ab[i] | ~mb[i]);
                targets.Add(new IPEndPoint(new IPAddress(bc), _port));
            }
        }
        foreach (var t in targets)
        {
            try { s.SendTo(data, t); } catch (Exception e) { Log.D("Discovery", $"envío a {t}: {e.Message}"); }
        }
    }

    private void AnnounceLoop()
    {
        int i = 0;
        while (_running)
        {
            if (i % 6 == 0) JoinGroups();
            Send(i == 0 ? "query" : "hello", null);
            i++;
            bool changed;
            lock (_devices) { int before = _devices.Count; Prune(); changed = before != _devices.Count; }
            if (changed) DevicesChanged?.Invoke();
            Thread.Sleep(5000);
        }
    }

    private void ReceiveLoop()
    {
        var buf = new byte[2048];
        while (_running)
        {
            try
            {
                EndPoint ep = new IPEndPoint(IPAddress.Any, 0);
                int n = _sock!.ReceiveFrom(buf, ref ep);
                var from = (IPEndPoint)ep;
                if (!Protocol.IsLocalAddress(from.Address)) continue;
                var o = JsonNode.Parse(Encoding.UTF8.GetString(buf, 0, n))?.AsObject();
                if (o == null || (int?)o["wsp"] != 1) continue;
                var id = (string?)o["id"] ?? "";
                if (id.Length != 32 || id == _selfId) continue;
                var d = new DiscoveredDevice
                {
                    DeviceId = id, Name = (string?)o["name"] ?? "Dispositivo", Platform = (string?)o["platform"] ?? "?",
                    Port = (int?)o["port"] ?? Protocol.HttpPort, Fingerprint = (string?)o["fp"] ?? "",
                    Host = from.Address.ToString(), LastSeen = Protocol.NowMs(),
                };
                bool isNew;
                lock (_devices)
                {
                    _devices.TryGetValue(id, out var old);
                    _devices[id] = d;
                    isNew = old == null || old.Host != d.Host || old.Name != d.Name || old.Port != d.Port;
                }
                if ((string?)o["t"] == "query") Send("hello", from);
                if (isNew) DevicesChanged?.Invoke();
            }
            catch (Exception e) { if (!_running) return; Log.D("Discovery", "datagrama ignorado: " + e.Message); }
        }
    }

    /// <summary>IPv4 locales activas con su máscara (Wi-Fi, Ethernet, hotspot 192.168.137.1…).</summary>
    public static List<(IPAddress addr, IPAddress mask)> LocalIPv4WithMask()
    {
        var list = new List<(IPAddress, IPAddress)>();
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    if (IPAddress.IsLoopback(ua.Address)) continue;
                    list.Add((ua.Address, ua.IPv4Mask ?? IPAddress.Parse("255.255.255.0")));
                }
            }
        }
        catch { }
        return list;
    }

    public static List<string> LocalAddresses() => LocalIPv4WithMask().Select(x => x.addr.ToString()).ToList();
}
