namespace FastShare.Windows.Networking;

/// <summary>
/// "Receive from anyone for a while". With "Only my devices" on, strangers are turned away; this is a door the person opens on purpose
/// for 2, 10 or 30 minutes, and that closes by itself. While it is open anyone nearby may send, but the person still decides about every
/// file (the accept prompt and its limits are unchanged). With "Only my devices" off nothing changes: strangers are already asked about.
/// </summary>
public sealed class ReceiveWindow
{
    public static readonly int[] OfferedMinutes = [2, 10, 30];
    public const int DefaultMinutes = 10;

    private readonly Func<DateTimeOffset> _now;
    private long _openUntilTicks;

    public ReceiveWindow(Func<DateTimeOffset>? now = null) => _now = now ?? (() => DateTimeOffset.UtcNow);

    /// <summary>When it closes, or null while it is shut.</summary>
    public DateTimeOffset? OpenUntil
    {
        get
        {
            var ticks = Interlocked.Read(ref _openUntilTicks);
            if (ticks == 0) return null;
            var until = new DateTimeOffset(ticks, TimeSpan.Zero);
            return until > _now() ? until : null;
        }
    }

    public bool IsOpen => Interlocked.Read(ref _openUntilTicks) is var ticks && ticks != 0 && new DateTimeOffset(ticks, TimeSpan.Zero) > _now();

    public TimeSpan Remaining => IsOpen ? new DateTimeOffset(Interlocked.Read(ref _openUntilTicks), TimeSpan.Zero) - _now() : TimeSpan.Zero;

    /// <summary>Opens it for the minutes given; only 2, 10 and 30 are offered, anything else becomes 10. Opening again restarts the countdown.</summary>
    public void Open(int minutes)
    {
        var allowed = Array.IndexOf(OfferedMinutes, minutes) >= 0 ? minutes : DefaultMinutes;
        Interlocked.Exchange(ref _openUntilTicks, (_now() + TimeSpan.FromMinutes(allowed)).UtcTicks);
    }

    public void Close() => Interlocked.Exchange(ref _openUntilTicks, 0);

    /// <summary>True when a sender that is not paired should be turned away.</summary>
    public bool RefusesStrangers(bool onlyMyDevices) => onlyMyDevices && !IsOpen;
}
