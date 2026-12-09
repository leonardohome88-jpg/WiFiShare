using System;
using System.Diagnostics;
using System.Linq;
using System.Threading.Tasks;
using Microsoft.Win32;
using Windows.Networking.Connectivity;
using Windows.Networking.NetworkOperators;
using WiFiShare.Core;

namespace WiFiShare.Desktop.Services;

/// <summary>
/// Punto de acceso móvil de Windows mediante la API pública NetworkOperatorTetheringManager
/// (Windows 10 1607+). Si el sistema lo impide (sin adaptador compatible, directiva, sin conexión
/// que compartir) se indica el procedimiento manual en Configuración.
/// </summary>
public static class Hotspot
{
    public sealed class Status
    {
        public bool Supported, On;
        public string? Ssid, Passphrase, Message;
        public int Clients, MaxClients;
        public string[] ClientNames = Array.Empty<string>();
    }

    static NetworkOperatorTetheringManager? Manager(out string? why)
    {
        why = null;
        try
        {
            var profile = NetworkInformation.GetInternetConnectionProfile()
                          ?? NetworkInformation.GetConnectionProfiles().FirstOrDefault(p => p.IsWlanConnectionProfile || p.IsWwanConnectionProfile);
            if (profile == null)
            {
                why = "Windows solo permite activar el punto de acceso móvil cuando el PC tiene una conexión de red (Wi-Fi, Ethernet o móvil). Conéctalo a una red o usa el hotspot del teléfono.";
                return null;
            }
            var cap = NetworkOperatorTetheringManager.GetTetheringCapabilityFromConnectionProfile(profile);
            if (cap != TetheringCapability.Enabled)
            {
                why = cap switch
                {
                    TetheringCapability.DisabledByGroupPolicy => "La directiva de grupo del equipo no permite el punto de acceso móvil.",
                    TetheringCapability.DisabledByHardwareLimitation => "El adaptador Wi-Fi de este PC no admite el punto de acceso móvil.",
                    TetheringCapability.DisabledByOperator => "El operador de la conexión no permite compartirla.",
                    TetheringCapability.DisabledBySystemCapability => "Windows no ofrece el punto de acceso en este equipo.",
                    TetheringCapability.DisabledDueToUnknownCause => "Windows no permite activarlo ahora mismo (causa desconocida).",
                    _ => "Windows no permite activar el punto de acceso desde la aplicación (" + cap + ").",
                };
                return null;
            }
            return NetworkOperatorTetheringManager.CreateFromConnectionProfile(profile);
        }
        catch (Exception e)
        {
            why = "El punto de acceso móvil no está disponible: " + e.Message;
            return null;
        }
    }

    public static Status Query()
    {
        var st = new Status();
        var m = Manager(out var why);
        if (m == null) { st.Message = why; return st; }
        st.Supported = true;
        st.On = m.TetheringOperationalState == TetheringOperationalState.On;
        try
        {
            var cfg = m.GetCurrentAccessPointConfiguration();
            st.Ssid = cfg.Ssid;
            st.Passphrase = cfg.Passphrase;
        }
        catch { }
        st.Clients = (int)m.ClientCount;
        st.MaxClients = (int)m.MaxClientCount;
        try { st.ClientNames = m.GetTetheringClients().Select(c => c.HostNames.FirstOrDefault()?.DisplayName ?? c.MacAddress).ToArray(); }
        catch { }
        return st;
    }

