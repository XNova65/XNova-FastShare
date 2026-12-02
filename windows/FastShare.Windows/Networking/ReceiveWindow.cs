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

    private volatile int _openedMinutes;

    /// <summary>The minutes it was last opened for, so a picker can show which choice is running; 0 after it is closed.</summary>
    public int OpenedMinutes => _openedMinutes;

    /// <summary>Opens it for the minutes given; only 2, 10 and 30 are offered, anything else becomes 10. Opening again restarts the countdown.</summary>
    public void Open(int minutes)
    {
        var allowed = Array.IndexOf(OfferedMinutes, minutes) >= 0 ? minutes : DefaultMinutes;
        _openedMinutes = allowed;
        Interlocked.Exchange(ref _openUntilTicks, (_now() + TimeSpan.FromMinutes(allowed)).UtcTicks);
    }

    public void Close()
    {
        _openedMinutes = 0;
        Interlocked.Exchange(ref _openUntilTicks, 0);
    }

    /// <summary>True when a sender that is not paired should be turned away.</summary>
    public bool RefusesStrangers(bool onlyMyDevices) => onlyMyDevices && !IsOpen;
}

/// <summary>
/// The five answers to "who can send to me without being paired": nobody (only my devices), anyone for 2, 10 or 30 minutes, or anyone
/// until the person switches it off. The person still decides about every file in each case.
/// </summary>
public enum ReceiveChoice { OnlyMyDevices, TwoMinutes, TenMinutes, ThirtyMinutes, Always }

public static class ReceiveChoices
{
    /// <summary>
    /// "Only my devices" is the saved setting; the timed door only matters while it is on. So the timed choices turn it on and open the
    /// door, while Always turns it off (strangers are then asked about, never turned away) and closes the door.
    /// </summary>
    public static void Apply(this ReceiveChoice choice, ReceiveWindow window, Action<bool> setOnlyMyDevices)
    {
        setOnlyMyDevices(choice != ReceiveChoice.Always);
        if (choice.Minutes() is { } minutes) window.Open(minutes);
        else window.Close();
    }

    /// <summary>The choice in force right now.</summary>
    public static ReceiveChoice Current(bool onlyMyDevices, ReceiveWindow window)
    {
        if (!onlyMyDevices) return ReceiveChoice.Always;
        if (!window.IsOpen) return ReceiveChoice.OnlyMyDevices;
        return window.OpenedMinutes switch
        {
            2 => ReceiveChoice.TwoMinutes,
            10 => ReceiveChoice.TenMinutes,
            30 => ReceiveChoice.ThirtyMinutes,
            _ => ReceiveChoice.OnlyMyDevices,
        };
    }

    /// <summary>How long the door stays open for a timed choice; null for the two that do not open it.</summary>
    public static int? Minutes(this ReceiveChoice choice) => choice switch
    {
        ReceiveChoice.TwoMinutes => 2,
        ReceiveChoice.TenMinutes => 10,
        ReceiveChoice.ThirtyMinutes => 30,
        _ => null,
    };
}
