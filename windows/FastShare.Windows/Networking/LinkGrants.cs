using FastShare.Protocol;

namespace FastShare.Windows.Networking;

/// <summary>What the other device said when asked first. Unavailable: offer over Wi-Fi as before.</summary>
public enum LinkAnswer { Accepted, Declined, Unavailable }

/// <summary>
/// What one Accept allows a device that isn't paired: the direct link, and exactly the files the person saw, without
/// being asked a second time. Bound to the sender's certificate (which it cannot fake), runs out after two minutes,
/// is spent when the files have arrived, is never saved, and never makes the sender a paired device. A permission
/// with no files (this PC asked the other side first) allows only the link and accepts nothing.
/// </summary>
public sealed class LinkGrants(TimeSpan? lifetime = null, Func<long>? clockMillis = null)
{
    /// <summary>Shared by every receiver in the app: Accept is given on the Wi-Fi one and used on the direct link's.</summary>
    public static LinkGrants Shared { get; } = new();

    private readonly long _lifetime = (long)(lifetime ?? TimeSpan.FromMinutes(2)).TotalMilliseconds;
    private readonly Func<long> _now = clockMillis ?? (() => Environment.TickCount64);
    private readonly Dictionary<string, (TransferFile[] Files, long Until)> _grants = new(StringComparer.OrdinalIgnoreCase);

    public void Grant(string? fingerprint, IReadOnlyList<TransferFile> files)
    {
        if (fingerprint is null) return;
        lock (_grants) _grants[fingerprint] = ([.. files], _now() + _lifetime);
    }

    public bool AllowsLink(string? fingerprint)
    {
        lock (_grants) return Live(fingerprint) is not null;
    }

    /// <summary>Whether this offer is the one already accepted: the very same files, nothing added or changed.</summary>
    public bool Accepts(string? fingerprint, IReadOnlyList<TransferFile> files)
    {
        lock (_grants) return Live(fingerprint) is { Length: > 0 } granted && granted.SequenceEqual(files);
    }

    public void End(string? fingerprint)
    {
        if (fingerprint is null) return;
        lock (_grants) _grants.Remove(fingerprint);
    }

    /// <summary>A transfer accepted under a permission broke off: it may be tried again for another two minutes.</summary>
    public void RetryLater(string? fingerprint, IReadOnlyList<TransferFile> files)
    {
        if (fingerprint is null) return;
        lock (_grants)
        {
            if (_grants.TryGetValue(fingerprint, out var grant) && grant.Files.SequenceEqual(files))
                _grants[fingerprint] = (grant.Files, _now() + _lifetime);
        }
    }

    private TransferFile[]? Live(string? fingerprint) =>
        fingerprint is not null && _grants.TryGetValue(fingerprint, out var grant) && _now() < grant.Until ? grant.Files : null;
}
