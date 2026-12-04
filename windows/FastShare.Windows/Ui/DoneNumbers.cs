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
        // Nothing moved (every file empty): no time to show and no speed.
        if (bytes == 0) return (null, UnderASecond);
        double? seconds = wholeSeconds;
        var moved = bytes;
        if (window is { } w && w.Total == bytes && w.Seconds >= 0) { seconds = w.Seconds; moved = w.Moved; }
        if (seconds is not { } s) return (null, "–");
        // A sub-second window that missed most of the bytes (it opened late) can't give a fair speed.
        var fair = s >= 1 || moved >= bytes * MostOfTheBytes;
        var average = s > 0.05 && fair ? Sizes.AverageMegabytesPerSecond(bytes, moved, s) : 0;
        var speed = average.ToString("0.0", CultureInfo.InvariantCulture) is var text && text != "0.0" ? $"{text} MB/s" : null;
        if (s < 1) return (bytes >= TimedBytes ? speed : null, UnderASecond);
        return (speed, s.ToString("0.0", CultureInfo.InvariantCulture) + " s");
    }

    /// <summary>The seconds the done screen shows for [bytes], so History records the same time.</summary>
    public static double? Seconds(long bytes, double? wholeSeconds, (double Seconds, long Moved, long Total)? window) =>
        bytes == 0 ? 0 : window is { } w && w.Total == bytes && w.Seconds >= 0 ? w.Seconds : wholeSeconds;

    /// <summary>How much of a transfer a short window must have seen for its speed to be shown.</summary>
    private const double MostOfTheBytes = 0.9;
}

/// <summary>
/// First byte to last byte, from the transfer's progress reports: the window the done screen and History time a
/// transfer by. A new window starts at the first report after a reset or after the last one ended.
/// </summary>
internal sealed class ByteWindow(Func<double> now)
{
    private double? _start;
    private long _startBytes;

    public ByteWindow() : this(MonotonicSeconds) { }

    private static double MonotonicSeconds() => System.Diagnostics.Stopwatch.GetTimestamp() / (double)System.Diagnostics.Stopwatch.Frequency;

    /// <summary>The latest window: seconds since it started, bytes moved in it, and the transfer's total.</summary>
    public (double Seconds, long Moved, long Total)? Last { get; private set; }

    /// <summary>True while a window is open (started and not yet at the total).</summary>
    public bool Running => _start is not null;

    public void Reset()
    {
        _start = null;
        Last = null;
    }

    public void Report(long completed, long total)
    {
        if (_start is null)
        {
            // The receiver's ack after the last byte repeats the full total: the transfer ended, nothing new started.
            if (total > 0 && completed >= total && Last?.Total == total) return;
            _start = now();
            _startBytes = completed;
        }
        Last = (now() - _start.Value, completed - _startBytes, total);
        if (total > 0 && completed >= total) _start = null;
    }
}
