using System.Globalization;
using System.IO;
using System.Xml.Linq;
using FastShare.Windows.Networking;
using Windows.UI.Notifications;
using WinXml = Windows.Data.Xml.Dom;

namespace FastShare.Windows.Background;

/// <summary>What a click on a toast or one of its buttons asks the running FastShare to do.</summary>
public enum ToastActionKind { ShowWindow, Open, ShowInFolder, CancelReceive, RestartToUpdate }

/// <summary>
/// A toast click, written into the toast as its arguments and read back when Windows reports the click. Paths are always
/// full local paths: anything else read back is ignored.
/// </summary>
public sealed record ToastAction(ToastActionKind Kind, string? Path = null)
{
    private static readonly (ToastActionKind Kind, string Name, bool NeedsPath)[] Names =
    [
        (ToastActionKind.ShowWindow, "show", false),
        (ToastActionKind.Open, "open", true),
        (ToastActionKind.ShowInFolder, "show-in-folder", true),
        (ToastActionKind.CancelReceive, "cancel", false),
        (ToastActionKind.RestartToUpdate, "restart", false),
    ];

    public string Arguments
    {
        get
        {
            var name = Names.First(entry => entry.Kind == Kind).Name;
            return Path is null ? $"action={name}" : $"action={name}&path={Uri.EscapeDataString(Path)}";
        }
    }

    public static ToastAction? Parse(string? arguments)
    {
        if (string.IsNullOrEmpty(arguments)) return null;
        string? name = null, path = null;
        foreach (var part in arguments.Split('&'))
        {
            var equals = part.IndexOf('=');
            if (equals < 0) return null;
            var value = Uri.UnescapeDataString(part[(equals + 1)..]);
            switch (part[..equals])
            {
                case "action": name = value; break;
                case "path": path = value; break;
                default: return null;
            }
        }
        var entry = Names.FirstOrDefault(known => known.Name == name);
        if (entry.Name is null) return null;
        if (!entry.NeedsPath) return path is null ? new ToastAction(entry.Kind) : null;
        // Only a full path on this PC: never a relative path or a network share.
        if (string.IsNullOrEmpty(path) || !System.IO.Path.IsPathFullyQualified(path) || path.StartsWith(@"\\", StringComparison.Ordinal)) return null;
        return new ToastAction(entry.Kind, path);
    }
}

/// <summary>What happens on a click: an action for FastShare, or a web link Windows opens itself.</summary>
public sealed record ToastClick(string Arguments, bool IsLink)
{
    public static ToastClick For(ToastAction action) => new(action.Arguments, false);

    /// <summary>Only http and https: the link came from another device.</summary>
    public static ToastClick? Link(Uri link) =>
        link.IsAbsoluteUri && (link.Scheme == Uri.UriSchemeHttp || link.Scheme == Uri.UriSchemeHttps) ? new(link.AbsoluteUri, true) : null;
}

/// <summary>How the done notification appears: not at all, only in the notification centre, or popping up.</summary>
public enum DoneToast { None, Quiet, PopUp }

/// <summary>
/// Which surface shows a receive. The corner card, with its receive effect, comes first; the receiving notification only
/// stands in when the card couldn't be shown, never both. The done notification is always kept for the notification
/// centre, but pops up only when it stood in for the card.
/// </summary>
public static class ReceiveSurface
{
    public static bool UseReceivingToast(bool cardShowing, bool mainWindowInFront) => !cardShowing && !mainWindowInFront;

    public static DoneToast Done(bool receivingOnToast, bool cardShowing) =>
        receivingOnToast ? DoneToast.PopUp : cardShowing ? DoneToast.Quiet : DoneToast.None;
}

/// <summary>The words on the toasts (Penpot 26 · 3).</summary>
public static class ToastCopy
{
    /// <summary>"Venice trip.mp4 and 2 more": the file arriving now, or the first one.</summary>
    public static string FileLine(IReadOnlyList<string> names, string? current)
    {
        if (names.Count == 0) return "";
        var name = current is not null && names.Contains(current) ? current : names[0];
        return names.Count == 1 ? name : $"{name} and {names.Count - 1} more";
    }

