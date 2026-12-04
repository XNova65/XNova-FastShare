using System.Globalization;

namespace FastShare.Windows.Ui;

/// <summary>
/// The speed and time a finished transfer shows, by the phone's rule (DoneSummary.kt): timed from the first byte to the
/// last, never counting the wait for the other side to Accept. Too quick to time fairly: "Under 1 s" and no speed,
/// rather than "0.0 MB/s".
/// </summary>
internal static class DoneNumbers
{
    public const string UnderASecond = "Under 1 s";

    /// <summary>From this size up a sub-second transfer is timed well enough for its speed to mean something.</summary>
    public const long TimedBytes = 8_000_000;

    /// <summary>
    /// The numbers for [bytes] sent or received. [window] is first byte to last byte from the progress reports, used
    /// whenever it covers the whole transfer, however short; [wholeSeconds] (which includes connecting and waiting
    /// for Accept) only when there is no such window. Speed is null when it isn't worth showing.
    /// </summary>
    public static (string? Speed, string Time) For(long bytes, double? wholeSeconds, (double Seconds, long Moved, long Total)? window)
    {
        double? seconds = wholeSeconds;
        var moved = bytes;
        if (window is { } w && w.Total == bytes && w.Seconds >= 0) { seconds = w.Seconds; moved = w.Moved; }
        if (seconds is not { } s) return (null, "–");
        var average = s > 0.05 ? Sizes.AverageMegabytesPerSecond(bytes, moved, s) : 0;
        var speed = average.ToString("0.0", CultureInfo.InvariantCulture) is var text && text != "0.0" ? $"{text} MB/s" : null;
        if (s < 1) return (bytes >= TimedBytes ? speed : null, UnderASecond);
        return (speed, s.ToString("0.0", CultureInfo.InvariantCulture) + " s");
    }
}
