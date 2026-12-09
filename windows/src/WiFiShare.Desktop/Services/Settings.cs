using System;
using System.IO;
using System.Text.Json;
using WiFiShare.Core;

namespace WiFiShare.Desktop.Services;

/// <summary>Configuración persistente en %APPDATA%\WiFiShare\settings.json (se conserva al cerrar).</summary>
public sealed class Settings
{
    public string DeviceName { get; set; } = Environment.MachineName;
    public string Password { get; set; } = "";              // vacío = sin contraseña (se guarda cifrada con DPAPI)
    public bool AutoAccept { get; set; }
    public bool AcceptPairing { get; set; } = true;
    public bool ShareLibrary { get; set; } = true;
    public bool LowRam { get; set; }
    public int MaxConcurrent { get; set; } = 2;
    public string ReceiveFolder { get; set; } = DefaultReceiveFolder();
    public bool Organize { get; set; } = true;
    public bool StartWithWindows { get; set; }
    public bool MinimizeToTray { get; set; } = true;
    public bool FirstRunDone { get; set; }
    public string[] LibraryFolders { get; set; } = DefaultLibraryFolders();

    // Apariencia (mismos significados que en Android)
    public int ThemeMode { get; set; }                       // 0 auto, 1 claro, 2 oscuro
    public string Preset { get; set; } = "fluent";
    public bool CustomBackground { get; set; }
    public int Blur { get; set; } = 18;                      // 0–25
    public int Transparency { get; set; } = 45;              // 0–90 %
    public uint Accent { get; set; }                         // 0 = automático (ARGB)
    public uint CardColor { get; set; }                      // 0 = automático
    public bool AutoPalette { get; set; } = true;
    public bool SystemBackdrop { get; set; } = true;         // Mica/Acrylic en Windows 11

    public static string DataDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WiFiShare");
    static string FilePath => Path.Combine(DataDir, "settings.json");
    public static string BackgroundFile => Path.Combine(DataDir, "background.jpg");

    public static string DefaultReceiveFolder()
    {
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        return Path.Combine(home, "Downloads", "WiFiShare");
    }

    static string[] DefaultLibraryFolders() => new[]
    {
        Environment.GetFolderPath(Environment.SpecialFolder.MyVideos),
        Environment.GetFolderPath(Environment.SpecialFolder.MyPictures),
    };

    public static Settings Load()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                var s = JsonSerializer.Deserialize<Settings>(File.ReadAllText(FilePath)) ?? new Settings();
                s.Password = Dpapi.UnprotectString(s.Password);
                return s;
            }
        }
        catch (Exception e) { Log.W("Settings", "no se pudo leer la configuración: " + e.Message); }
        return new Settings();
    }

    public void Save()
    {
        Directory.CreateDirectory(DataDir);
        var copy = (Settings)MemberwiseClone();
        copy.Password = Dpapi.ProtectString(Password);
        FileUtil.WriteTextAtomic(FilePath, JsonSerializer.Serialize(copy, new JsonSerializerOptions { WriteIndented = true }));
    }

    public void ApplyTo(NodeConfig c)
    {
        c.DeviceName = DeviceName;
        c.Password = string.IsNullOrEmpty(Password) ? null : Password;
        c.AutoAcceptPaired = AutoAccept;
        c.AcceptPairing = AcceptPairing;
        c.LibraryEnabled = ShareLibrary;
        c.ChunkSize = LowRam ? Protocol.LowRamChunk : Protocol.DefaultChunk;
        c.MaxConcurrent = Math.Clamp(MaxConcurrent, 1, 4);
    }
}

/// <summary>Cifrado local con la cuenta de Windows (DPAPI): claves de identidad, vínculos y contraseña.</summary>
public static class Dpapi
{
    static readonly byte[] Entropy = Codec.Utf8("WiFiShare-DPAPI-v1");

    public static byte[] Protect(byte[] d) =>
        System.Security.Cryptography.ProtectedData.Protect(d, Entropy, System.Security.Cryptography.DataProtectionScope.CurrentUser);

    public static byte[] Unprotect(byte[] d) =>
        System.Security.Cryptography.ProtectedData.Unprotect(d, Entropy, System.Security.Cryptography.DataProtectionScope.CurrentUser);

    public static string ProtectString(string s) => string.IsNullOrEmpty(s) ? "" : "dpapi:" + Codec.B64(Protect(Codec.Utf8(s)));

    public static string UnprotectString(string s)
    {
        if (string.IsNullOrEmpty(s) || !s.StartsWith("dpapi:")) return s ?? "";
        try { return System.Text.Encoding.UTF8.GetString(Unprotect(Codec.UnB64(s[6..]))); } catch { return ""; }
    }
}
