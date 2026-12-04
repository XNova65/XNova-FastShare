namespace FastShare.Windows.Networking;

/// <summary>
/// A receive that the sender moves from Wi-Fi to the direct link half way is one transfer, timed from its first byte on
/// Wi-Fi. The Wi-Fi receiver leaves its first-byte time and the bytes it took here; the direct link's receiver takes
/// them when the same sender resumes the same files. Taken once, runs out after 30 seconds (long enough
/// for the link to form, too short to meet a later send of the same files), never saved.
/// </summary>
public sealed class HandoffClocks(TimeSpan? lifetime = null, Func<long>? clockMillis = null)
{
    /// <summary>Shared by every receiver in the app: left by the Wi-Fi one, taken by the direct link's.</summary>
    public static HandoffClocks Shared { get; } = new();

    private readonly long _lifetime = (long)(lifetime ?? TimeSpan.FromSeconds(30)).TotalMilliseconds;
    private readonly Func<long> _now = clockMillis ?? (() => Environment.TickCount64);
    private readonly Dictionary<string, (long FirstByteAt, long MovedBytes, long Until)> _clocks = new(StringComparer.OrdinalIgnoreCase);

    /// <param name="firstByteAt">A <see cref="System.Diagnostics.Stopwatch"/> timestamp.</param>
    public void Leave(string sessionId, string? senderFingerprint, IEnumerable<string> fileIds, long firstByteAt, long movedBytes)
    {
        if (senderFingerprint is null) return;
        lock (_clocks)
        {
            foreach (var stale in _clocks.Where(item => _now() >= item.Value.Until).Select(item => item.Key).ToArray())
                _clocks.Remove(stale);
            _clocks[Key(sessionId, senderFingerprint, fileIds)] = (firstByteAt, movedBytes, _now() + _lifetime);
        }
    }

    /// <summary>The first-byte time and bytes already moved of this very transfer, if it was moved here; null otherwise.</summary>
    public (long FirstByteAt, long MovedBytes)? Take(string sessionId, string? senderFingerprint, IEnumerable<string> fileIds)
    {
        if (senderFingerprint is null) return null;
        lock (_clocks)
        {
            var key = Key(sessionId, senderFingerprint, fileIds);
            if (!_clocks.Remove(key, out var clock) || _now() >= clock.Until) return null;
            return (clock.FirstByteAt, clock.MovedBytes);
        }
    }

    private static string Key(string sessionId, string senderFingerprint, IEnumerable<string> fileIds) =>
        $"{sessionId}|{senderFingerprint}|{string.Join(",", fileIds)}";
}
