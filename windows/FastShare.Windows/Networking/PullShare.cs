using System.IO;

namespace FastShare.Windows.Networking;

/// <summary>One item in a folder the PC shares with a paired phone.</summary>
public sealed record PullEntry(string Name, bool IsFolder, long Size, long Modified);

public sealed record BrowseRequestMessage(string Type, string Path);

public sealed record BrowseResultMessage(string Type, string Path, IReadOnlyList<PullEntry> Entries, bool Truncated, bool CanChange = false);

public sealed record PullRequestMessage(string Type, string Path);

public sealed record PullResultMessage(string Type, bool Accepted, int FileCount, long TotalBytes);

public sealed record ThumbRequestMessage(string Type, string Path, int Size);

/// <summary>Action is "rename" (Path becomes NewName), "delete" (to the Recycle Bin), "mkdir" (NewName inside folder Path) or "writeText".</summary>
public sealed record ChangeRequestMessage(string Type, string Action, string Path, string? NewName, string? Text);

public sealed record ChangeResultMessage(string Type, bool Ok, string? Message);

public sealed record TextRequestMessage(string Type, string Path);

/// <summary>Asks for [Length] bytes of a shared picture starting at [Offset] (the phone edits the whole picture, not a preview).</summary>
public sealed record ReadRequestMessage(string Type, string Path, long Offset, int Length);

public sealed record ReadResponseMessage(string Type, long Total, string Data);

/// <summary>
/// One piece of an edited picture. [Path] is the folder it goes in, [Name] what to call it, [UploadId] ties the pieces together,
/// [Replace] (optional) is the picture it replaces, which goes to the Recycle Bin first.
/// </summary>
public sealed record PutRequestMessage(string Type, string Path, string Name, string UploadId, long Offset, string Data, bool Final, string? Replace);

public sealed record PutResultMessage(string Type, bool Ok, string? Message, string? Name);

public sealed record TextResponseMessage(string Type, string Text);

/// <summary>[Data] is a base64 JPEG, or null when the file has no real preview (the phone then shows its own badge).</summary>
public sealed record ThumbResponseMessage(string Type, string? Data);

/// <summary>
/// "Pull from PC": folders the person chose to share can be browsed from a paired phone, which asks for a file and has
/// this PC send it like any other transfer. Nothing is shared unless a folder was added, and only paired phones can ask.
/// Paths are virtual: the top level lists the shared folders by name, and "Documents/Reports/a.pdf" is inside "Documents".
/// </summary>
public sealed class PullShare
{
    public const int MaxEntries = 2000;
    public const int MaxFiles = 10_000;

    private readonly Func<IReadOnlyList<string>> _roots;

    private readonly Func<IReadOnlyList<string>> _writable;

    /// <param name="writableFolders">The shared folders where a paired phone may also change files. Empty by default: browsing only.</param>
    public PullShare(Func<IReadOnlyList<string>> sharedFolders, Func<IReadOnlyList<string>>? writableFolders = null)
    {
        _roots = sharedFolders;
        _writable = writableFolders ?? (() => []);
    }

    public const int MaxTextBytes = 128 * 1024; // escaped in JSON this still fits in one 1 MiB message
    /// <summary>Bigger than this may not fit in the Recycle Bin, and Windows would then delete it for good without asking.</summary>
    public const long MaxRecycleBytes = 2L * 1024 * 1024 * 1024;