    /// <summary>Configura nombre/contraseña (opcional) y activa el punto de acceso.</summary>
    public static async Task<string?> StartAsync(string? ssid, string? pass)
    {
        var m = Manager(out var why);
        if (m == null) return why;
        try
        {
            if (!string.IsNullOrWhiteSpace(ssid) || !string.IsNullOrWhiteSpace(pass))
            {
                var cfg = m.GetCurrentAccessPointConfiguration();
                if (!string.IsNullOrWhiteSpace(ssid)) cfg.Ssid = ssid.Trim();
                if (!string.IsNullOrWhiteSpace(pass))
                {
                    if (pass.Length < 8) return "La contraseña debe tener al menos 8 caracteres.";
                    cfg.Passphrase = pass;
                }
                await m.ConfigureAccessPointAsync(cfg);
            }
            var r = await m.StartTetheringAsync();
            if (r.Status == TetheringOperationStatus.Success) return null;
            return r.Status switch
            {
                TetheringOperationStatus.WiFiDeviceOff => "El Wi-Fi del PC está apagado. Actívalo e inténtalo de nuevo.",
                TetheringOperationStatus.EntitlementCheckFailure => "El operador no autorizó compartir la conexión.",
                TetheringOperationStatus.OperationInProgress => "Windows ya está cambiando el estado del punto de acceso.",
                _ => "Windows no pudo activar el punto de acceso (" + r.Status + (string.IsNullOrEmpty(r.AdditionalErrorMessage) ? "" : ": " + r.AdditionalErrorMessage) + ").",
            };
        }
        catch (UnauthorizedAccessException)
        {
            return "Windows pide autorización: activa «Punto de acceso móvil» en Configuración > Red e Internet.";
        }
        catch (Exception e) { return "No se pudo activar: " + e.Message; }
    }

    public static async Task<string?> StopAsync()
    {
        var m = Manager(out var why);
        if (m == null) return why;
        try
        {
            var r = await m.StopTetheringAsync();
            return r.Status == TetheringOperationStatus.Success ? null : "Windows no pudo detenerlo (" + r.Status + ").";
        }
        catch (Exception e) { return e.Message; }
    }

    public static void OpenSettings() => Shell.OpenUri("ms-settings:network-mobilehotspot");
}

/// <summary>Reglas del Firewall de Windows (las crea el instalador; aquí se comprueban y reparan).</summary>
public static class Firewall
{
    public const string RuleTcp = "WiFi Share (TCP 47620-47629)";
    public const string RuleUdp = "WiFi Share (UDP 47619)";

    public static bool RulesPresent()
    {
        try
        {
            var psi = new ProcessStartInfo("netsh", $"advfirewall firewall show rule name=\"{RuleTcp}\"")
            { CreateNoWindow = true, UseShellExecute = false, RedirectStandardOutput = true };
            using var p = Process.Start(psi)!;
            p.WaitForExit(5000);
            return p.ExitCode == 0;
        }
        catch { return false; }
    }

    /// <summary>Crea las reglas solo para redes privadas/dominio (pide elevación UAC).</summary>
    public static bool Repair()
    {
        var exe = Environment.ProcessPath ?? "";
        string cmd = $"/c netsh advfirewall firewall delete rule name=\"{RuleTcp}\" & netsh advfirewall firewall delete rule name=\"{RuleUdp}\" & "
                   + $"netsh advfirewall firewall add rule name=\"{RuleTcp}\" dir=in action=allow protocol=TCP localport=47620-47629 profile=private,domain program=\"{exe}\" & "
                   + $"netsh advfirewall firewall add rule name=\"{RuleUdp}\" dir=in action=allow protocol=UDP localport=47619 profile=private,domain program=\"{exe}\"";
        try
        {
            using var p = Process.Start(new ProcessStartInfo("cmd.exe", cmd) { Verb = "runas", UseShellExecute = true, WindowStyle = ProcessWindowStyle.Hidden });
            p?.WaitForExit(15000);
            return RulesPresent();
        }
        catch { return false; }
    }
}

/// <summary>Inicio automático con Windows (HKCU\...\Run, sin privilegios).</summary>
public static class Autostart
{
    const string Key = @"Software\Microsoft\Windows\CurrentVersion\Run";

    public static void Set(bool on)
    {
        try
        {
            using var k = Registry.CurrentUser.OpenSubKey(Key, true) ?? Registry.CurrentUser.CreateSubKey(Key);
            if (on) k.SetValue("WiFiShare", "\"" + Environment.ProcessPath + "\" --minimized");
            else k.DeleteValue("WiFiShare", false);
        }
        catch (Exception e) { Log.W("Autostart", e.Message); }
    }
}
