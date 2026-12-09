using System.Net;
using System.Security.Cryptography;
using System.Text;

namespace WiFiShare.Core;

/// <summary>Constantes y utilidades del protocolo WSP/1 (docs/PROTOCOL.md).</summary>
public static class Protocol
{
    public const string Name = "wsp/1";
    public const int HttpPort = 47620;
    public const int DiscoveryPort = 47619;
    public const string MulticastGroup = "239.255.71.71";
    public const int DefaultChunk = 256 * 1024;
    public const int LowRamChunk = 64 * 1024;
    public const int MinChunk = 16 * 1024;
    public const int MaxChunk = 4 * 1024 * 1024;
    public const int GcmTag = 16;
    public const long ClockSkewMs = 10 * 60 * 1000L;
    public const long PairingTtlMs = 120 * 1000L;
    public const long QrTokenTtlMs = 5 * 60 * 1000L;
    public const long StreamTokenMaxMs = 12 * 60 * 60 * 1000L;
    public const long DeviceTimeoutMs = 16000;
    public const int MaxJson = 4 * 1024 * 1024;
    public const int SocketTimeoutMs = 30000;
    public const int MaxRetries = 5;

    public const string HDevice = "X-WS-Device", HTime = "X-WS-Time", HNonce = "X-WS-Nonce",
        HSig = "X-WS-Signature", HSalt = "X-WS-Salt", HChunk = "X-WS-Chunk";

    public static string RequestCanonical(string method, string pathAndQuery, string time, string nonce, string bodyHash)
        => $"WS1-REQ\n{method}\n{pathAndQuery}\n{time}\n{nonce}\n{bodyHash}";

    public static string ResponseCanonical(string reqNonce, int status, string bodyHash)
        => $"WS1-RES\n{reqNonce}\n{status}\n{bodyHash}";

    public static string StreamToken(byte[] authKey, string itemId, long expiry)
        => Codec.B64Url(WsCrypto.Hmac(authKey, Encoding.UTF8.GetBytes($"WS1-STREAM\n{itemId}\n{expiry}")));

    public static long NowMs() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    private static HashSet<IPAddress> _own = new();
    private static long _ownAt;

    /// <summary>true si la dirección pertenece a una interfaz de este mismo equipo.</summary>
    public static bool IsOwnAddress(IPAddress a)
    {
        if (Environment.TickCount64 - _ownAt > 10000 || _ownAt == 0)
        {
            var set = new HashSet<IPAddress>();
            try
            {
                foreach (var ni in System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces())
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses) set.Add(ua.Address);
            }
            catch { }
            _own = set; _ownAt = Environment.TickCount64;
        }
        return _own.Contains(a);
    }

    /// <summary>Solo redes locales: privadas, enlace local, loopback, CGNAT (algunos hotspots) o del propio equipo.</summary>
    public static bool IsLocalAddress(IPAddress? a)
    {
        if (a == null) return false;
        if (a.IsIPv4MappedToIPv6) a = a.MapToIPv4();
        return IsPrivateAddress(a) || IsOwnAddress(a);
    }

    private static bool IsPrivateAddress(IPAddress a)
    {
        if (IPAddress.IsLoopback(a)) return true;
        var b = a.GetAddressBytes();
        if (b.Length == 4)
        {
            if (b[0] == 10) return true;
            if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return true;
            if (b[0] == 192 && b[1] == 168) return true;
            if (b[0] == 169 && b[1] == 254) return true;
            if (b[0] == 100 && b[1] >= 64 && b[1] <= 127) return true;
            return false;
        }
        return a.IsIPv6LinkLocal || a.IsIPv6SiteLocal || (b[0] & 0xfe) == 0xfc;
    }
}

public static class Codec
{
    public static string B64(byte[] d) => Convert.ToBase64String(d);
    public static string B64Url(byte[] d) => Convert.ToBase64String(d).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    public static byte[] UnB64(string s)
    {
        s = s.Trim().Replace('-', '+').Replace('_', '/').TrimEnd('=');
        switch (s.Length % 4) { case 2: s += "=="; break; case 3: s += "="; break; }
        return Convert.FromBase64String(s);
    }

    public static string Hex(byte[] d) => Convert.ToHexString(d).ToLowerInvariant();
    public static string Hex(byte[] d, int off, int len) => Convert.ToHexString(d, off, len).ToLowerInvariant();
    public static byte[] UnHex(string s) => Convert.FromHexString(s);
    public static byte[] Utf8(string s) => Encoding.UTF8.GetBytes(s);

    public static void WriteU32(Stream s, int v)
    {
        Span<byte> b = stackalloc byte[4];
        System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(b, v);
        s.Write(b);
    }

    /// <summary>Lee un u32 big-endian; -1 si el flujo termina antes del primer byte.</summary>
    public static long ReadU32OrEof(Stream s)
    {
        int a = s.ReadByte();
        if (a < 0) return -1;
        int b = s.ReadByte(), c = s.ReadByte(), d = s.ReadByte();
        if ((b | c | d) < 0) throw new EndOfStreamException("trama truncada");
        return ((long)a << 24) | ((long)b << 16) | ((long)c << 8) | (long)d;
    }

