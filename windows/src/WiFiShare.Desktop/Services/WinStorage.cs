using System;
using System.IO;
using System.Linq;
using WiFiShare.Core;
using WiFiShare.Core.Library;
using WiFiShare.Core.Transfer;

namespace WiFiShare.Desktop.Services;

/// <summary>Destino de los archivos recibidos: carpeta elegida, organizada por tipo o conservando la estructura enviada.</summary>
public sealed class WinStorage : IReceiveStorage
{
    private readonly Settings _s;
    public WinStorage(Settings s) => _s = s;

    public string Root => _s.ReceiveFolder;
    public string PartialDir => Path.Combine(Root, ".parciales");

    public string DestinationDir(string[] relDirs, string name, string mime, string senderName)
    {
        if (relDirs.Length > 0) return Path.Combine(new[] { Root }.Concat(relDirs).ToArray());
        return _s.Organize ? Path.Combine(Root, FileUtil.Category(name, mime)) : Root;
    }

    public void OnSaved(string path, string mime)
    {
        try { File.SetAttributes(PartialDir, FileAttributes.Directory | FileAttributes.Hidden); } catch { }
    }
}

/// <summary>Biblioteca de vídeos e imágenes (carpetas configuradas + recibidos) con miniaturas y metadatos de Windows.</summary>
public sealed class WinLibrary : FolderLibrary
{
    public WinLibrary(Settings s) : base(Roots(s))
    {
        ThumbnailProvider = p => Shell.Thumbnail(p, 256);
        MetadataProvider = (p, item) => Shell.FillMetadata(p, item);
    }

    public static string[] Roots(Settings s) => s.LibraryFolders.Append(s.ReceiveFolder).Where(Directory.Exists).Distinct(StringComparer.OrdinalIgnoreCase).ToArray();

    public string? PathOf(string id) => Resolve(id);
}
