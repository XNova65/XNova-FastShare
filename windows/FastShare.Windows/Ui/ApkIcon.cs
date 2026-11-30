using System.Buffers.Binary;
using System.IO;
using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastShare.Windows.Ui;

/// <summary>
/// An Android app's own icon, read out of its APK (a zip), so an APK shows its real icon on the PC just as it does on the
/// phone. Like Android, it reads the app's icon from the manifest and looks it up in the resource table, then takes the
/// sharpest picture of it. When an app only has a layered (adaptive) icon with no picture, FastShare's file-type icon
/// stands in.
/// </summary>
internal static partial class ApkIcon
{
    [GeneratedRegex(@"^res/(mipmap|drawable)-([a-z]+)(-v\d+)?/ic_launcher(_round)?\.(png|webp)$", RegexOptions.IgnoreCase)]
    private static partial Regex Launcher();

    private static readonly string[] Densities = ["xxxhdpi", "xxhdpi", "xhdpi", "hdpi", "mdpi", "ldpi"];

    /// <summary>By name only: the sharpest "ic_launcher" picture among an APK's entries, or null.</summary>
    public static string? Pick(IEnumerable<string> entries) => entries
        .Select(name => (name, match: Launcher().Match(name)))
        .Where(item => item.match.Success && Array.IndexOf(Densities, item.match.Groups[2].Value.ToLowerInvariant()) >= 0)
        .OrderBy(item => Array.IndexOf(Densities, item.match.Groups[2].Value.ToLowerInvariant()))
        .ThenBy(item => item.match.Groups[4].Success ? 1 : 0)
        .ThenBy(item => item.match.Groups[5].Value.Equals("png", StringComparison.OrdinalIgnoreCase) ? 0 : 1)
        .Select(item => item.name)
        .FirstOrDefault();

    /// <summary>The icon of the APK at [path], or null when it has no usable picture.</summary>
    public static ImageSource? Read(string path)
    {
        try
        {
            using var zip = ZipFile.OpenRead(path);
            var name = FromResources(zip) ?? Pick(zip.Entries.Select(entry => entry.FullName));
            if (name is null || zip.GetEntry(name) is not { } entry || entry.Length > 4 * 1024 * 1024) return null;
            using var stream = new MemoryStream();
            using (var source = entry.Open()) source.CopyTo(stream);
            stream.Position = 0;
            var image = new BitmapImage();
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.StreamSource = stream;
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (Exception error) when (error is IOException or InvalidDataException or NotSupportedException or UnauthorizedAccessException
                                          or FileFormatException or ArgumentException or IndexOutOfRangeException or OverflowException)
        {
            return null;
        }
    }

    /// <summary>The app icon's sharpest picture in the zip, found through the manifest and resources.arsc.</summary>
    private static string? FromResources(ZipArchive zip)
    {
        var manifest = Bytes(zip, "AndroidManifest.xml", 8 * 1024 * 1024);
        var table = Bytes(zip, "resources.arsc", 64 * 1024 * 1024);
        if (manifest is null || table is null) return null;
        var icon = IconResource(manifest);
        if (icon is null) return null;
        var files = ResourceFiles(table, icon.Value)
            .Concat(ResourceFiles(table, icon.Value).SelectMany(file => file.Alias is { } alias ? ResourceFiles(table, alias) : []))
            .Where(file => file.Path is { } p && (p.EndsWith(".png", StringComparison.OrdinalIgnoreCase) || p.EndsWith(".webp", StringComparison.OrdinalIgnoreCase)))
            .Where(file => zip.GetEntry(file.Path!) is not null)
            .OrderByDescending(file => file.Density is 0xFFFE ? 1 : file.Density is 0 ? 160 : file.Density)
            .ToList();
        return files.FirstOrDefault().Path;
    }

    private static byte[]? Bytes(ZipArchive zip, string name, long limit)
    {
        if (zip.GetEntry(name) is not { } entry || entry.Length > limit) return null;
        using var stream = new MemoryStream((int)entry.Length);
        using (var source = entry.Open()) source.CopyTo(stream);
        return stream.ToArray();
    }

    private static ushort U16(byte[] b, int at) => BinaryPrimitives.ReadUInt16LittleEndian(b.AsSpan(at, 2));
    private static uint U32(byte[] b, int at) => BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(at, 4));

    /// <summary>The strings of a string pool chunk that starts at [at].</summary>
    private static string[] Strings(byte[] b, int at)
    {
        var count = U32(b, at + 8);
        var utf8 = (U32(b, at + 16) & 0x100) != 0;
        var start = at + (long)U32(b, at + 20);
        var offsets = at + U16(b, at + 2);
        // Counts and offsets come from the file: check them against its real size before using them, so a crafted APK
        // can't make this allocate gigabytes or read past the end.
        if (count > (uint)Math.Max(0, (b.Length - offsets) / 4) || start > b.Length) throw new InvalidDataException("Bad string pool");
        var result = new string[count];
        for (var i = 0; i < count; i++)
        {
            var p = (int)(start + U32(b, offsets + i * 4));
            if (utf8)
            {
                p += (b[p] & 0x80) != 0 ? 2 : 1;                  // length in characters
                var length = b[p] & 0x7F;
                if ((b[p] & 0x80) != 0) { length = (length << 8) | b[p + 1]; p += 2; } else p += 1;
                result[i] = Encoding.UTF8.GetString(b, p, length);
            }
            else
            {
                int length = U16(b, p);
                if ((length & 0x8000) != 0) { length = ((length & 0x7FFF) << 16) | U16(b, p + 2); p += 4; } else p += 2;
                result[i] = Encoding.Unicode.GetString(b, p, length * 2);
            }
        }
        return result;
    }

