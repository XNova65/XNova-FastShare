using System.IO;
using System.Text.Json;

namespace FastShare.Windows.Background;

/// <summary>One finished transfer, for the History page. Names, sizes and where the files are; never their contents.</summary>
public sealed record HistoryEntry(DateTime Time, bool Received, string Peer, IReadOnlyList<string> Paths, long Bytes, double? Seconds);

/// <summary>What the History page's filter chips show.</summary>
public enum HistoryFilter { All, Photos, Received, Sent }

/// <summary>A small private log of finished transfers, newest first (the last 200).</summary>
public static class History
{
    private const int Limit = 200;
    private static readonly string FilePath = Path.Combine(AppData.Root, "history.json");
    private static readonly object Gate = new();
    private static List<HistoryEntry>? _entries;

    /// <summary>Raised (on any thread) when an entry is added.</summary>
    public static event Action? Changed;

    public static IReadOnlyList<HistoryEntry> All
    {
        get { lock (Gate) return [.. Load()]; }
    }

    public static void Add(HistoryEntry entry)
    {
        lock (Gate)
        {
            var list = Load();
            list.Insert(0, entry with { Paths = [.. entry.Paths.Take(500)] });
            if (list.Count > Limit) list.RemoveRange(Limit, list.Count - Limit);
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
                File.WriteAllText(FilePath, JsonSerializer.Serialize(list));
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't save history", error); }
        }
        Changed?.Invoke();
    }

    private static readonly HashSet<string> ImageExtensions = new(StringComparer.OrdinalIgnoreCase) { ".jpg", ".jpeg", ".png", ".heic", ".heif", ".webp", ".gif" };

    /// <summary>Entries whose file name or device name contains <paramref name="query"/> (ignoring case), narrowed by <paramref name="kind"/>.</summary>
    public static IReadOnlyList<HistoryEntry> Filter(IEnumerable<HistoryEntry> entries, string? query, HistoryFilter kind)
    {
        var needle = (query ?? "").Trim();
        return [.. entries.Where(entry =>
            (kind switch
            {
                HistoryFilter.Photos => entry.Paths.Any(path => ImageExtensions.Contains(Path.GetExtension(path))),
                HistoryFilter.Received => entry.Received,
                HistoryFilter.Sent => !entry.Received,
                _ => true,
            })
            && (needle.Length == 0
                || entry.Peer.Contains(needle, StringComparison.OrdinalIgnoreCase)
                || entry.Paths.Any(path => Path.GetFileName(path).Contains(needle, StringComparison.OrdinalIgnoreCase))))];
    }

    private static List<HistoryEntry> Load()
    {
        if (_entries is not null) return _entries;
        try { _entries = File.Exists(FilePath) ? JsonSerializer.Deserialize<List<HistoryEntry>>(File.ReadAllText(FilePath)) ?? [] : []; }
        catch (Exception error) when (error is IOException or JsonException or UnauthorizedAccessException) { AppLog.Warn("History was unreadable; starting a new one", error); _entries = []; }
        return _entries;
    }
}
