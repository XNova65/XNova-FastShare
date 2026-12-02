using System.Collections.Concurrent;
using System.IO;
using FastShare.Protocol;

namespace FastShare.Windows.Networking;

/// <summary>
/// Makes the small pictures that go with an offer to a device that isn't paired, so the person there sees what they are
/// accepting. Up to three photos or videos, at most 256 pixels and 48 KB each. Made on the thumbnail thread while the
/// connection is set up; sending never waits more than a moment for them, and any that aren't ready are left out.
/// </summary>
public static class OfferPreviewMaker
{
    private static readonly TimeSpan Wait = TimeSpan.FromMilliseconds(300);
    private static readonly HashSet<string> Pictures = new(StringComparer.OrdinalIgnoreCase)
        { ".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif", ".gif", ".bmp", ".mp4", ".mov", ".mkv", ".webm", ".avi", ".3gp", ".m4v" };

    /// <summary>Whether a receiver's certificate is paired with this PC: those accept without a prompt, so get no pictures.</summary>
    public static Func<string, bool>? IsPaired { get; set; }

    public sealed class Pending
    {
        internal readonly ConcurrentQueue<OfferPreview> Done = new();
        internal Task Job = Task.CompletedTask;

        /// <summary>The previews made so far, waiting at most a moment for the rest.</summary>
        public async Task<IReadOnlyList<OfferPreview>> ReadyAsync()
        {
            await Task.WhenAny(Job, Task.Delay(Wait)).ConfigureAwait(false);
            return Done.ToArray();
        }
    }

    private static readonly Pending None = new();
    private static readonly object Gate = new();
    // The ask and the send that follows it offer the same files: the second reuses the first's work.
    private static (string Key, Pending Pending)? _last;

    public static Pending Start(IReadOnlyList<string> filePaths, string receiverFingerprint)
    {
        if (IsPaired?.Invoke(receiverFingerprint) == true) return None;
        var chosen = filePaths.Where(path => Pictures.Contains(Path.GetExtension(path))).Take(OfferPreviews.MaxCount).ToArray();
        if (chosen.Length == 0) return None;
        var key = string.Join("\n", chosen);
        lock (Gate)
        {
            if (_last is { } last && last.Key == key) return last.Pending;
            var pending = new Pending();
            pending.Job = Task.Run(async () =>
            {
                foreach (var path in chosen)
                {
                    var jpeg = await Ui.Thumbnails.OfferPreviewAsync(path, OfferPreviews.MaxSide, OfferPreviews.MaxBytes).ConfigureAwait(false);
                    if (jpeg is not null) pending.Done.Enqueue(new OfferPreview(Path.GetFileName(path), jpeg));
                }
            });
            _last = (key, pending);
            return pending;
        }
    }

    /// <summary>The previews as the message field, or null for none or if they would make the message too big to send.</summary>
    public static System.Text.Json.JsonElement? Field<T>(IReadOnlyList<OfferPreview> previews, Func<System.Text.Json.JsonElement?, T> build)
    {
        if (previews.Count == 0) return null;
        var field = OfferPreviews.Write(previews);
        try
        {
            ProtocolMessageCodec.Serialize(build(field));
            return field;
        }
        catch (ArgumentException) { return null; }
    }
}