    /// <summary>The resource id in &lt;application android:icon&gt; of a binary AndroidManifest.xml.</summary>
    internal static uint? IconResource(byte[] b)
    {
        try { return ReadIconResource(b); }
        catch (Exception error) when (error is InvalidDataException or ArgumentException or IndexOutOfRangeException or OverflowException) { return null; }
    }

    private static uint? ReadIconResource(byte[] b)
    {
        if (U16(b, 0) != 0x0003) return null;
        string[] strings = [];
        uint[] ids = [];
        int at = U16(b, 2);
        while (at + 8 <= b.Length)
        {
            var type = U16(b, at);
            var size = (int)U32(b, at + 4);
            if (size <= 0 || size > b.Length - at) break;
            if (type == 0x0001) strings = Strings(b, at);
            else if (type == 0x0180) ids = Enumerable.Range(0, (size - U16(b, at + 2)) / 4).Select(i => U32(b, at + U16(b, at + 2) + i * 4)).ToArray();
            else if (type == 0x0102)
            {
                var ext = at + U16(b, at + 2);
                var name = (int)U32(b, ext + 4);
                if (name < strings.Length && strings[name] == "application")
                {
                    int first = U16(b, ext + 8), step = U16(b, ext + 10), count = U16(b, ext + 12);
                    for (var i = 0; i < count; i++)
                    {
                        var a = ext + first + i * step;
                        var attribute = (int)U32(b, a + 4);
                        var isIcon = (attribute < ids.Length && ids[attribute] == 0x01010002) || (attribute < strings.Length && strings[attribute] == "icon");
                        if (isIcon && b[a + 15] == 0x01) return U32(b, a + 16);   // a reference to a resource
                    }
                    return null;
                }
            }
            at += size;
        }
        return null;
    }

    internal readonly record struct ResourceFile(string? Path, int Density, uint? Alias);

    /// <summary>Every value [id] has in resources.arsc: a file path per screen density, or another resource it points to.</summary>
    internal static List<ResourceFile> ResourceFiles(byte[] b, uint id)
    {
        try { return ReadResourceFiles(b, id); }
        catch (Exception error) when (error is InvalidDataException or ArgumentException or IndexOutOfRangeException or OverflowException) { return []; }
    }

    private static List<ResourceFile> ReadResourceFiles(byte[] b, uint id)
    {
        var found = new List<ResourceFile>();
        if (U16(b, 0) != 0x0002) return found;
        int packageId = (int)(id >> 24), typeId = (int)((id >> 16) & 0xFF), entryIndex = (int)(id & 0xFFFF);
        string[] values = [];
        int at = U16(b, 2);
        while (at + 8 <= b.Length)
        {
            var type = U16(b, at);
            var size = (int)U32(b, at + 4);
            if (size <= 0 || size > b.Length - at) break;
            if (type == 0x0001) values = Strings(b, at);
            else if (type == 0x0200 && (int)U32(b, at + 8) == packageId)
            {
                int inner = at + U16(b, at + 2);
                while (inner + 8 <= at + size)
                {
                    var chunk = U16(b, inner);
                    var chunkSize = (int)U32(b, inner + 4);
                    if (chunkSize <= 0 || chunkSize > b.Length - inner) break;
                    if (chunk == 0x0201 && b[inner + 8] == typeId) ReadEntry(b, inner, entryIndex, values, found);
                    inner += chunkSize;
                }
            }
            at += size;
        }
        return found;
    }

    private static void ReadEntry(byte[] b, int chunk, int index, string[] values, List<ResourceFile> found)
    {
        var header = U16(b, chunk + 2);
        var flags = b[chunk + 9];
        var count = (int)U32(b, chunk + 12);
        var entriesStart = chunk + (int)U32(b, chunk + 16);
        var config = chunk + 20;
        var density = U16(b, config + 14);
        var offsets = chunk + header;
        long offset = -1;
        if ((flags & 0x01) != 0)                                   // sparse: (index, offset / 4) pairs
        {
            for (var i = 0; i < count; i++)
                if (U16(b, offsets + i * 4) == index) { offset = U16(b, offsets + i * 4 + 2) * 4L; break; }
        }
        else if (index < count)
        {
            if ((flags & 0x02) != 0) { var o = U16(b, offsets + index * 2); if (o != 0xFFFF) offset = o * 4L; }
            else { var o = U32(b, offsets + index * 4); if (o != 0xFFFFFFFF) offset = o; }
        }
        if (offset < 0) return;
        var entry = entriesStart + (int)offset;
        var entryFlags = U16(b, entry + 2);
        byte dataType;
        uint data;
        if ((entryFlags & 0x0008) != 0) { dataType = (byte)(entryFlags >> 8); data = U32(b, entry + 4); }   // compact entry
        else if ((entryFlags & 0x0001) != 0) return;                                                         // a style or array
        else { var value = entry + U16(b, entry); dataType = b[value + 3]; data = U32(b, value + 4); }
        if (dataType == 0x03 && data < values.Length) found.Add(new ResourceFile(values[data], density, null));
        else if (dataType == 0x01) found.Add(new ResourceFile(null, density, data));
    }
}