    /// <summary>"1.2 of 1.8 GB": both in the unit of the total, as in <see cref="Ui.Sizes"/> (1 GB = 1,000,000,000 bytes).</summary>
    public static string SizeOfTotal(long done, long total)
    {
        var (divisor, unit) = UnitOf(total);
        done = Math.Clamp(done, 0, Math.Max(0, total));
        var format = unit == "B" ? "{0:0} of {1:0} {2}" : "{0:0.0} of {1:0.0} {2}";
        return string.Format(CultureInfo.InvariantCulture, format, done / divisor, Math.Max(0, total) / divisor, unit);
    }

    /// <summary>"1.8 GB": the total as the receiving toast showed it, so the done toast that replaces it says the same.</summary>
    public static string Size(long bytes)
    {
        var (divisor, unit) = UnitOf(bytes);
        return string.Format(CultureInfo.InvariantCulture, unit == "B" ? "{0:0} {1}" : "{0:0.0} {1}", Math.Max(0, bytes) / divisor, unit);
    }

    private static (double Divisor, string Unit) UnitOf(long bytes) => bytes switch
    {
        < 1_000 => (1d, "B"),
        < 999_950 => (1e3, "KB"),
        < 999_950_000 => (1e6, "MB"),
        < 999_950_000_000 => (1e9, "GB"),
        _ => (1e12, "TB"),
    };

    /// <summary>"72 MB/s · 9 s left". Empty until there is a speed.</summary>
    public static string SpeedAndTimeLeft(long bytesPerSecond, long remainingBytes)
    {
        if (bytesPerSecond <= 0) return "";
        var speed = bytesPerSecond switch
        {
            >= 10_000_000 => string.Format(CultureInfo.InvariantCulture, "{0:0} MB/s", bytesPerSecond / 1e6),
            >= 1_000_000 => string.Format(CultureInfo.InvariantCulture, "{0:0.0} MB/s", bytesPerSecond / 1e6),
            _ => string.Format(CultureInfo.InvariantCulture, "{0:0} KB/s", bytesPerSecond / 1e3),
        };
        if (remainingBytes <= 0) return speed;
        var seconds = (long)Math.Ceiling((double)remainingBytes / bytesPerSecond);
        var left = seconds switch
        {
            < 60 => $"{seconds} s left",
            < 3600 => $"{(seconds + 59) / 60} min left",
            _ => $"{seconds / 3600} h {(seconds % 3600 + 59) / 60} min left",
        };
        return $"{speed} · {left}";
    }

    /// <summary>"3 files from Pixel 8", "2 photos from Pixel 8", or the name of the one file.</summary>
    public static string DoneTitle(IReadOnlyList<string> names, int fileCount, string sender) => fileCount switch
    {
        1 when names.Count == 1 => $"{names[0]} from {sender}",
        1 => $"1 file from {sender}",
        _ => $"{fileCount} {ReceiveCard.Noun([.. names])} from {sender}",
    };

    /// <summary>"Saved to Downloads · 1.80 GB · every file checked".</summary>
    public static string DoneDetail(string folder, long totalBytes, int fileCount)
    {
        var name = Path.GetFileName(folder.TrimEnd('\\', '/'));
        if (string.IsNullOrEmpty(name)) name = folder;
        return $"Saved to {name} · {Size(totalBytes)} · {(fileCount == 1 ? "checked" : "every file checked")}";
    }
}

