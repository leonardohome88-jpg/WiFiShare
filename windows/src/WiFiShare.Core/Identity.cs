using System.Security.Cryptography;
using System.Text.Json.Nodes;

namespace WiFiShare.Core;

/// <summary>Identidad persistente del dispositivo (EC P-256).</summary>
public sealed class Identity
{
    public string DeviceId { get; }
    public string PubKeyB64 { get; }
    public byte[] Spki { get; }
    public string Fingerprint { get; }
    private readonly ECDiffieHellman _key;

    /// <summary>Protección opcional de la clave privada en reposo (DPAPI en Windows).</summary>
    public static Func<byte[], byte[]>? Protect;
    public static Func<byte[], byte[]>? Unprotect;

    private Identity(ECDiffieHellman key)
    {
        _key = key;
        Spki = key.ExportSubjectPublicKeyInfo();
        PubKeyB64 = Codec.B64(Spki);
        DeviceId = WsCrypto.DeviceIdOf(Spki);
        Fingerprint = WsCrypto.FingerprintOf(Spki);
    }

    public static Identity LoadOrCreate(string path)
    {
        if (File.Exists(path))
        {
            var o = JsonNode.Parse(File.ReadAllText(path))!.AsObject();
            var priv = Codec.UnB64((string)o["priv"]!);
            if ((bool?)o["protected"] == true)
            {
                if (Unprotect == null) throw new InvalidOperationException("clave protegida sin desprotector");
                priv = Unprotect(priv);
            }
            var k = ECDiffieHellman.Create();
            k.ImportPkcs8PrivateKey(priv, out _);
            return new Identity(k);
        }
        var key = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        var pk = key.ExportPkcs8PrivateKey();
        bool prot = Protect != null;
        var json = new JsonObject
        {
            ["pub"] = Codec.B64(key.ExportSubjectPublicKeyInfo()),
            ["priv"] = Codec.B64(prot ? Protect!(pk) : pk),
            ["protected"] = prot,
        };
        FileUtil.WriteTextAtomic(path, json.ToJsonString());
        return new Identity(key);
    }

    public byte[] EcdhZ(string theirPubB64) => WsCrypto.EcdhZ(_key, Codec.UnB64(theirPubB64));
}
