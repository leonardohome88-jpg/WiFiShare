using System;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using WiFiShare.Desktop.Controls;
using WiFiShare.Desktop.Services;

namespace WiFiShare.Desktop.Views;

/// <summary>Ajustes: dispositivo, apariencia (Glassmorphism personalizable), seguridad, transferencias y sistema.</summary>
public sealed class SettingsPage : PageBase
{
    protected override string PageTitle => "Ajustes";
    protected override string? Subtitle => "Todo se guarda al momento y se conserva al cerrar la aplicación.";

    static Settings S => AppHost.Settings;
    static void Save() => AppHost.SaveSettings();
    void Theme() { ThemeService.InvalidatePalette(); ThemeService.Apply(); foreach (Window w in Application.Current.Windows) ThemeService.ApplyWindow(w); }

    protected override void Build(StackPanel body)
    {
        // Dispositivo
        var name = Kit.Input("Nombre visible para los demás", S.DeviceName);
        name.LostFocus += (_, _) =>
        {
            var v = name.Text.Trim();
            if (v.Length == 0 || v == S.DeviceName) return;
            S.DeviceName = v.Length > 48 ? v[..48] : v;
            Save();
        };
        var id = AppHost.Node;
        body.Children.Add(Kit.Section("Este dispositivo"));
        body.Children.Add(Kit.Card(Kit.V(
            Kit.Text("Nombre", 13, true), name,
            Kit.Text(id != null ? $"Huella de seguridad: {id.Identity.Fingerprint}\nID: {id.Identity.DeviceId} · Puerto {id.Port}" : "Servicio detenido: " + AppHost.StartError, 12, false, true))));

        // Apariencia
        body.Children.Add(Kit.Section("Apariencia"));
        var ap = Kit.V();
        ap.Children.Add(Kit.Text("Modo", 13, true));
        ap.Children.Add(Kit.Chips(new[] { "Automático", "Claro", "Oscuro" }, S.ThemeMode, i => { S.ThemeMode = i; Save(); Theme(); }));
        ap.Children.Add(Kit.Text("Tema", 13, true));
        ap.Children.Add(Kit.Chips(ThemeService.PresetNames, Math.Max(0, Array.IndexOf(ThemeService.PresetIds, S.Preset)),
            i => { S.Preset = ThemeService.PresetIds[i]; S.CustomBackground = false; Save(); Theme(); Rebuild(); }));
        ap.Children.Add(Kit.Text("Fondo", 13, true));
        ap.Children.Add(Kit.H(
            Kit.Button("Elegir imagen de fondo…", "image", false, PickBackground),
            Kit.Button("Quitar imagen", "close", false, () => { S.CustomBackground = false; Save(); Theme(); Rebuild(); })));
        ap.Children.Add(Kit.Toggle("Paleta automática a partir de la imagen de fondo", S.AutoPalette, v => { S.AutoPalette = v; Save(); Theme(); }));
        if (Environment.OSVersion.Version.Build >= 22621)
            ap.Children.Add(Kit.Toggle("Usar Mica de Windows 11 (cuando no hay imagen de fondo)", S.SystemBackdrop, v => { S.SystemBackdrop = v; Save(); Theme(); }));
        ap.Children.Add(SliderRow("Desenfoque", 0, 25, S.Blur, v => { S.Blur = v; Save(); Theme(); }));
        ap.Children.Add(SliderRow("Transparencia de tarjetas (%)", 0, 90, S.Transparency, v => { S.Transparency = v; Save(); Theme(); }));
        ap.Children.Add(Kit.Text("Color de acento", 13, true));
        ap.Children.Add(Swatches(new uint[] { 0 }.Concat(ThemeService.Accents).ToArray(), S.Accent, v => { S.Accent = v; Save(); Theme(); Rebuild(); }));
        ap.Children.Add(Kit.Text("Color de las tarjetas", 13, true));
        ap.Children.Add(Swatches(ThemeService.CardColors, S.CardColor, v => { S.CardColor = v; Save(); Theme(); Rebuild(); }));
        body.Children.Add(Kit.Card(ap));

        // Seguridad
        body.Children.Add(Kit.Section("Seguridad"));
        var sec = Kit.V(
            Kit.Toggle("Permitir que nuevos dispositivos soliciten vincularse", S.AcceptPairing, v => { S.AcceptPairing = v; Save(); }),
            Kit.Toggle("Aceptar automáticamente archivos de dispositivos vinculados", S.AutoAccept, v => { S.AutoAccept = v; Save(); }),
            Kit.Toggle("Compartir mi biblioteca (vídeos e imágenes) con dispositivos vinculados", S.ShareLibrary, v => { S.ShareLibrary = v; Save(); }),
            Kit.Text(string.IsNullOrEmpty(S.Password) ? "Contraseña de vinculación: sin contraseña" : "Contraseña de vinculación: configurada", 13, false, true),
            Kit.H(Kit.Button("Cambiar contraseña…", "lock", false, () =>
            {
                var p = GlassDialog.Ask("Contraseña", "Se pedirá al vincular un dispositivo nuevo (mín. 4 caracteres). Vacío = sin contraseña.", "", true);
                if (p == null) return;
                if (p.Length is > 0 and < 4) { GlassDialog.Info("Contraseña", "Debe tener al menos 4 caracteres."); return; }
                S.Password = p; Save(); Rebuild();
            })));
        var n = AppHost.Node;
        var blocked = n?.Peers.Blocked() ?? new();
        if (blocked.Count > 0)
        {
            sec.Children.Add(Kit.Text("Dispositivos bloqueados", 13, true));
            foreach (var b in blocked)
            {
                var bid = b.DeviceId;
                sec.Children.Add(Kit.Row("block", b.Name, bid, Kit.Button("Desbloquear", null, false, () => { n!.Peers.Unblock(bid); Rebuild(); })));
            }
        }
        sec.Children.Add(Kit.Button("Gestionar dispositivos vinculados", "devices", false, () => (Window.GetWindow(this) as MainWindow)?.Navigate("devices")));
        body.Children.Add(Kit.Card(sec));

        // Transferencias
        body.Children.Add(Kit.Section("Transferencias"));
        var tr = Kit.V(
            Kit.Text("Carpeta de recepción", 13, true),
            Kit.Row("folder", S.ReceiveFolder, null, Kit.H(
                Kit.Button("Cambiar…", null, false, () => { var f = PickFolder(S.ReceiveFolder); if (f != null) { S.ReceiveFolder = f; Save(); Rebuild(); } }),
                Kit.Button("Abrir", null, false, () => { Directory.CreateDirectory(S.ReceiveFolder); Shell.Open(S.ReceiveFolder); }))),
            Kit.Toggle("Organizar automáticamente por tipo (Vídeos, Imágenes, Música, Documentos…)", S.Organize, v => { S.Organize = v; Save(); }),
            Kit.Toggle("Modo de poca memoria (bloques más pequeños)", S.LowRam, v => { S.LowRam = v; Save(); }),
            Kit.Text("Transferencias simultáneas", 13, true),
            Kit.Chips(new[] { "1", "2", "3", "4" }, Math.Clamp(S.MaxConcurrent, 1, 4) - 1, i => { S.MaxConcurrent = i + 1; Save(); }),
            Kit.Text("Carpetas de la biblioteca", 13, true));
        foreach (var f in S.LibraryFolders)
        {
            var folder = f;
            tr.Children.Add(Kit.Row("folder", folder, null, Kit.Button("Quitar", null, false, () => { S.LibraryFolders = S.LibraryFolders.Where(x => x != folder).ToArray(); Save(); Rebuild(); })));
        }
        tr.Children.Add(Kit.Button("Añadir carpeta a la biblioteca…", "add", false, () =>
        {
            var f = PickFolder(null);
            if (f != null && !S.LibraryFolders.Contains(f, StringComparer.OrdinalIgnoreCase)) { S.LibraryFolders = S.LibraryFolders.Append(f).ToArray(); Save(); Rebuild(); }
        }));
        body.Children.Add(Kit.Card(tr));

        // Sistema
        body.Children.Add(Kit.Section("Sistema"));
        bool fw = Firewall.RulesPresent();
        body.Children.Add(Kit.Card(Kit.V(
            Kit.Toggle("Iniciar con Windows (minimizado en la bandeja)", S.StartWithWindows, v => { S.StartWithWindows = v; Autostart.Set(v); Save(); }),
            Kit.Toggle("Al cerrar la ventana, seguir en la bandeja para recibir archivos", S.MinimizeToTray, v => { S.MinimizeToTray = v; Save(); }),
            Kit.Row("shield", fw ? "Firewall: reglas de WiFi Share presentes" : "Firewall: faltan las reglas de WiFi Share",
                "Solo redes privadas y de dominio. Sin ellas otros dispositivos no pueden encontrar este PC.",
                Kit.Button(fw ? "Reparar" : "Crear reglas", null, !fw, () =>
                {
                    GlassDialog.Info("Firewall", Firewall.Repair() ? "Reglas creadas correctamente." : "No se pudieron crear (¿se canceló el permiso de administrador?).");
                    Rebuild();
                })),
            Kit.H(Kit.Button("Abrir carpeta de datos", "folder", false, () => Shell.Open(Settings.DataDir)),
                  Kit.Button("Ver la guía de inicio", "info", false, () => new WelcomeWindow().ShowDialog())))));

        body.Children.Add(Kit.Section("Acerca de"));
        var ver = typeof(SettingsPage).Assembly.GetName().Version;
        body.Children.Add(Kit.Card(Kit.V(
            Kit.Text($"WiFi Share {ver?.ToString(3)} · protocolo WSP/1", 15, true),
            Kit.Text("Comparte sin límites, sin cables y sin Internet.\nFunciona solo en la red local: no usa servidores externos ni la nube.", 13, false, true))));
    }

