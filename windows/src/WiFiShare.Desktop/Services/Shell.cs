using System;
using System.Diagnostics;
using System.IO;
using System.Windows.Media.Imaging;
using WiFiShare.Core;
using WiFiShare.Core.Library;

namespace WiFiShare.Desktop.Services;

/// <summary>Integración con Windows: miniaturas y metadatos del Explorador, abrir archivos y carpetas.</summary>
public static class Shell
{
    /// <summary>Miniatura JPEG del archivo usando la caché de miniaturas de Windows (no modifica el original).</summary>
    public static byte[]? Thumbnail(string path, int size)
    {
        try
        {
            var file = Windows.Storage.StorageFile.GetFileFromPathAsync(path).AsTask().GetAwaiter().GetResult();
            using var thumb = file.GetThumbnailAsync(Windows.Storage.FileProperties.ThumbnailMode.SingleItem, (uint)size,
                Windows.Storage.FileProperties.ThumbnailOptions.ResizeThumbnail).AsTask().GetAwaiter().GetResult();
            if (thumb == null || thumb.Size == 0) return null;
            using var s = System.IO.WindowsRuntimeStreamExtensions.AsStreamForRead(thumb);
            var dec = BitmapDecoder.Create(s, BitmapCreateOptions.None, BitmapCacheOption.OnLoad);
            var enc = new JpegBitmapEncoder { QualityLevel = 82 };
            enc.Frames.Add(BitmapFrame.Create(dec.Frames[0]));
            using var ms = new MemoryStream();
            enc.Save(ms);
            return ms.ToArray();
        }
        catch (Exception e)
        {
            Log.D("Shell", "miniatura " + path + ": " + e.Message);
            return null;
        }
    }

    /// <summary>Duración y resolución desde las propiedades de Windows.</summary>
    public static void FillMetadata(string path, MediaItem item)
    {
        var file = Windows.Storage.StorageFile.GetFileFromPathAsync(path).AsTask().GetAwaiter().GetResult();
        if (item.Kind == "video")
        {
            var v = file.Properties.GetVideoPropertiesAsync().AsTask().GetAwaiter().GetResult();
            item.Duration = (long)v.Duration.TotalMilliseconds;
            item.Width = (int)v.Width;
            item.Height = (int)v.Height;
        }
        else if (item.Kind == "image")
        {
            var p = file.Properties.GetImagePropertiesAsync().AsTask().GetAwaiter().GetResult();
            item.Width = (int)p.Width;
            item.Height = (int)p.Height;
        }
    }

    public static void Open(string path)
    {
        try { Process.Start(new ProcessStartInfo(path) { UseShellExecute = true }); }
        catch (Exception e) { Log.W("Shell", "abrir: " + e.Message); }
    }

    public static void Reveal(string path)
    {
        try
        {
            if (File.Exists(path)) Process.Start("explorer.exe", "/select,\"" + path + "\"");
            else { Directory.CreateDirectory(path); Process.Start("explorer.exe", "\"" + path + "\""); }
        }
        catch (Exception e) { Log.W("Shell", "explorador: " + e.Message); }
    }

    public static void OpenUri(string uri)
    {
        try { Process.Start(new ProcessStartInfo(uri) { UseShellExecute = true }); } catch { }
    }
}