    public static void ReadFully(Stream s, byte[] buf, int off, int len)
    {
        while (len > 0)
        {
            int n = s.Read(buf, off, len);
            if (n <= 0) throw new EndOfStreamException("fin de flujo inesperado");
            off += n; len -= n;
        }
    }

    public static string UrlEncode(string s) => Uri.EscapeDataString(s);
}

public static class WsCrypto
{
    public static byte[] Random(int n) => RandomNumberGenerator.GetBytes(n);
    public static byte[] Sha256(byte[] d) => SHA256.HashData(d);
    public static string Sha256Hex(byte[] d) => Codec.Hex(SHA256.HashData(d));
    public static byte[] Hmac(byte[] key, byte[] data) => HMACSHA256.HashData(key, data);

    public static byte[] Hkdf(byte[] ikm, byte[]? salt, string info, int len)
        => HKDF.DeriveKey(HashAlgorithmName.SHA256, ikm, len, salt ?? Array.Empty<byte>(), Codec.Utf8(info));

    public static bool Equal(byte[] a, byte[] b) => CryptographicOperations.FixedTimeEquals(a, b);

    public static string DeviceIdOf(byte[] spki) => Codec.Hex(Sha256(spki), 0, 16);

    public static string FingerprintOf(byte[] spki)
    {
        var h = Convert.ToHexString(Sha256(spki), 0, 8);
        return $"{h[..4]}-{h[4..8]}-{h[8..12]}-{h[12..16]}";
    }

    /// <summary>Z = SHA-256(coordenada X del secreto ECDH P-256).</summary>
    public static byte[] EcdhZ(ECDiffieHellman mine, byte[] theirSpki)
    {
        using var other = ECDiffieHellman.Create();
        other.ImportSubjectPublicKeyInfo(theirSpki, out _);
        return mine.DeriveKeyFromHash(other.PublicKey, HashAlgorithmName.SHA256);
    }

    public static byte[] MasterKey(byte[] z, string idA, string idB)
    {
        string lo = string.CompareOrdinal(idA, idB) <= 0 ? idA : idB;
        string hi = lo == idA ? idB : idA;
        return Hkdf(z, Codec.Utf8(lo + "|" + hi), "WS1 master", 32);
    }

    public static byte[] AuthKey(byte[] master) => Hkdf(master, null, "WS1 auth", 32);

    public static byte[] FileKey(byte[] master, byte[] salt, string transferId, string fileId)
        => Hkdf(master, salt, $"WS1 file|{transferId}|{fileId}", 32);

    public static string Sas(byte[] z, byte[] nonceA, byte[] nonceB)
    {
        var h = Hkdf(z, nonceA.Concat(nonceB).ToArray(), "WS1 sas", 4);
        uint v = System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(h);
        return (v % 1000000u).ToString("D6");
    }

    public static string PasswordProof(string password, string pubA, string pubB)
        => Codec.B64(Hmac(Sha256(Codec.Utf8(password)), Codec.Utf8($"WS1-PW\n{pubA}\n{pubB}")));

    public static byte[] ChunkNonce(long index)
    {
        var n = new byte[12];
        System.Buffers.Binary.BinaryPrimitives.WriteInt64BigEndian(n.AsSpan(4), index);
        return n;
    }

    public static byte[] ChunkAad(string tid, string fid, long index) => Codec.Utf8($"{tid}|{fid}|{index}");
}

/// <summary>AES-256-GCM por bloques (PROTOCOL.md §7.3).</summary>
public sealed class ChunkCipher : IDisposable
{
    private readonly AesGcm _gcm;
    private readonly string _tid, _fid;

    public ChunkCipher(byte[] fileKey, string transferId, string fileId)
    {
        _gcm = new AesGcm(fileKey, Protocol.GcmTag);
        _tid = transferId; _fid = fileId;
    }

    /// <summary>Cifra; el resultado (texto cifrado ‖ tag) ocupa len + 16 bytes de <paramref name="output"/>.</summary>
    public int Seal(long index, byte[] input, int len, byte[] output)
    {
        _gcm.Encrypt(WsCrypto.ChunkNonce(index), input.AsSpan(0, len), output.AsSpan(0, len),
            output.AsSpan(len, Protocol.GcmTag), WsCrypto.ChunkAad(_tid, _fid, index));
        return len + Protocol.GcmTag;
    }

    public int Open(long index, byte[] input, int len, byte[] output)
    {
        int n = len - Protocol.GcmTag;
        _gcm.Decrypt(WsCrypto.ChunkNonce(index), input.AsSpan(0, n), input.AsSpan(n, Protocol.GcmTag),
            output.AsSpan(0, n), WsCrypto.ChunkAad(_tid, _fid, index));
        return n;
    }

    public void Dispose() => _gcm.Dispose();
}