    static UIElement SliderRow(string label, int min, int max, int value, Action<int> set)
    {
        var t = Kit.Text($"{label}: {value}", 13, true);
        var s = new Slider { Minimum = min, Maximum = max, Value = value, IsSnapToTickEnabled = true, TickFrequency = 1 };
        var timer = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromMilliseconds(250) };
        timer.Tick += (_, _) => { timer.Stop(); set((int)s.Value); };
        s.ValueChanged += (_, e) => { t.Text = $"{label}: {(int)e.NewValue}"; timer.Stop(); timer.Start(); };
        return Kit.V(t, s);
    }

    static UIElement Swatches(uint[] colors, uint current, Action<uint> pick)
    {
        var w = new WrapPanel { Margin = new Thickness(0, 2, 0, 6) };
        foreach (var c in colors)
        {
            var col = c;
            var dot = new Ellipse { Width = 30, Height = 30, StrokeThickness = col == current ? 3 : 1 };
            dot.SetResourceReference(Shape.StrokeProperty, col == current ? "WS.Text" : "WS.Divider");
            if (col == 0)
                dot.Fill = new LinearGradientBrush(Colors.White, Color.FromRgb(0x2F, 0x8C, 0xFF), 45);
            else dot.Fill = new SolidColorBrush(ThemeService.C(col | 0xFF000000));
            var b = new Border { Child = dot, Margin = new Thickness(3), Cursor = System.Windows.Input.Cursors.Hand,
                ToolTip = col == 0 ? "Automático" : "#" + (col & 0xFFFFFF).ToString("X6"), Background = Brushes.Transparent };
            b.MouseLeftButtonUp += (_, _) => pick(col);
            w.Children.Add(b);
        }
        return w;
    }

    static string? PickFolder(string? start)
    {
        using var d = new System.Windows.Forms.FolderBrowserDialog { UseDescriptionForTitle = true, Description = "Elige una carpeta" };
        if (start != null && Directory.Exists(start)) d.SelectedPath = start;
        return d.ShowDialog() == System.Windows.Forms.DialogResult.OK ? d.SelectedPath : null;
    }

    void PickBackground()
    {
        var d = new Microsoft.Win32.OpenFileDialog { Filter = "Imágenes|*.jpg;*.jpeg;*.png;*.bmp;*.webp;*.gif|Todos|*.*", Title = "Imagen de fondo" };
        if (d.ShowDialog() != true) return;
        try
        {
            // Se guarda una copia reducida (1600 px, JPEG 90) solo para el fondo: el original no se toca.
            var src = new BitmapImage();
            src.BeginInit();
            src.CacheOption = BitmapCacheOption.OnLoad;
            src.UriSource = new Uri(d.FileName);
            src.DecodePixelWidth = 1600;
            src.EndInit();
            Directory.CreateDirectory(Settings.DataDir);
            var enc = new JpegBitmapEncoder { QualityLevel = 90 };
            enc.Frames.Add(BitmapFrame.Create(src));
            using (var fs = File.Create(Settings.BackgroundFile + ".tmp")) enc.Save(fs);
            File.Move(Settings.BackgroundFile + ".tmp", Settings.BackgroundFile, true);
            S.CustomBackground = true;
            Save();
            Theme();
            Rebuild();
        }
        catch (Exception e) { GlassDialog.Info("Fondo", "No se pudo usar esa imagen: " + e.Message); }
    }
}
