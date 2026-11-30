using System.Globalization;

namespace FastShare.Windows.Ui;

/// <summary>
/// Sizes and speeds in one unit: 1 MB = 1,000,000 bytes, as the speed (MB/s), Android and Quick Share use. Dividing
/// sizes by 1024 made a 1.05 GB file read "1000.0 MB" beside a speed that didn't add up. The phone uses the same rules
/// (model/Sizes.kt).
/// </summary>
public static class Sizes
{
    /// <summary>"999 B", "1.5 KB", "125.8 MB", "1.05 GB", "12.3 GB".</summary>
    public static string Format(long bytes) => bytes switch
    {
        < 1_000 => $"{Math.Max(0, bytes)} B",
        // Each limit is where rounding would show the next unit ("1000.0 KB"), so the unit is picked after rounding.
        < 999_950 => string.Format(CultureInfo.InvariantCulture, "{0:0.0} KB", bytes / 1e3),
        < 999_950_000 => string.Format(CultureInfo.InvariantCulture, "{0:0.0} MB", bytes / 1e6),
        < 9_995_000_000 => string.Format(CultureInfo.InvariantCulture, "{0:0.00} GB", bytes / 1e9),
        < 999_950_000_000 => string.Format(CultureInfo.InvariantCulture, "{0:0.0} GB", bytes / 1e9),
        _ => string.Format(CultureInfo.InvariantCulture, "{0:0.00} TB", bytes / 1e12),
    };

    /// <summary>
    /// The average shown beside the size and time, so size / time = average. A fresh transfer counts the whole file (the
    /// first progress report comes after the first piece); a resumed one counts only the bytes that moved.
    /// </summary>
    public static double AverageMegabytesPerSecond(long totalBytes, long movedBytes, double seconds)
    {
        if (seconds <= 0) return 0;
        var counted = totalBytes > 0 && movedBytes >= totalBytes * 0.98 ? totalBytes : movedBytes;
        return counted / 1e6 / seconds;
    }
}
