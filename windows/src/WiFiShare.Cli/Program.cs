using WiFiShare.Core;
using WiFiShare.Core.Library;
using WiFiShare.Core.Pairing;
using WiFiShare.Core.Transfer;

// Mismos comandos que la CLI Java (android/cli): serve, pair, peers, send, cancel-test, library, fetch, discover.
var opts = new Dictionary<string, string>();
var pos = new List<string>();
for (int i = 0; i < args.Length; i++)
{
    if (args[i].StartsWith("--"))
    {
        var k = args[i][2..];
        bool flag = i + 1 >= args.Length || args[i + 1].StartsWith("--");
        opts[k] = flag ? "true" : args[++i];
    }
    else pos.Add(args[i]);
}
string Opt(string k, string def) => opts.TryGetValue(k, out var v) ? v : def;
if (pos.Count == 0) { Console.Error.WriteLine("uso: wifishare-cli <serve|pair|peers|send|library|fetch|discover> ..."); return 2; }
Log.Debug = opts.ContainsKey("verbose");
var cmd = pos[0]; pos.RemoveAt(0);

WiFiShareNode MakeNode(bool autoAccept)
{
    var data = Opt("data", "./wsdata");
    var recv = Opt("recv", Path.Combine(data, "received"));
    var cfg = new NodeConfig
    {
        DeviceName = Opt("name", ".NET-CLI"), Platform = Opt("platform", "windows"),
        Model = ".NET " + Environment.Version, AutoAcceptPaired = autoAccept,
        PreferredPort = int.Parse(Opt("port", Protocol.HttpPort.ToString())),
        DiscoveryPort = int.Parse(Opt("udp", Protocol.DiscoveryPort.ToString())),
        ChunkSize = int.Parse(Opt("chunk", Protocol.DefaultChunk.ToString())),
        Password = opts.GetValueOrDefault("password"),
    };
    var roots = opts.TryGetValue("share", out var sh) ? sh.Split(',') : Array.Empty<string>();
    return new WiFiShareNode(data, cfg, new CliStorage(recv), new FolderLibrary(roots));
}

Peer PeerArg(WiFiShareNode n, string id)
{
    if (id == "first") return n.Peers.All().LastOrDefault() ?? throw new InvalidOperationException("no hay dispositivos vinculados");
    return n.Peers.Get(id) ?? throw new InvalidOperationException("dispositivo no vinculado: " + id);
}

if (cmd == "serve")
{
    var n = MakeNode(opts.ContainsKey("auto-accept"));
    bool acceptPair = opts.ContainsKey("accept-pairing");
    n.PairingChanged += s =>
    {
        Console.WriteLine($"PAIRING {s.State} {s.PeerName} sas={s.Sas}{(s.Error != null ? " " + s.Error : "")}");
        if (s.Incoming && s.State == PairingState.Pending && acceptPair) n.Pairing.Respond(s.Id, true);
    };
    n.Paired += p => Console.WriteLine($"PAIRED {p.DeviceId} {p.Name}");
    n.IncomingOffer += t => Console.WriteLine($"OFFER {t.Id} {t.Files.Count} archivos {t.TotalBytes} B");
    n.TransferFinished += t =>
    {
        Console.WriteLine($"FINISHED {t.Id} {t.State} {t.FilesDone}/{t.Files.Count} {t.DurationMs}ms{(t.Error != null ? " " + t.Error : "")}");
        foreach (var f in t.Files) Console.WriteLine($"  {f.State} {f.RelPath} -> {f.SavedPath}");
    };
    n.Start();
    Console.WriteLine($"READY {n.Identity.DeviceId} port={n.Port} fp={n.Identity.Fingerprint}");
    if (opts.ContainsKey("print-qr")) Console.WriteLine("QR " + n.Pairing.QrPayload(new[] { "127.0.0.1" }, n.Pairing.NewQrToken()));
    await Task.Delay(Timeout.Infinite);
    return 0;
}

