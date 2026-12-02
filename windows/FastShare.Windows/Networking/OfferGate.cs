namespace FastShare.Windows.Networking;

/// <summary>
/// Decides whether a sender this PC does not know may raise another "accept these files?" prompt.
/// Without it one stranger on the same network can raise a prompt every second, or leave one unanswered and hold this PC's single
/// transfer slot so nobody else can send. Keyed by the sender's network address. A sender gets one open prompt at a time, at most
/// three offers a minute, and a cool-down that grows with every decline: 30 seconds, then 5 minutes, then 30 minutes. Being accepted
/// once clears all of it. A blocked certificate is refused outright. Paired devices never pass through here.
/// </summary>
public sealed class OfferGate
{
    private const int MaxSenders = 512;
    private const int MaxOffersPerWindow = 3;
    private static readonly TimeSpan Window = TimeSpan.FromSeconds(60);
    private static readonly TimeSpan[] CoolDowns = [TimeSpan.FromSeconds(30), TimeSpan.FromMinutes(5), TimeSpan.FromMinutes(30)];

    private sealed class Entry
    {
        public int Declines;
        public DateTimeOffset CoolUntil;
        public bool Open;
        public long LastUsed;
        public readonly Queue<DateTimeOffset> Offers = new();
    }

    private readonly Func<DateTimeOffset> _now;
    private readonly Dictionary<string, Entry> _entries = new(StringComparer.Ordinal);
    private readonly object _lock = new();
    private long _use;

    /// <summary>The app's one gate: its receivers are recreated (per direct link), and none may forget who was just turned away.</summary>
    public static OfferGate Shared { get; } = new();

    public OfferGate(Func<DateTimeOffset>? now = null) => _now = now ?? (() => DateTimeOffset.UtcNow);

    /// <summary>Whether a certificate is on the person's block list. Set once the app has its <see cref="BlockList"/>.</summary>
    public Func<string, bool> Blocked { get; set; } = _ => false;

    /// <summary>
    /// A sender the person chose "Decline and block" for: refused at once, without a prompt and before it can take the
    /// transfer slot. Checked before anything else about a sender that isn't paired.
    /// </summary>
    public bool IsBlocked(string? fingerprint) => fingerprint is not null && Blocked(fingerprint);

    /// <summary>True: ask the person. False: turn this sender away without a prompt. Call <see cref="Close"/> when the person has answered.</summary>
    public bool TryOpen(string sender, string? fingerprint = null)
    {
        if (IsBlocked(fingerprint)) return false;
        lock (_lock)
        {
            var time = _now();
            if (!_entries.TryGetValue(sender, out var entry))
            {
                TrimIfFull();
                _entries[sender] = entry = new Entry();
            }
            entry.LastUsed = ++_use;
            if (entry.Open || time < entry.CoolUntil) return false;
            while (entry.Offers.Count > 0 && time - entry.Offers.Peek() >= Window) entry.Offers.Dequeue();
            if (entry.Offers.Count >= MaxOffersPerWindow) return false;
            entry.Offers.Enqueue(time);
            entry.Open = true;
            return true;
        }
    }

    public void Close(string sender, bool accepted)
    {
        lock (_lock)
        {
            if (!_entries.TryGetValue(sender, out var entry)) return;
            entry.Open = false;
            if (accepted)
            {
                entry.Declines = 0;
                entry.CoolUntil = default;
            }
            else
            {
                entry.Declines++;
                entry.CoolUntil = _now() + CoolDowns[Math.Min(entry.Declines, CoolDowns.Length) - 1];
            }
        }
    }

    // Least recently used out first, so a flood of different addresses cannot grow this without limit.
    private void TrimIfFull()
    {
        if (_entries.Count < MaxSenders) return;
        var oldest = _entries.Where(pair => !pair.Value.Open).OrderBy(pair => pair.Value.LastUsed).Take(MaxSenders / 4).Select(pair => pair.Key).ToList();
        foreach (var key in oldest) _entries.Remove(key);
    }
}