/// <summary>
/// The toast layouts, as Windows toast XML. Built with <see cref="XElement"/> so names from another device can't change the
/// layout.
/// </summary>
public static class ToastXml
{
    public static string Receiving(string sender) => Toast(ToastClick.For(new ToastAction(ToastActionKind.ShowWindow)),
        [
            new XElement("text", $"Receiving from {sender}"),
            new XElement("progress",
                new XAttribute("title", "{progressTitle}"),
                new XAttribute("value", "{progressValue}"),
                new XAttribute("valueStringOverride", "{progressValueString}"),
                new XAttribute("status", "{progressStatus}")),
        ],
        [Button("Cancel", ToastClick.For(new ToastAction(ToastActionKind.CancelReceive)))]);

    /// <summary>What fills the receiving toast's bar.</summary>
    public static Dictionary<string, string> ReceivingValues(IReadOnlyList<string> names, string? current, long completed, long total, long bytesPerSecond)
    {
        var fraction = total <= 0 ? 0 : Math.Clamp((double)completed / total, 0, 1);
        var title = ToastCopy.FileLine(names, current);
        return new()
        {
            ["progressValue"] = fraction.ToString("0.####", CultureInfo.InvariantCulture),
            ["progressTitle"] = title.Length == 0 ? ToastCopy.SizeOfTotal(completed, total) : $"{title} · {ToastCopy.SizeOfTotal(completed, total)}",
            ["progressStatus"] = ToastCopy.SpeedAndTimeLeft(bytesPerSecond, total - completed),
            ["progressValueString"] = $"{(int)Math.Round(fraction * 100)}%",
        };
    }

    /// <summary>
    /// The received files: up to three pictures side by side, then Open and Show in folder. Clicking the toast itself shows
    /// the folder, never runs the file: people click a toast just to dismiss it, and the file may be a program.
    /// </summary>
    public static string Done(string title, string detail, IReadOnlyList<string> pictureFiles, ToastAction open, ToastAction showInFolder)
    {
        var content = new List<XElement> { new("text", title), new("text", detail) };
        var pictures = pictureFiles.Take(3).ToArray();
        if (pictures.Length > 0)
            content.Add(new XElement("group", pictures.Select(picture => new XElement("subgroup",
                new XElement("image", new XAttribute("src", new Uri(picture).AbsoluteUri), new XAttribute("hint-removeMargin", "true"))))));
        return Toast(ToastClick.For(showInFolder), content,
            [Button("Open", ToastClick.For(open)), Button("Show in folder", ToastClick.For(showInFolder))]);
    }

    /// <summary>A short notice. <paramref name="button"/> labels a button that does the same as clicking the toast.</summary>
    public static string Notice(string title, string body, ToastClick? click, string? button) =>
        Toast(click, [new XElement("text", title), new XElement("text", body)],
            click is not null && button is not null ? [Button(button, click)] : []);

    private static XElement Button(string label, ToastClick click) => new("action",
        new XAttribute("content", label),
        new XAttribute("arguments", click.Arguments),
        new XAttribute("activationType", click.IsLink ? "protocol" : "foreground"));

    private static string Toast(ToastClick? click, IEnumerable<XElement> content, IReadOnlyList<XElement> buttons)
    {
        var toast = new XElement("toast",
            new XElement("visual", new XElement("binding", new XAttribute("template", "ToastGeneric"), content)));
        if (click is not null)
        {
            toast.Add(new XAttribute("launch", click.Arguments));
            toast.Add(new XAttribute("activationType", click.IsLink ? "protocol" : "foreground"));
        }
        if (buttons.Count > 0) toast.Add(new XElement("actions", buttons));
        return toast.ToString(SaveOptions.DisableFormatting);
    }
}

/// <summary>
/// Real Windows notifications for an installed FastShare. Velopack's Start-menu shortcut carries the app id they need
/// ("velopack." + its app id). Clicks reach FastShare while it runs, which it always does in the tray: Windows raises them
/// on the shown toast. A toast clicked in the notification centre after FastShare restarted does nothing. Every call says
/// whether the toast was shown, so the caller can fall back to the tray balloon or the corner card; none of them throws.
/// </summary>
public sealed class Toasts
{
    private const string ReceiveGroup = "receive";
    private readonly string _appId;
    private readonly ToastNotifier _notifier;
    // Windows only reports clicks on toasts that are still referenced, so each one is kept until it is clicked or closed.
    private readonly List<ToastNotification> _live = [];
    private const int MaxLive = 20;
    private readonly object _gate = new();
    private string? _receiveTag;
    private bool _receiveDismissed;
    private uint _sequence;
    private long _lastUpdate;
    private int _receiveCount;