var node = MakeNode(false);
if (cmd == "peers")
{
    foreach (var p in node.Peers.All()) Console.WriteLine($"{p.DeviceId}\t{p.Name}\t{p.Platform}\t{p.Host}:{p.Port}");
    return 0;
}
node.Config.PreferredPort = int.Parse(Opt("port", "47640"));
node.Start();
try
{
    switch (cmd)
    {
        case "pair":
        {
            string host = pos[0]; int port = int.Parse(Opt("peer-port", Protocol.HttpPort.ToString()));
            string? fp = null, tk = null;
            if (opts.TryGetValue("qr", out var qr))
            {
                var q = PairingManager.ParseQr(qr);
                if (q == null) { Console.Error.WriteLine("QR inválido"); return 2; }
                fp = q["fp"]; tk = q.GetValueOrDefault("tk"); port = int.Parse(q["p"]); host = q["h"].Split(',')[0];
            }
            var done = new TaskCompletionSource();
            node.PairingChanged += s =>
            {
                Console.WriteLine($"PAIRING {s.State} sas={s.Sas}{(s.Error != null ? " " + s.Error : "")}");
                if (s.State == PairingState.Pending && !s.LocalConfirmed) node.Pairing.ConfirmOutgoing(s, true);
                if (s.Finished) done.TrySetResult();
            };
            var sess = node.Pairing.PairOutgoing(host, port, fp, tk, opts.GetValueOrDefault("peer-password"));
            await Task.WhenAny(done.Task, Task.Delay(150000));
            if (sess.State == PairingState.Paired) { Console.WriteLine($"PAIRED {sess.PeerDeviceId} {sess.PeerName}"); return 0; }
            Console.WriteLine($"FAILED {sess.State} {sess.Error}");
            return 1;
        }
        case "send":
        case "cancel-test":
        {
            bool cancelMid = cmd == "cancel-test";
            var p = PeerArg(node, pos[0]);
            var src = new List<ISendSource>();
            foreach (var path in pos.Skip(1)) FileSource.AddPath(Path.GetFullPath(path), null, src);
            var done = new TaskCompletionSource();
            long lastPrint = 0;
            node.TransferChanged += t =>
            {
                if (Environment.TickCount64 - lastPrint > 1000)
                {
                    lastPrint = Environment.TickCount64;
                    Console.WriteLine($"PROGRESS {t.State} {t.Percent}% {t.Speed / 1024} KB/s eta={t.EtaSeconds}s{(t.Error != null ? " " + t.Error : "")}");
                }
                if (cancelMid && t.Percent >= 30 && !t.State.IsFinal()) node.Transfers.Cancel(t.Id);
                if (t.State == TransferState.Interrupted) done.TrySetResult();
            };
            node.TransferFinished += _ => done.TrySetResult();
            var tr = node.SendFiles(p.DeviceId, src);
            await Task.WhenAny(done.Task, Task.Delay(TimeSpan.FromSeconds(int.Parse(Opt("timeout", "600")))));
            if (tr.State == TransferState.Interrupted && opts.TryGetValue("retry-after", out var ra))
            {
                await Task.Delay(int.Parse(ra) * 1000);
                var d2 = new TaskCompletionSource();
                node.TransferFinished += _ => d2.TrySetResult();
                Console.WriteLine("RETRY");
                node.Transfers.Retry(tr.Id);
                await Task.WhenAny(d2.Task, Task.Delay(600000));
            }
            Console.WriteLine($"RESULT {tr.State} {tr.FilesDone}/{tr.Files.Count} {tr.TotalBytes}B {tr.DurationMs}ms{(tr.Error != null ? " " + tr.Error : "")}");
            foreach (var f in tr.Files) Console.WriteLine($"  {f.State} {f.RelPath}");
            return tr.State == TransferState.Completed || (cancelMid && tr.State == TransferState.Cancelled) ? 0 : 1;
        }
        case "library":
        {
            var p = PeerArg(node, pos[0]);
            foreach (var i in await node.RemoteLibraryAsync(p.DeviceId, Opt("kind", "all")))
                Console.WriteLine($"{i.Id}\t{i.Kind}\t{i.Size}\t{i.Name}");
            return 0;
        }
        case "fetch":
        {
            var p = PeerArg(node, pos[0]);
            var url = node.StreamUrl(p.DeviceId, pos[1]);
            using var http = new HttpClient(new SocketsHttpHandler { UseProxy = false });
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            if (opts.TryGetValue("range", out var range)) req.Headers.TryAddWithoutValidation("Range", "bytes=" + range);
            using var resp = await http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead);
            Console.WriteLine($"STATUS {(int)resp.StatusCode} {resp.Content.Headers.ContentRange} len={resp.Content.Headers.ContentLength}");
            if ((int)resp.StatusCode >= 300) return 1;
            await using (var fs = File.Create(pos[2])) await resp.Content.CopyToAsync(fs);
            Console.WriteLine("SHA256 " + FileUtil.HashFile(pos[2]));
            return 0;
        }
        case "discover":
        {
            int secs = int.Parse(Opt("seconds", "6"));
            for (int i = 0; i < secs; i++) { node.Scan(); await Task.Delay(1000); }
            foreach (var d in node.Discovered()) Console.WriteLine($"{d.DeviceId}\t{d.Name}\t{d.Platform}\t{d.Host}:{d.Port}");
            return 0;
        }
    }
}
finally { node.Stop(); }
Console.Error.WriteLine("comando desconocido: " + cmd);
return 2;

sealed class CliStorage : IReceiveStorage
{
    private readonly string _recv;
    public CliStorage(string recv) => _recv = recv;
    public string PartialDir => Path.Combine(_recv, ".wifishare-partial");
    public string DestinationDir(string[] relDirs, string name, string mime, string sender) => Path.Combine(new[] { _recv }.Concat(relDirs).ToArray());
    public void OnSaved(string path, string mime) { }
}
