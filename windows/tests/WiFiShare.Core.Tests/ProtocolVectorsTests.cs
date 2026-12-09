using System.Security.Cryptography;
using System.Text.Json.Nodes;
using WiFiShare.Core;
using Xunit;

namespace WiFiShare.Core.Tests;

/// <summary>Verifica que .NET reproduce exactamente los vectores generados por la implementación Java (Android).</summary>
public class ProtocolVectorsTests
{
    private static JsonObject V()
    {
        var dir = AppContext.BaseDirectory;
        while (dir != null && !File.Exists(Path.Combine(dir, "protocol", "test-vectors.json"))) dir = Path.GetDirectoryName(dir);
        Assert.NotNull(dir);
        return JsonNode.Parse(File.ReadAllText(Path.Combine(dir!, "protocol", "test-vectors.json")))!.AsObject();
    }

    private static string S(JsonObject v, string k) => (string)v[k]!;

    [Fact]
    public void CryptoMatchesJava()
    {
        var v = V();
        using var a = ECDiffieHellman.Create();
        a.ImportPkcs8PrivateKey(Codec.UnB64(S(v, "privA_pkcs8")), out _);
        Assert.Equal(S(v, "deviceIdA"), WsCrypto.DeviceIdOf(Codec.UnB64(S(v, "pubA"))));
        Assert.Equal(S(v, "fingerprintA"), WsCrypto.FingerprintOf(Codec.UnB64(S(v, "pubA"))));
        Assert.Equal(S(v, "pubA"), Codec.B64(a.ExportSubjectPublicKeyInfo()));
        var z = WsCrypto.EcdhZ(a, Codec.UnB64(S(v, "pubB")));
        Assert.Equal(S(v, "z"), Codec.Hex(z));
        var master = WsCrypto.MasterKey(z, S(v, "deviceIdA"), S(v, "deviceIdB"));
        Assert.Equal(S(v, "masterKey"), Codec.Hex(master));
        var auth = WsCrypto.AuthKey(master);
        Assert.Equal(S(v, "authKey"), Codec.Hex(auth));
        Assert.Equal(S(v, "sas"), WsCrypto.Sas(z, Codec.UnHex(S(v, "nonceA")), Codec.UnHex(S(v, "nonceB"))));
        Assert.Equal(S(v, "passwordProof"), WsCrypto.PasswordProof("clave segura ñ", S(v, "pubA"), S(v, "pubB")));
        var canon = Protocol.RequestCanonical("POST", "/api/v1/transfers", "1733700000000", "bm9uY2U", WsCrypto.Sha256Hex(Codec.Utf8("{}")));
        Assert.Equal(S(v, "requestSignature"), Codec.B64(WsCrypto.Hmac(auth, Codec.Utf8(canon))));
        Assert.Equal(S(v, "streamToken"), Protocol.StreamToken(auth, "v42", 1733700000000L));
        var fk = WsCrypto.FileKey(master, Codec.UnHex(S(v, "salt")), "tid-1", "f0");
        Assert.Equal(S(v, "fileKey"), Codec.Hex(fk));
        using var c = new ChunkCipher(fk, "tid-1", "f0");
        var plain = Codec.Utf8(S(v, "chunkPlain"));
        var output = new byte[plain.Length + 16];
        int n = c.Seal(7, plain, plain.Length, output);
        Assert.Equal(S(v, "chunkSealed7"), Codec.Hex(output, 0, n));
        var back = new byte[n];
        Assert.Equal(plain.Length, c.Open(7, output, n, back));
        output[3] ^= 1;
        Assert.ThrowsAny<CryptographicException>(() => c.Open(7, output, n, back));
    }

    [Fact]
    public void Sanitize()
    {
        Assert.Equal(new[] { "a", "b.txt" }, FileUtil.SanitizeRelPath("../a/./b.txt"));
        Assert.Equal(new[] { "x", "_CON.txt" }, FileUtil.SanitizeRelPath("/x\\CON.txt"));
        Assert.Equal(new[] { "c_d" }, FileUtil.SanitizeRelPath("c:d"));
    }

    [Fact]
    public void LocalAddresses()
    {
        Assert.True(Protocol.IsLocalAddress(System.Net.IPAddress.Parse("192.168.137.1")));
        Assert.True(Protocol.IsLocalAddress(System.Net.IPAddress.Parse("10.0.0.5")));
        Assert.False(Protocol.IsLocalAddress(System.Net.IPAddress.Parse("8.8.8.8")));
    }
}
