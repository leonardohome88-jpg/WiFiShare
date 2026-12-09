using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;

namespace WiFiShare.Core;

public static class FileUtil
{
    public static void WriteTextAtomic(string path, string text)
    {
        var dir = Path.GetDirectoryName(path);
        if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
        var tmp = path + ".tmp";
        using (var fs = new FileStream(tmp, FileMode.Create, FileAccess.Write, FileShare.None))
        {
            var b = Encoding.UTF8.GetBytes(text);
            fs.Write(b);
            fs.Flush(true);
        }
        File.Move(tmp, path, true);
    }

    private static readonly Regex Reserved = new("^(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])$", RegexOptions.IgnoreCase);

    /// <summary>Sanea una ruta relativa recibida por la red (sin "..", sin raíz, sin caracteres reservados).</summary>
    public static string[] SanitizeRelPath(string? rel)
    {
        rel = (rel ?? "").Replace('\\', '/');
        var o = new List<string>();
        foreach (var seg in rel.Split('/'))
        {
            if (seg.Length == 0 || seg == "." || seg == "..") continue;
            var s = SanitizeName(seg);
            if (s.Length > 0) o.Add(s);
        }
        if (o.Count == 0) o.Add("archivo");
        return o.ToArray();
    }

    public static string SanitizeName(string name)
    {
        var sb = new StringBuilder();
        foreach (var c in name) sb.Append(c < 32 || "<>:\"/\\|?*".IndexOf(c) >= 0 ? '_' : c);
        var s = sb.ToString().Trim();
        while (s.EndsWith('.')) s = s[..^1];
        if (s.Length > 200) { var ext = Extension(s); s = s[..(200 - ext.Length)] + ext; }
        var dot = s.IndexOf('.');
        var bas = dot >= 0 ? s[..dot] : s;
        if (Reserved.IsMatch(bas)) s = "_" + s;
        return s;
    }

    public static string Extension(string name)
    {
        int dot = name.LastIndexOf('.');
        return dot > 0 && dot >= name.Length - 12 ? name[dot..] : "";
    }

    public static string UniqueFile(string dir, string name)
    {
        var f = Path.Combine(dir, name);
        if (!File.Exists(f)) return f;
        var ext = Extension(name);
        var bas = name[..^ext.Length];
        for (int i = 1; i < 10000; i++)
        {
            f = Path.Combine(dir, $"{bas} ({i}){ext}");
            if (!File.Exists(f)) return f;
        }
        return Path.Combine(dir, $"{bas} {DateTime.Now.Ticks}{ext}");
    }

    public static string HashFile(string path, long limit = -1)
    {
        using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, 1 << 16);
        var buf = new byte[1 << 16];
        long left = limit < 0 ? long.MaxValue : limit;
        while (left > 0)
        {
            int n = fs.Read(buf, 0, (int)Math.Min(buf.Length, left));
            if (n <= 0) break;
            sha.AppendData(buf, 0, n);
            left -= n;
        }
        return Codec.Hex(sha.GetHashAndReset());
    }

    private static readonly Dictionary<string, string> Mimes = new(StringComparer.OrdinalIgnoreCase)
    {
        [".mp4"] = "video/mp4", [".m4v"] = "video/mp4", [".mkv"] = "video/x-matroska", [".webm"] = "video/webm",
        [".avi"] = "video/x-msvideo", [".mov"] = "video/quicktime", [".3gp"] = "video/3gpp", [".wmv"] = "video/x-ms-wmv",
        [".jpg"] = "image/jpeg", [".jpeg"] = "image/jpeg", [".png"] = "image/png", [".gif"] = "image/gif",
        [".webp"] = "image/webp", [".bmp"] = "image/bmp", [".heic"] = "image/heic",
        [".mp3"] = "audio/mpeg", [".m4a"] = "audio/mp4", [".wav"] = "audio/wav", [".ogg"] = "audio/ogg", [".flac"] = "audio/flac",
        [".pdf"] = "application/pdf", [".doc"] = "application/msword",
        [".docx"] = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        [".xls"] = "application/vnd.ms-excel",
        [".xlsx"] = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        [".ppt"] = "application/vnd.ms-powerpoint",
        [".pptx"] = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        [".txt"] = "text/plain", [".zip"] = "application/zip", [".rar"] = "application/vnd.rar",
        [".7z"] = "application/x-7z-compressed", [".apk"] = "application/vnd.android.package-archive",
    };

    public static string GuessMime(string name) => Mimes.TryGetValue(Extension(name), out var m) ? m : "application/octet-stream";

    /// <summary>Categoría para organizar automáticamente lo recibido (igual que en Android).</summary>
    public static string Category(string name, string? mime)
    {
        if (string.IsNullOrEmpty(mime) || mime == "application/octet-stream") mime = GuessMime(name);
        var e = Extension(name).ToLowerInvariant();
        if (mime.StartsWith("video/")) return "Videos";
        if (mime.StartsWith("image/")) return "Imagenes";
        if (mime.StartsWith("audio/")) return "Musica";
        if (e is ".zip" or ".rar" or ".7z" or ".tar" or ".gz" or ".bz2" or ".xz") return "Comprimidos";
        if (e is ".apk" or ".exe" or ".msi") return "Aplicaciones";
        if (mime.StartsWith("text/") || mime.Contains("pdf") || mime.Contains("word") || mime.Contains("excel") ||
            mime.Contains("spreadsheet") || mime.Contains("presentation") || mime.Contains("powerpoint") ||
            e is ".odt" or ".ods" or ".odp" or ".rtf" or ".csv" or ".md") return "Documentos";
        return "Otros";
    }

    public static string FormatSize(long b)
    {
        if (b < 1024) return b + " B";
        double v = b; string[] u = { "KB", "MB", "GB", "TB" }; int i = -1;
        do { v /= 1024; i++; } while (v >= 1024 && i < u.Length - 1);
        return v.ToString(v < 10 ? "0.0" : "0") + " " + u[i];
    }
}
