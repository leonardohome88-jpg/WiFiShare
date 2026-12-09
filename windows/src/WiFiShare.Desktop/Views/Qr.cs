using System.IO;
using System.Windows.Media.Imaging;
using QRCoder;

namespace WiFiShare.Desktop.Views;

/// <summary>Códigos QR generados localmente (QRCoder, sin servicios externos).</summary>
public static class Qr
{
    public static BitmapImage Make(string text, int pixelsPerModule = 8)
    {
        using var gen = new QRCodeGenerator();
        using var data = gen.CreateQrCode(text, QRCodeGenerator.ECCLevel.M);
        var png = new PngByteQRCode(data).GetGraphic(pixelsPerModule, new byte[] { 17, 17, 17 }, new byte[] { 255, 255, 255 }, true);
        var img = new BitmapImage();
        img.BeginInit();
        img.CacheOption = BitmapCacheOption.OnLoad;
        img.StreamSource = new MemoryStream(png);
        img.EndInit();
        img.Freeze();
        return img;
    }

    public static string WifiPayload(string ssid, string? pass)
    {
        static string Esc(string? s) => (s ?? "").Replace("\\", "\\\\").Replace(";", "\\;").Replace(",", "\\,").Replace(":", "\\:").Replace("\"", "\\\"");
        return $"WIFI:T:WPA;S:{Esc(ssid)};P:{Esc(pass)};;";
    }
}
