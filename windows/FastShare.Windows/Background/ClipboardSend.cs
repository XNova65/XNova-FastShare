using System.Text;
using FastShare.Windows.Networking;
using FastShare.Windows.Storage;

namespace FastShare.Windows.Background;

/// <summary>Where "Send clipboard" sends to. Pure, so it is easy to test.</summary>
public static class LastTarget
{
    /// <summary>
    /// The paired device you last sent something to (History keeps its name), else the first paired device, else null.
    /// Received transfers don't count.
    /// </summary>
    public static TrustedDevice? Pick(IReadOnlyList<TrustedDevice> trusted, IEnumerable<HistoryEntry> history)
    {
        foreach (var entry in history.Where(item => !item.Received).OrderByDescending(item => item.Time))
        {
            var device = trusted.FirstOrDefault(item => string.Equals(item.Name, entry.Peer, StringComparison.CurrentCultureIgnoreCase));
            if (device is not null) return device;
        }
        return trusted.FirstOrDefault();
    }
}

/// <summary>What "Send clipboard" does with what was copied, and the short message that says so.</summary>
public abstract record ClipboardPlan(string Message)
{
    public sealed record NothingCopied() : ClipboardPlan("Nothing copied");
    public sealed record NoDevice() : ClipboardPlan("Pair a device first");
    public sealed record TooLong() : ClipboardPlan("That text is too long to send. Save it as a file instead.");
    public sealed record Send(TrustedDevice Device, string Text) : ClipboardPlan($"Copied text sent to {Device.Name}");
}

public static class ClipboardSend
{
    public static ClipboardPlan Plan(string? text, IReadOnlyList<TrustedDevice> trusted, IEnumerable<HistoryEntry> history)
    {
        if (string.IsNullOrWhiteSpace(text)) return new ClipboardPlan.NothingCopied();
        if (Encoding.UTF8.GetByteCount(text) > TextShare.MaxBytes) return new ClipboardPlan.TooLong();
        return LastTarget.Pick(trusted, history) is { } device ? new ClipboardPlan.Send(device, text) : new ClipboardPlan.NoDevice();
    }
}
