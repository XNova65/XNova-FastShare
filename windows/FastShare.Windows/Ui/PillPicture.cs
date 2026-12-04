using FastShare.Protocol;

namespace FastShare.Windows.Ui;

/// <summary>
/// Chooses the corner receive pill's picture, as the phone does: the offer's preview when the sender sent one (shown at
/// once), else the first photo or video saved (its own picture, a video's frame), else the placeholder box. Every receive
/// is a new round; a picture that comes back for an earlier round is never shown. UI thread only.
/// </summary>
internal sealed class PillPicture
{
    private bool _shown, _loading;
    private string? _waiting;

    /// <summary>The receive this picture is for; bumped by <see cref="Begin"/>.</summary>
    public int Round { get; private set; }

    /// <summary>A new receive of [names]: the preview to decode (the first file, in the offer's order, that has one), or null.</summary>
    public OfferPreview? Begin(IReadOnlyList<string> names, IReadOnlyList<OfferPreview>? previews)
    {
        Round++;
        _shown = false;
        _waiting = null;
        var preview = previews is { Count: > 0 }
            ? names.Select(name => previews.FirstOrDefault(item => item.Name == name)).FirstOrDefault(item => item is not null)
            : null;
        _loading = preview is not null;
        return preview;
    }

    /// <summary>A file of this receive was saved at [path]: the path to load the pill's picture from now, or null.</summary>
    public string? Saved(string path)
    {
        if (_shown || !HasPicture(path)) return null;
        if (_loading)
        {
            // Kept in case the picture loading now turns out to be none.
            _waiting ??= path;
            return null;
        }
        _loading = true;
        return path;
    }

    /// <summary>
    /// A picture finished loading for [round]; [isPicture] is false when there was none (or only a type icon). True when it
    /// should be shown. When it was none, [next] is a saved photo or video to try instead, if one came in meanwhile.
    /// </summary>
    public bool Loaded(int round, bool isPicture, out string? next)
    {
        next = null;
        if (round != Round || _shown) return false;
        _loading = false;
        if (isPicture)
        {
            _shown = true;
            _waiting = null;
            return true;
        }
        if (_waiting is { } waiting)
        {
            _waiting = null;
            _loading = true;
            next = waiting;
        }
        return false;
    }

    /// <summary>True for a photo or a video, the files that have a picture of their own.</summary>
    internal static bool HasPicture(string path) => FileIcons.StyleOf(path, folder: false) is "photo" or "video";
}
