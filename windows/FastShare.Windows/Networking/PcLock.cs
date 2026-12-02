using System.Runtime.InteropServices;
using FastShare.Protocol;

namespace FastShare.Windows.Networking;

/// <summary>Locks Windows. Behind an interface so tests never lock the PC they run on.</summary>
public interface IWorkstationLocker
{
    /// <summary>True when Windows took the request (the lock screen follows a moment later).</summary>
    bool Lock();
}

/// <summary>The real one: user32's LockWorkStation, for the signed-in session FastShare runs in.</summary>
public sealed class WorkstationLocker : IWorkstationLocker
{
    public bool Lock() => LockWorkStation();

    [DllImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool LockWorkStation();
}

/// <summary>
/// Decides whether a phone may lock this PC. Only a paired phone (its certificate proved over TLS), only while the person
/// lets phones lock this PC, never a session that is already locked, and at most once every five seconds.
/// </summary>
public sealed class PcLockGate
{
    public static readonly TimeSpan MinimumGap = TimeSpan.FromSeconds(5);

    private readonly IWorkstationLocker _locker;
    private readonly Func<bool> _allowed;
    private readonly Func<bool> _sessionLocked;
    private readonly Func<long> _nowMilliseconds;
    private readonly object _gate = new();
    private long? _lastLock;

    /// <param name="allowed">The "Let my phones lock this PC" switch.</param>
    /// <param name="sessionLocked">Whether Windows shows the lock screen right now.</param>
    /// <param name="nowMilliseconds">A steady clock (tests pass their own).</param>
    public PcLockGate(IWorkstationLocker locker, Func<bool> allowed, Func<bool>? sessionLocked = null, Func<long>? nowMilliseconds = null)
    {
        _locker = locker;
        _allowed = allowed;
        _sessionLocked = sessionLocked ?? (() => false);
        _nowMilliseconds = nowMilliseconds ?? (() => Environment.TickCount64);
    }

    /// <summary>Raised after Windows took a lock request from <see cref="TrustedDevice"/>.</summary>
    public event Action<TrustedDevice>? Locked;

    /// <summary>
    /// Answers a lock request. <paramref name="device"/> is the paired device that asked, or null for anything that isn't
    /// paired: that is refused before anything else, so a stranger learns nothing about the setting.
    /// </summary>
    public LockPcResultMessage Request(TrustedDevice? device)
    {
        if (device is null) return Refuse(LockPcReason.NotPaired);
        lock (_gate)
        {
            if (!_allowed()) return Refuse(LockPcReason.Off);
            if (_sessionLocked()) return new LockPcResultMessage("lockPcResult", true, LockPcReason.AlreadyLocked);
            var now = _nowMilliseconds();
            if (_lastLock is { } last && now - last < (long)MinimumGap.TotalMilliseconds) return Refuse(LockPcReason.TooSoon);
            if (!_locker.Lock()) return Refuse(LockPcReason.Failed);
            _lastLock = now;
        }
        Locked?.Invoke(device);
        return new LockPcResultMessage("lockPcResult", true);
    }

    private static LockPcResultMessage Refuse(string reason) => new("lockPcResult", false, reason);
}