    /// <summary>Raised from a background thread when a toast or one of its buttons was clicked.</summary>
    public event Action<ToastAction>? Clicked;

    private Toasts(string appId, ToastNotifier notifier)
    {
        _appId = appId;
        _notifier = notifier;
    }

    /// <summary>The app id Velopack gives its Start-menu shortcut, or null when FastShare isn't installed.</summary>
    public static string? AppUserModelId(string? velopackAppId) => string.IsNullOrEmpty(velopackAppId) ? null : $"velopack.{velopackAppId}";

    /// <summary>Null when FastShare isn't installed or Windows can't show its toasts.</summary>
    public static Toasts? TryCreate(string? velopackAppId)
    {
        if (AppUserModelId(velopackAppId) is not { } appId) return null;
        try { return new Toasts(appId, ToastNotificationManager.CreateToastNotifier(appId)); }
        // WinRT reports failures as many exception types; notifications are optional, so any of them means "no toasts".
        catch (Exception error)
        {
            AppLog.Warn("Windows notifications are unavailable", error);
            return null;
        }
    }

    /// <summary>False when notifications are turned off for FastShare, or for every app, in Windows Settings.</summary>
    public bool Enabled
    {
        get
        {
            try { return _notifier.Setting == NotificationSetting.Enabled; }
            catch (Exception) { return false; }
        }
    }

    public bool Notice(string title, string body, ToastClick? click = null, string? button = null) =>
        Show(ToastXml.Notice(title, body, click, button), null, null);

    /// <summary>Shows the receiving toast with its progress bar; later calls fill the bar.</summary>
    public bool BeginReceiving(string sender, IReadOnlyList<string> names)
    {
        EndReceiving();
        lock (_gate)
        {
            _receiveTag = $"r{++_receiveCount}";
            _receiveDismissed = false;
            _lastUpdate = Environment.TickCount64;
        }
        var data = Data(ToastXml.ReceivingValues(names, null, 0, 0, 0));
        if (Show(ToastXml.Receiving(sender), _receiveTag, data)) return true;
        lock (_gate) _receiveTag = null;
        return false;
    }

    public bool IsReceiving
    {
        get { lock (_gate) return _receiveTag is not null; }
    }

    /// <summary>Fills the bar, at most once a second. Stops once the person closed the toast.</summary>
    public void ReceivingProgress(IReadOnlyList<string> names, TransferProgress progress)
    {
        string tag;
        lock (_gate)
        {
            var now = Environment.TickCount64;
            if (_receiveTag is null || _receiveDismissed || now - _lastUpdate < 1000) return;
            _lastUpdate = now;
            tag = _receiveTag;
        }
        var data = Data(ToastXml.ReceivingValues(names, progress.CurrentFile, progress.CompletedBytes, progress.TotalBytes, progress.BytesPerSecond));
        try
        {
            if (_notifier.Update(data, tag, ReceiveGroup) == NotificationUpdateResult.NotificationNotFound)
                lock (_gate) _receiveDismissed = true;
        }
        catch (Exception error) { AppLog.Warn("Couldn't update the receiving notification", error); }
    }

    /// <summary>Puts the received files in place of the receiving toast (or shows them on their own).</summary>
    /// <param name="quiet">The corner card already shows the saved files: go straight to the notification centre, without
    /// popping up a second time.</param>
    public bool Received(string title, string detail, IReadOnlyList<string> pictureFiles, ToastAction open, ToastAction showInFolder, bool quiet = false)
    {
        var tag = TakeReceiveTag() ?? $"r{Interlocked.Increment(ref _receiveCount)}";
        return Show(ToastXml.Done(title, detail, pictureFiles, open, showInFolder), tag, null, quiet);
    }

