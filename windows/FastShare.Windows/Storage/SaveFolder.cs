using System.IO;

namespace FastShare.Windows.Storage;

/// <summary>Decides which folder a received file is saved in: photos and videos can go to Pictures and Videos.</summary>
public static class SaveFolder
{
    private static readonly HashSet<string> PictureExtensions = new(StringComparer.OrdinalIgnoreCase)
        { ".jpg", ".jpeg", ".png", ".heic", ".heif", ".webp", ".gif" };

    private static readonly HashSet<string> VideoExtensions = new(StringComparer.OrdinalIgnoreCase)
        { ".mp4", ".mov", ".mkv", ".webm", ".3gp" };

    /// <summary>Where a batch will be saved, in words, for the accept prompt. [downloads] is the folder chosen in Settings.</summary>
    public static string Describe(IEnumerable<(string Name, string? Folder)> files, bool mediaToLibraries, string downloads)
    {
        var list = files.ToList();
        var media = mediaToLibraries ? list.Count(file => string.IsNullOrWhiteSpace(file.Folder) && (IsPicture(file.Name) || IsVideo(file.Name))) : 0;
        if (media == 0) return downloads;
        return media == list.Count ? "your Pictures and Videos folders" : $"{downloads} and your Pictures and Videos folders";
    }

    /// <summary>The existing folder a saved file is in, or null when the path is unknown or the folder is gone.</summary>
    public static string? FolderOf(string? savedPath)
    {
        var folder = string.IsNullOrWhiteSpace(savedPath) ? null : Path.GetDirectoryName(savedPath);
        return folder is not null && Directory.Exists(folder) ? folder : null;
    }

    public static bool IsPicture(string name) => PictureExtensions.Contains(Path.GetExtension(name));

    public static bool IsVideo(string name) => VideoExtensions.Contains(Path.GetExtension(name));

    /// <summary>
    /// The folder a file is saved in: Pictures\FastShare for a photo and Videos\FastShare for a video when [mediaToLibraries] is on,
    /// otherwise [downloads]. A file inside a sent folder always stays under [downloads], so the folder keeps its structure.
    /// [pictures] and [videos] default to the user's own folders and exist so tests need not touch them.
    /// </summary>
    public static string For(string name, bool mediaToLibraries, string downloads, string? folder = null,
        string? pictures = null, string? videos = null)
    {
        if (!mediaToLibraries || !string.IsNullOrWhiteSpace(folder)) return downloads;
        if (IsPicture(name))
            return Path.Combine(pictures ?? Environment.GetFolderPath(Environment.SpecialFolder.MyPictures), "FastShare");
        if (IsVideo(name))
            return Path.Combine(videos ?? Environment.GetFolderPath(Environment.SpecialFolder.MyVideos), "FastShare");
        return downloads;
    }
}