    private static readonly HashSet<string> TextExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".txt", ".md", ".log", ".csv", ".json", ".xml", ".yml", ".yaml", ".ini", ".cfg", ".conf", ".html", ".css", ".js", ".ts",
        ".kt", ".cs", ".py", ".java", ".sh", ".bat", ".ps1", ".sql", ".toml", ".srt",
    };

    /// <summary>Moves a file or folder to the Recycle Bin. Replaceable so a test doesn't touch the real bin.</summary>
    public Func<string, bool, bool> Recycle { get; set; } = RecycleBin.Send;

    /// <summary>True when a paired phone may change files in the shared folder that [virtualPath] is inside.</summary>
    public bool CanChange(string virtualPath)
    {
        var segments = Split(virtualPath);
        if (segments is null || segments.Length == 0) return false;
        var root = Roots().FirstOrDefault(item => string.Equals(item.Name, segments[0], StringComparison.OrdinalIgnoreCase));
        return root.Path is not null && IsWritable(root.Path);
    }

    private bool IsWritable(string rootPath) => _writable().Any(item =>
    {
        try { return string.Equals(System.IO.Path.GetFullPath(item).TrimEnd(System.IO.Path.DirectorySeparatorChar), rootPath, StringComparison.OrdinalIgnoreCase); }
        catch (Exception error) when (error is ArgumentException or NotSupportedException or PathTooLongException) { return false; }
    });

    public const int ChunkBytes = 384 * 1024;
    public const long MaxImageBytes = 60L * 1024 * 1024;

    private static readonly HashSet<string> ImageExtensions = new(StringComparer.OrdinalIgnoreCase) { ".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif" };

    /// <summary>Part of a shared picture, for the phone to edit. Null if it isn't a shared picture of a sensible size.</summary>
    public (long Total, byte[] Data)? ReadChunk(string virtualPath, long offset, int length)
    {
        var file = ResolveFile(virtualPath);
        if (file is null || !ImageExtensions.Contains(System.IO.Path.GetExtension(file)) || offset < 0) return null;
        try
        {
            using var stream = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            if (stream.Length > MaxImageBytes || offset > stream.Length) return null;
            stream.Seek(offset, SeekOrigin.Begin);
            var buffer = new byte[Math.Min(Math.Clamp(length, 1, ChunkBytes), stream.Length - offset)];
            var read = 0;
            while (read < buffer.Length)
            {
                var n = stream.Read(buffer, read, buffer.Length - read);
                if (n == 0) break;
                read += n;
            }
            return (stream.Length, read == buffer.Length ? buffer : buffer[..read]);
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
    }

    /// <summary>
    /// Receives an edited picture in pieces, in order, into a hidden side file, and puts it in place only when it is complete
    /// and really is a picture. By default it becomes a new file beside the original; with [replace] the original goes to the
    /// Recycle Bin first, so it can be restored. Only inside a shared folder that allows changes.
    /// </summary>
    public (bool Ok, string? Message, string? Name) Put(string folderPath, string name, string uploadId, long offset, byte[] data, bool final, string? replace)
    {
        var segments = Split(folderPath);
        if (segments is null || segments.Length == 0) return (false, "That isn't a shared folder.", null);
        var roots = Roots();
        var root = roots.FirstOrDefault(item => string.Equals(item.Name, segments[0], StringComparison.OrdinalIgnoreCase));
        if (root.Path is null) return (false, "That isn't a shared folder.", null);
        if (!IsWritable(root.Path)) return (false, "Changing files isn't allowed in this folder. Turn it on in FastShare on the PC.", null);
        var folder = ResolveInside(roots, segments);
        if (folder is null || !Directory.Exists(folder)) return (false, "That folder isn't there any more.", null);
        var clean = CleanName(name);
        if (clean is null || !ImageExtensions.Contains(System.IO.Path.GetExtension(clean))) return (false, "That name can't be used for a picture.", null);
        if (uploadId.Length is < 8 or > 32 || !uploadId.All(c => char.IsAsciiHexDigitLower(c))) return (false, "Bad upload.", null);
        if (data.Length > ChunkBytes + 1024) return (false, "That piece is too big.", null);

        var temp = System.IO.Path.Combine(folder, ".fastshare-upload-" + uploadId + ".part");
        try
        {
            if (offset == 0)
            {
                foreach (var old in Directory.EnumerateFiles(folder, ".fastshare-upload-*.part"))
                    if (File.GetLastWriteTimeUtc(old) < DateTime.UtcNow.AddDays(-1) || old == temp) File.Delete(old);
                File.WriteAllBytes(temp, []);
                File.SetAttributes(temp, FileAttributes.Hidden);
            }
            else if (!File.Exists(temp) || new FileInfo(temp).Length != offset) return (false, "The upload got out of order. Try again.", null);

            if (offset + data.Length > MaxImageBytes) { File.Delete(temp); return (false, "That picture is too big to save from the phone.", null); }
            using (var stream = new FileStream(temp, FileMode.Append, FileAccess.Write)) stream.Write(data);
            if (!final) return (true, null, null);

            if (!LooksLikeAPicture(temp)) { File.Delete(temp); return (false, "That isn't a picture.", null); }
            string destination;
            if (replace is not null)
            {
                var original = ResolveInside(roots, Split(replace) ?? [""]);
                if (original is null || !File.Exists(original) || IsHiddenOrSystem(original) ||
                    !string.Equals(System.IO.Path.GetDirectoryName(original), folder, StringComparison.OrdinalIgnoreCase) ||
                    !ImageExtensions.Contains(System.IO.Path.GetExtension(original)))
                { File.Delete(temp); return (false, "The picture to replace isn't there any more.", null); }
                if (!Recycle(original, false) || File.Exists(original)) { File.Delete(temp); return (false, "Windows couldn't move the original to the Recycle Bin.", null); }
                destination = original;
            }
            else
            {
                destination = System.IO.Path.Combine(folder, clean);
                var stem = System.IO.Path.GetFileNameWithoutExtension(clean);
                var extension = System.IO.Path.GetExtension(clean);
                for (var index = 2; File.Exists(destination) || Directory.Exists(destination); index++)
                    destination = System.IO.Path.Combine(folder, $"{stem} ({index}){extension}");
            }
            File.Move(temp, destination);
            File.SetAttributes(destination, FileAttributes.Normal);
            return (true, null, System.IO.Path.GetFileName(destination));
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            try { File.Delete(temp); } catch (Exception) { /* nothing more to do */ }
            return (false, "Windows wouldn't allow that: " + error.Message, null);
        }
    }

    /// <summary>The first bytes of a JPEG, PNG, GIF, WebP or BMP file.</summary>
    private static bool LooksLikeAPicture(string path)
    {
        var head = new byte[12];
        using var stream = File.OpenRead(path);
        if (stream.Read(head, 0, head.Length) < 12) return false;
        return head is [0xFF, 0xD8, 0xFF, ..] || head is [0x89, 0x50, 0x4E, 0x47, ..] || head is [0x47, 0x49, 0x46, 0x38, ..] ||
               head is [0x42, 0x4D, ..] || (head is [0x52, 0x49, 0x46, 0x46, _, _, _, _, 0x57, 0x45, 0x42, 0x50]);
    }

    /// <summary>A file's text for the phone to show and edit, or null if it isn't a small shared text file.</summary>
    public string? ReadText(string virtualPath)
    {
        var file = ResolveFile(virtualPath);
        if (file is null || !TextExtensions.Contains(System.IO.Path.GetExtension(file))) return null;
        try
        {
            if (new FileInfo(file).Length > MaxTextBytes) return null;
            return File.ReadAllText(file);
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
    }

    /// <summary>Does one change for a paired phone. Only inside a shared folder that allows changes; never the folder itself.</summary>
    public (bool Ok, string? Message) Change(string action, string virtualPath, string? newName, string? text)
    {
        var segments = Split(virtualPath);
        if (segments is null || segments.Length == 0) return (false, "That isn't a shared folder.");
        var roots = Roots();
        var root = roots.FirstOrDefault(item => string.Equals(item.Name, segments[0], StringComparison.OrdinalIgnoreCase));
        if (root.Path is null) return (false, "That isn't a shared folder.");
        if (!IsWritable(root.Path)) return (false, "Changing files isn't allowed in this folder. Turn it on in FastShare on the PC.");
        var target = ResolveInside(roots, segments);
        if (target is null) return (false, "That isn't inside the shared folder.");
        try
        {
            switch (action)
            {
                case "mkdir":
                {
                    if (!Directory.Exists(target)) return (false, "That folder isn't there any more.");
                    var name = CleanName(newName);
                    if (name is null) return (false, "That name can't be used.");
                    var created = System.IO.Path.Combine(target, name);
                    if (File.Exists(created) || Directory.Exists(created)) return (false, "Something with that name is already here.");
                    Directory.CreateDirectory(created);
                    return (true, null);
                }
                case "rename":
                {
                    if (segments.Length < 2) return (false, "The shared folder itself can't be renamed here.");
                    if (IsHiddenOrSystem(target)) return (false, "That can't be changed.");
                    var name = CleanName(newName);
                    if (name is null) return (false, "That name can't be used.");
                    var to = System.IO.Path.Combine(System.IO.Path.GetDirectoryName(target)!, name);
                    if (string.Equals(to, target, StringComparison.Ordinal)) return (true, null);
                    // A different spelling of the same name (only the capitals changed) is allowed; another item is not.
                    if ((File.Exists(to) || Directory.Exists(to)) && !string.Equals(to, target, StringComparison.OrdinalIgnoreCase))
                        return (false, "Something with that name is already here.");
                    if (File.Exists(target)) File.Move(target, to);
                    else if (Directory.Exists(target)) Directory.Move(target, to);
                    else return (false, "That isn't there any more.");
                    return (true, null);
                }
                case "delete":
                {
                    if (segments.Length < 2) return (false, "The shared folder itself can't be deleted here.");
                    if (IsHiddenOrSystem(target)) return (false, "That can't be changed.");
                    var isFolder = Directory.Exists(target);
                    if (!isFolder && !File.Exists(target)) return (false, "That isn't there any more.");
                    if (SizeOf(target, isFolder) > MaxRecycleBytes)
                        return (false, "That is too big for the Recycle Bin. Delete it on the PC if you want it gone.");
                    return Recycle(target, isFolder) && !(File.Exists(target) || Directory.Exists(target))
                        ? (true, null) : (false, "Windows couldn't move that to the Recycle Bin.");
                }
                case "writeText":
                {
                    if (segments.Length < 2 || !File.Exists(target) || !TextExtensions.Contains(System.IO.Path.GetExtension(target)))
                        return (false, "That isn't a text file.");
                    if (IsHiddenOrSystem(target)) return (false, "That can't be changed.");
                    var bytes = new System.Text.UTF8Encoding(false).GetBytes(text ?? "");
                    if (bytes.Length > MaxTextBytes) return (false, "That text is too long to save from the phone.");
                    // Written beside the file and swapped in, so a failure halfway never leaves a half-written file.
                    var temp = target + ".fastshare-tmp";
                    File.WriteAllBytes(temp, bytes);
                    File.Replace(temp, target, null);
                    return (true, null);
                }
                default:
                    return (false, "Unknown change.");
            }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return (false, "Windows wouldn't allow that: " + error.Message);
        }
    }

    private static string? CleanName(string? name)
    {
        var trimmed = (name ?? "").Trim().TrimEnd('.', ' ');
        if (trimmed.Length is 0 or > 120 || trimmed is "." or "..") return null;
        if (trimmed.IndexOfAny(System.IO.Path.GetInvalidFileNameChars()) >= 0) return null;
        // Names Windows reserves (CON, NUL, COM1...) would hit a device, not make a file.
        var stem = trimmed.Split('.')[0].ToUpperInvariant();
        if (stem is "CON" or "PRN" or "AUX" or "NUL" || (stem.Length == 4 && (stem.StartsWith("COM") || stem.StartsWith("LPT")) && char.IsDigit(stem[3])))
            return null;
        return trimmed;
    }

    private static bool IsHiddenOrSystem(string path)
    {
        try { return (File.GetAttributes(path) & (FileAttributes.Hidden | FileAttributes.System)) != 0; }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return true; }
    }

    private static long SizeOf(string path, bool isFolder)
    {
        if (!isFolder) return new FileInfo(path).Length;
        long total = 0;
        foreach (var file in new DirectoryInfo(path).EnumerateFiles("*", new EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true }))
            if ((total += file.Length) > MaxRecycleBytes) break;
        return total;
    }

    /// <summary>Starts sending files to a paired phone. Set by the app; the files go the usual way (fast link, resume, verified).</summary>
    public Func<TrustedDevice, IReadOnlyList<string>, IReadOnlyDictionary<string, string>, Task>? Send { get; set; }

    /// <summary>Makes a JPEG preview of a file ([path], about [size] pixels across), or null if it has none. Set by the app.</summary>
    public Func<string, int, Task<byte[]?>>? Thumbnail { get; set; }

    /// <summary>The one shared file a virtual path stands for, or null if it is not a file inside a shared folder.</summary>
    public string? ResolveFile(string virtualPath)
    {
        var segments = Split(virtualPath);
        if (segments is null || segments.Length < 2) return null;
        var path = ResolveInside(Roots(), segments);
        return path is not null && File.Exists(path) ? path : null;
    }

    /// <summary>The shared folders that exist right now, each under a unique display name.</summary>
    private List<(string Name, string Path)> Roots()
    {
        var result = new List<(string, string)>();
        var used = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var root in _roots())
        {
            string full;
            try { full = System.IO.Path.GetFullPath(root).TrimEnd(System.IO.Path.DirectorySeparatorChar); }
            catch (Exception error) when (error is ArgumentException or NotSupportedException or PathTooLongException) { continue; }
            if (!Directory.Exists(full)) continue;
            var name = System.IO.Path.GetFileName(full);
            if (name.Length == 0) name = full.Replace(":", "").Replace("\\", "");
            var unique = name;
            for (var index = 2; !used.Add(unique); index++) unique = $"{name} ({index})";
            result.Add((unique, full));
        }
        return result;
    }

    /// <summary>What is inside a virtual path ("" is the list of shared folders), or null if there is no such folder.</summary>
    public (IReadOnlyList<PullEntry> Entries, bool Truncated)? List(string virtualPath)
    {
        var roots = Roots();
        var segments = Split(virtualPath);
        if (segments is null) return null;
        if (segments.Length == 0)
            return (roots.Select(root => new PullEntry(root.Name, true, 0, Modified(root.Path))).ToList(), false);
        var directory = ResolveInside(roots, segments);
        if (directory is null || !Directory.Exists(directory)) return null;

        var entries = new List<PullEntry>();
        var truncated = false;
        try
        {
            foreach (var info in new DirectoryInfo(directory).EnumerateFileSystemInfos())
            {
                // Hidden and system items, and links that could lead outside the shared folder, are never listed.
                if ((info.Attributes & (FileAttributes.Hidden | FileAttributes.System | FileAttributes.ReparsePoint)) != 0) continue;
                if (entries.Count >= MaxEntries) { truncated = true; break; }
                var isFolder = (info.Attributes & FileAttributes.Directory) != 0;
                entries.Add(new PullEntry(info.Name, isFolder, isFolder ? 0 : ((FileInfo)info).Length,
                    new DateTimeOffset(info.LastWriteTimeUtc).ToUnixTimeSeconds()));
            }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
        return (entries.OrderByDescending(entry => entry.IsFolder).ThenBy(entry => entry.Name, StringComparer.CurrentCultureIgnoreCase).ToList(), truncated);
    }

    /// <summary>The files a virtual path stands for (one file, or everything inside a folder), or null if it isn't shared.</summary>
    public (List<string> Files, Dictionary<string, string> Folders)? Resolve(string virtualPath)
    {
        var segments = Split(virtualPath);
        if (segments is null || segments.Length == 0) return null;
        var path = ResolveInside(Roots(), segments);
        if (path is null) return null;
        if (File.Exists(path)) return ([path], []);
        if (!Directory.Exists(path)) return null;
        // Links inside a shared folder are skipped, like in the listing.
        var (files, folders) = Client.ExpandSelectionNoLinks(path);
        return files.Count is > 0 and <= MaxFiles ? (files, folders) : null;
    }

    private static string[]? Split(string virtualPath)
    {
        var segments = virtualPath.Replace('\\', '/').Split('/', StringSplitOptions.RemoveEmptyEntries);
        // No ".." or drive letters or other tricks: every segment must be a plain name.
        foreach (var segment in segments)
            if (segment is "." or ".." || segment.IndexOfAny(System.IO.Path.GetInvalidFileNameChars()) >= 0 || segment.Trim().Length == 0)
                return null;
        return segments;
    }

    /// <summary>The real path for segments inside a shared folder, or null if it would leave it or pass through a link.</summary>
    private static string? ResolveInside(List<(string Name, string Path)> roots, string[] segments)
    {
        var root = roots.FirstOrDefault(item => string.Equals(item.Name, segments[0], StringComparison.OrdinalIgnoreCase));
        if (root.Path is null) return null;
        var current = root.Path;
        foreach (var segment in segments.Skip(1))
        {
            current = System.IO.Path.Combine(current, segment);
            FileAttributes attributes;
            try { attributes = File.GetAttributes(current); }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
            if ((attributes & FileAttributes.ReparsePoint) != 0) return null;
        }
        var full = System.IO.Path.GetFullPath(current);
        var prefix = root.Path + System.IO.Path.DirectorySeparatorChar;
        return full.Equals(root.Path, StringComparison.OrdinalIgnoreCase) || full.StartsWith(prefix, StringComparison.OrdinalIgnoreCase) ? full : null;
    }

    private static long Modified(string path)
    {
        try { return new DateTimeOffset(Directory.GetLastWriteTimeUtc(path)).ToUnixTimeSeconds(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return 0; }
    }

    private static class Client
    {
        /// <summary>Every file inside a folder with its relative folder, skipping hidden, system and linked items.</summary>
        public static (List<string> Files, Dictionary<string, string> Folders) ExpandSelectionNoLinks(string folder)
        {
            var files = new List<string>();
            var folders = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            var parent = System.IO.Path.GetDirectoryName(folder.TrimEnd(System.IO.Path.DirectorySeparatorChar)) ?? folder;
            var options = new EnumerationOptions
            {
                RecurseSubdirectories = true,
                IgnoreInaccessible = true,
                AttributesToSkip = FileAttributes.Hidden | FileAttributes.System | FileAttributes.ReparsePoint,
            };
            foreach (var file in Directory.EnumerateFiles(folder, "*", options))
            {
                if (files.Count > MaxFiles) break;
                files.Add(file);
                folders[file] = System.IO.Path.GetRelativePath(parent, System.IO.Path.GetDirectoryName(file)!).Replace('\\', '/');
            }
            return (files, folders);
        }
    }
}