    /// <summary>Takes the receiving toast away (the receive ended without files, or was text shown as its own notice).</summary>
    public void EndReceiving()
    {
        if (TakeReceiveTag() is not { } tag) return;
        try { ToastNotificationManager.History.Remove(tag, ReceiveGroup, _appId); }
        catch (Exception error) { AppLog.Warn("Couldn't remove the receiving notification", error); }
    }

    private string? TakeReceiveTag()
    {
        lock (_gate)
        {
            var tag = _receiveTag;
            _receiveTag = null;
            return tag;
        }
    }

    private static NotificationData Data(Dictionary<string, string> values)
    {
        var data = new NotificationData();
        foreach (var (key, value) in values) data.Values[key] = value;
        return data;
    }

    private bool Show(string xml, string? tag, NotificationData? data, bool quiet = false)
    {
        try
        {
            if (!Enabled) return false;
            var document = new WinXml.XmlDocument();
            document.LoadXml(xml);
            var toast = new ToastNotification(document) { SuppressPopup = quiet };
            if (tag is not null)
            {
                toast.Tag = tag;
                toast.Group = ReceiveGroup;
            }
            if (data is not null)
            {
                lock (_gate) data.SequenceNumber = ++_sequence;
                toast.Data = data;
            }
            toast.Activated += (_, args) =>
            {
                Forget(toast);
                if (args is ToastActivatedEventArgs click && ToastAction.Parse(click.Arguments) is { } action) Clicked?.Invoke(action);
            };
            // A toast that timed out sits in the notification centre and can still be clicked there.
            toast.Dismissed += (_, dismissal) => { if (dismissal.Reason != ToastDismissalReason.TimedOut) Forget(toast); };
            toast.Failed += (_, failure) =>
            {
                Forget(toast);
                AppLog.Warn("A notification couldn't be shown", failure.ErrorCode);
            };
            lock (_gate)
            {
                _live.Add(toast);
                // The oldest ones stop answering clicks rather than piling up for as long as FastShare runs.
                if (_live.Count > MaxLive) _live.RemoveAt(0);
            }
            _notifier.Show(toast);
            return true;
        }
        catch (Exception error)
        {
            AppLog.Warn("Couldn't show a notification", error);
            return false;
        }
    }

    private void Forget(ToastNotification toast)
    {
        lock (_gate) _live.Remove(toast);
    }

    /// <summary>
    /// Small copies of the first three received pictures for the done toast: Windows won't show large images in a toast,
    /// and the received files may be many megabytes. Copies older than a week are removed.
    /// </summary>
    public static async Task<IReadOnlyList<string>> PicturesAsync(IEnumerable<string> paths)
    {
        var folder = Path.Combine(AppData.Root, "Notification pictures");
        var written = new List<string>();
        try
        {
            Directory.CreateDirectory(folder);
            foreach (var old in Directory.EnumerateFiles(folder, "*.jpg"))
                if (File.GetLastWriteTimeUtc(old) < DateTime.UtcNow.AddDays(-7)) File.Delete(old);
            foreach (var path in paths.Take(3))
            {
                if (await Ui.Thumbnails.JpegAsync(path, 360).ConfigureAwait(false) is not { } jpeg) continue;
                var picture = Path.Combine(folder, $"{Guid.NewGuid():N}.jpg");
                await File.WriteAllBytesAsync(picture, jpeg).ConfigureAwait(false);
                written.Add(picture);
            }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            AppLog.Warn("Couldn't make pictures for a notification", error);
        }
        return written;
    }

    /// <summary>Called at Quit: a receiving toast left behind would never finish.</summary>
    public void Close() => EndReceiving();
}
