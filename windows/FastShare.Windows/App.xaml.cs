using System.Diagnostics;
using System.IO;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows;
using FastShare.Windows.Background;
using FastShare.Windows.Networking;
using FastShare.Windows.Storage;
using Forms = System.Windows.Forms;

namespace FastShare.Windows;

/// <summary>Lives in the tray, so this PC can still receive after its window is closed.</summary>
public partial class App : Application
{
    private Mutex? _instance;
    private bool _balloonIsUpdate;
    /// <summary>Set while the notice for a received link is showing: clicking it opens the link.</summary>
    private Uri? _balloonLink;
    /// <summary>Set while a notice that has nothing to open is showing (Send clipboard's result).</summary>
    private bool _balloonIsPlain;
    private Hotkey? _hotkey;
    private Toasts? _toasts;
    private Ui.NetSpeedMeter? _netMeter;

    /// <summary>Send clipboard's shortcut, for Settings to show. Null while it is off.</summary>
    public Hotkey? ClipboardHotkey => _hotkey;

    /// <summary>
    /// Registers Send clipboard's shortcut for the saved choice, or none at all when it is off: the keys are free for every
    /// other app until the person picks some in Settings.
    /// </summary>
    public void ApplyClipboardShortcut(string? saved)
    {
        _hotkey?.Dispose();
        _hotkey = null;
        if (ClipboardShortcut.ToRegister(saved) is { } choice)
            _hotkey = new Hotkey(() => _ = SendClipboardAsync(), choice.Modifiers, choice.Key);
    }
    private EventWaitHandle? _showSignal;
    private RegisteredWaitHandle? _showWait;
    private Forms.NotifyIcon? _tray;
    private MainWindow? _window;
    private long _lastTooltipTick;

    public BackgroundHost? Host { get; private set; }

    private bool _quitting;

    /// <summary>True once Quit has started, so closing the window doesn't trigger it again.</summary>
    public bool IsQuitting => _quitting;

    protected override async void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        // Any error that slips through is logged and shown once, instead of closing FastShare.
        DispatcherUnhandledException += (_, args) =>
        {
            AppLog.Error("Unexpected error", args.Exception);
            args.Handled = true;
            ShowNotice("FastShare hit a problem", "It kept running. Details are in the FastShare log.", null, plain: true);
        };
        TaskScheduler.UnobservedTaskException += (_, args) =>
        {
            AppLog.Error("Background task failed", args.Exception);
            args.SetObserved();
        };
        _instance = new Mutex(true, @"Local\FastShare.Instance", out var isFirst);
        _showSignal = new EventWaitHandle(false, EventResetMode.AutoReset, @"Local\FastShare.Show");
        // Started from "Send with FastShare" in Explorer's right-click menu.
        var (shellTarget, shellPaths) = ShellMenu.Parse(e.Args);
        if (!isFirst)
        {
            // Already running in the tray: hand it the files, or bring its window forward, instead of starting twice.
            if (shellPaths.Length == 0 || !ShellMenu.HandOff(shellPaths, shellTarget))
            {
                ShellMenu.LetRunningCopyComeForward();
                _showSignal.Set();
            }
            Shutdown();
            return;
        }
        // Listen at once: Explorer starts one copy per selected file, and the others hand their files here.
        ShellMenu.Listen((paths, target) => Dispatcher.InvokeAsync(() =>
        {
            ShowMainWindow();
            _window?.SelectFromShell(paths, target);
        }));
        _showWait = ThreadPool.RegisterWaitForSingleObject(_showSignal,
            (_, _) => Dispatcher.InvokeAsync(ShowMainWindow), null, Timeout.Infinite, executeOnlyOnce: false);

        BackgroundHost host;
        try { host = new BackgroundHost(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or System.Security.Cryptography.CryptographicException)
        {
            AppLog.Error("Couldn't start", error);
            MessageBox.Show($"FastShare couldn't start: {error.Message}", "FastShare", MessageBoxButton.OK, MessageBoxImage.Error);
            Shutdown();
            return;
        }
        AppLog.Info("Started");
        Host = host;
        host.ApproveOffer = AskToAcceptAsync;
        host.ConfirmPairing = ConfirmPairingAsync;
        // First Wi-Fi Direct link with a phone: Android shows a PIN once, typed here.
        FastShare.Windows.Networking.WifiDirectLink.AskForPin = (phone, token) => PromptWindow.AskForNumberAsync(
            $"Link with {phone}",
            $"Tap Connect on {phone} and type the PIN it shows. This is only needed the first time; after that files go straight to it at full speed while both stay on your Wi-Fi.",
            "Link", token);
        FastShare.Windows.Networking.WifiDirectLink.ShowPin = (phone, pin) => Dispatcher.InvokeAsync(() =>
            _ = PromptWindow.AskAsync($"Link with {phone}", $"Type this PIN on {phone}. Only needed the first time.", pin, "Done", "Close", CancellationToken.None));
        // Real Windows notifications when this copy is installed (Velopack's Start-menu shortcut names it); otherwise the
        // corner card and the tray balloon, as before.
        _toasts = Toasts.TryCreate(Updates.Shared.AppId);
        if (_toasts is not null) _toasts.Clicked += action => Dispatcher.InvokeAsync(() => OnToastClicked(action));
        // A paired phone locked this PC: say so, so it is never a mystery (it waits in the notification centre for sign-in).
        host.LockedByPhone += phone => Dispatcher.InvokeAsync(() =>
            ShowNotice($"Locked by {phone} using FastShare", "Turn this off in FastShare Settings.", null, plain: true));
        DateTime? receiveStarted = null;
        host.ReceiveStarted += offer => { receiveStarted = DateTime.Now; Dispatcher.InvokeAsync(() => BeginReceive(offer)); };
        // A receive that ends without its files ends the corner card too (it used to stay on "starting").
        host.StatusChanged += status =>
        {
            if (status == "Transfer cancelled") Dispatcher.InvokeAsync(() => StopReceive(cancelled: true));
            else if (status.StartsWith("Transfer stopped", StringComparison.Ordinal))
                Dispatcher.InvokeAsync(() => StopReceive(cancelled: false));
        };
        host.ProgressChanged += progress =>
        {
            UpdateTooltip(progress);
            if (progress.Direction != "Receiving") return;
            Dispatcher.InvokeAsync(() =>
            {
                if (_toasts?.IsReceiving == true) _toasts.ReceivingProgress(_receivingNames, progress);
                else ReceiveCard.Progress(progress);
            });
        };
        host.Received += summary =>
        {
            // Every receive goes in History, window open or not.
            var paths = summary.SavedPaths ?? (summary.FirstSavedPath is { } first ? [first] : []);
            if (paths.Count > 0)
                History.Add(ReceivedHistory(summary, paths, receiveStarted is { } started ? (DateTime.Now - started).TotalSeconds : null));
            // Text or a link sent from a phone lands on the clipboard, ready to paste (unless turned off in Settings).
            var text = paths.Count == 1 && host.Settings.CopyReceivedText ? FastShare.Windows.Storage.TextShare.Read(paths[0]) : null;
            Dispatcher.InvokeAsync(() => FinishReceiveAsync(summary, paths, text));
        };
        CreateTray();
        // Send what you copied to your phone with a shortcut, only if one was picked in Settings (off by default).
        ApplyClipboardShortcut(host.Settings.ClipboardShortcut);
        try { host.Settings.ApplyStartAtLogin(); }
        catch (Exception error) when (error is UnauthorizedAccessException or System.Security.SecurityException) { }
        // The right-click submenu lists paired devices, most recently sent to first: keep it current, off the UI thread.
        UpdateShellMenu();
        host.Trust.Changed += UpdateShellMenu;
        History.Changed += UpdateShellMenu;
        ApplyNetSpeedMeter(host.Settings.ShowNetSpeed);

        var background = e.Args.Contains("--background", StringComparer.OrdinalIgnoreCase) && shellPaths.Length == 0;
        if (!background) ShowMainWindow();
        if (shellPaths.Length > 0) ShellMenu.Queue(shellPaths, shellTarget);
        await host.StartAsync();
        if (background) PowerProfile.EnterIdle();
        Updates.Shared.ReadyToRestart += version => Dispatcher.InvokeAsync(() =>
        {
            if (_toasts?.Notice($"FastShare {version} is ready", "Restart to update. It takes a second.",
                    ToastClick.For(new ToastAction(ToastActionKind.RestartToUpdate)), "Restart") == true) return;
            _balloonIsUpdate = true; _balloonLink = null; _balloonIsPlain = false;
            _tray?.ShowBalloonTip(8000, $"FastShare {version} is ready", "Click to restart and update. It takes a second.", Forms.ToolTipIcon.None);
        });
        Updates.Shared.StartDailyChecks();
    }

    /// <summary>Shows the network speed on the taskbar, or removes it (Settings → Network speed on the taskbar).</summary>
    public void ApplyNetSpeedMeter(bool on)
    {
        if (on && _netMeter is null)
        {
            try
            {
                _netMeter = new Ui.NetSpeedMeter();
                _netMeter.Begin();
            }
            catch (Exception error) when (error is System.Net.NetworkInformation.NetworkInformationException or InvalidOperationException)
            {
                AppLog.Warn("Couldn't start the network speed meter", error);
                _netMeter?.Close();
                _netMeter = null;
            }
        }
        else if (!on && _netMeter is not null)
        {
            _netMeter.Close();
            _netMeter = null;
        }
    }

    /// <summary>Puts received text on the clipboard. The clipboard can be busy for a moment, so it tries a few times.</summary>
    private static bool CopyToClipboard(string text, string sender)
    {
        for (var attempt = 1; attempt <= 5; attempt++)
        {
            try
            {
                System.Windows.Clipboard.SetText(text);
                AppLog.Info($"Copied text from {sender} to the clipboard ({text.Length} characters)");
                return true;
            }
            catch (System.Runtime.InteropServices.COMException) when (attempt < 5) { System.Threading.Thread.Sleep(100); }
            catch (System.Runtime.InteropServices.COMException error) { AppLog.Warn("Couldn't copy received text to the clipboard", error); }
        }
        return false;
    }

    /// <summary>The text on the clipboard, or null. The clipboard can be busy for a moment, so it tries a few times.</summary>
    private static string? ReadClipboard()
    {
        for (var attempt = 1; attempt <= 5; attempt++)
        {
            try { return System.Windows.Clipboard.ContainsText() ? System.Windows.Clipboard.GetText() : null; }
            catch (System.Runtime.InteropServices.COMException) when (attempt < 5) { System.Threading.Thread.Sleep(100); }
            catch (System.Runtime.InteropServices.COMException error) { AppLog.Warn("Couldn't read the clipboard", error); }
        }
        return null;
    }

    /// <summary>Rewrites the right-click menu and "Send to" in the background (registry and disk work stay off the UI thread).</summary>
    public void UpdateShellMenu()
    {
        if (Host is { } host) _ = Task.Run(() => ShellMenu.Update(host));
    }

    /// <summary>The shortcut was pressed: send the copied text to the paired phone last sent to, then say how it went.</summary>
    private async Task SendClipboardAsync()
    {
        if (Host is not { } host) return;
        var message = await host.SendClipboardAsync(ReadClipboard());
        ShowNotice("FastShare", message, null, plain: true);
    }

    /// <summary>
    /// A short notice: a Windows notification, or the tray balloon when those are off. Clicking it opens
    /// <paramref name="link"/>, or, for a plain notice, does nothing.
    /// </summary>
    private void ShowNotice(string title, string body, Uri? link, bool plain = false)
    {
        var click = link is null ? null : ToastClick.Link(link);
        if (_toasts?.Notice(title, body, click, click is null ? null : "Open link") == true) return;
        _balloonIsUpdate = false;
        _balloonLink = link;
        _balloonIsPlain = plain;
        _tray?.ShowBalloonTip(4000, title, body, Forms.ToolTipIcon.None);
    }

    /// <summary>The names in the receive under way, for the receiving notification's file line.</summary>
    private string[] _receivingNames = [];
    private string _receivingFrom = "";

    /// <summary>
    /// Files start arriving: the corner card with its receive effect, as before. The receiving notification (Penpot 26 · 3)
    /// only stands in when the card couldn't be shown; never both. While the main window is in front neither shows, since
    /// it already shows the transfer.
    /// </summary>
    private void BeginReceive(IncomingOffer offer)
    {
        _receivingNames = offer.Files.Select(file => file.DisplayName).ToArray();
        _receivingFrom = offer.SenderName;
        _toasts?.EndReceiving();
        try { ReceiveCard.Begin(offer); }
        catch (InvalidOperationException error) { AppLog.Warn("Couldn't show the receive card", error); }
        if (ReceiveSurface.UseReceivingToast(ReceiveCard.IsShowing, ReceiveCard.MainWindowInFront())) _toasts?.BeginReceiving(offer.SenderName, _receivingNames);
    }

    /// <summary>The receive ended without its files.</summary>
    private void StopReceive(bool cancelled)
    {
        if (_toasts?.IsReceiving != true)
        {
            ReceiveCard.Stopped(cancelled ? "cancelled" : "stopped, nothing was saved");
            return;
        }
        _toasts.EndReceiving();
        _toasts.Notice($"Stopped receiving from {_receivingFrom}", cancelled ? "Incomplete files were removed" : "Nothing was saved");
    }

    /// <summary>
    /// The files are saved: the corner card turns into its saved state as before, and the done notification (Open, Show in
    /// folder) goes to the notification centre so it is still there after the card closes. It pops up only when it stood in
    /// for the card. Text copied to the clipboard gets its own notice ("Link from ...") instead of the done notification.
    /// </summary>
    private async Task FinishReceiveAsync(ReceivedSummary summary, IReadOnlyList<string> paths, string? text)
    {
        var onToast = _toasts?.IsReceiving == true;
        if (!onToast) ReceiveCard.Finish(summary);
        var copied = text is not null && CopyToClipboard(text, summary.SenderName);
        var notice = copied ? FastShare.Windows.Storage.TextShare.Notice(text!, summary.SenderName) : default;
        if (copied && _toasts is { } toasts)
        {
            var click = notice.Link is { } link ? ToastClick.Link(link) : null;
            if (toasts.Notice(notice.Title, "Copied — paste it anywhere", click, click is null ? null : "Open link"))
            {
                toasts.EndReceiving();
                return;
            }
        }
        var done = ReceiveSurface.Done(onToast, ReceiveCard.IsShowing);
        if (!await ShowReceivedToastAsync(summary, paths, done) && onToast) ReceiveCard.Finish(summary);
        if (copied) ShowNotice(notice.Title, notice.Body, notice.Link);
    }

    private async Task<bool> ShowReceivedToastAsync(ReceivedSummary summary, IReadOnlyList<string> paths, DoneToast done)
    {
        if (_toasts is not { } toasts || done == DoneToast.None) return false;
        var folder = SaveFolder.FolderOf(summary.FirstSavedPath) ?? BackgroundHost.Downloads;
        var open = new ToastAction(ToastActionKind.Open, summary.FileCount == 1 && summary.FirstSavedPath is { } only ? only : folder);
        var showInFolder = new ToastAction(ToastActionKind.ShowInFolder, summary.FirstSavedPath ?? folder);
        var pictures = await Toasts.PicturesAsync(paths);
        var names = paths.Select(Path.GetFileName).OfType<string>().ToArray();
        return toasts.Received(ToastCopy.DoneTitle(names, summary.FileCount, summary.SenderName),
            ToastCopy.DoneDetail(folder, summary.TotalBytes, summary.FileCount), pictures, open, showInFolder, quiet: done == DoneToast.Quiet);
    }

    /// <summary>A notification or one of its buttons was clicked.</summary>
    private void OnToastClicked(ToastAction action)
    {
        try
        {
            switch (action.Kind)
            {
                case ToastActionKind.ShowWindow:
                    ShowMainWindow();
                    break;
                case ToastActionKind.Open when File.Exists(action.Path) || Directory.Exists(action.Path):
                    Process.Start(new ProcessStartInfo(action.Path!) { UseShellExecute = true });
                    break;
                case ToastActionKind.ShowInFolder when File.Exists(action.Path):
                    Process.Start("explorer.exe", $"/select,\"{action.Path}\"");
                    break;
                case ToastActionKind.ShowInFolder when Directory.Exists(action.Path):
                    Process.Start(new ProcessStartInfo(action.Path!) { UseShellExecute = true });
                    break;
                case ToastActionKind.CancelReceive:
                    Host?.CancelIncoming();
                    break;
                case ToastActionKind.RestartToUpdate:
                    Updates.Shared.RestartIntoUpdate();
                    break;
            }
        }
        catch (System.ComponentModel.Win32Exception error) { AppLog.Warn("Couldn't open what the notification pointed to", error); }
    }

    public void ShowMainWindow()
    {
        if (_window is null)
        {
            _window = new MainWindow();
            _window.Closed += (_, _) => _window = null;
            _window.Show();
        }
        else
        {
            _window.Show();
            if (_window.WindowState == WindowState.Minimized) _window.WindowState = WindowState.Normal;
        }
        _window.Activate();
    }

    /// <summary>Explains once that closing the window doesn't stop FastShare.</summary>
    public void NoteStillRunning()
    {
        if (Host is not { } host || host.Settings.CloseNoticeShown) return;
        host.Settings.CloseNoticeShown = true;
        host.Settings.Save();
        _balloonLink = null; _balloonIsPlain = false;
        _tray?.ShowBalloonTip(5000, "FastShare is still running", "Your devices can still send you files. To stop it, right-click this icon and choose Quit.", Forms.ToolTipIcon.None);
    }

    /// <summary>
    /// Only devices that aren't paired are asked (Penpot 26 · 1): the sender's previews, a warning for apps and programs, and
    /// "Decline and block", which refuses that device without a prompt from now on.
    /// </summary>
    private static async Task<bool> AskToAcceptAsync(IncomingOffer offer, CancellationToken cancellationToken)
    {
        var total = offer.Files.Sum(file => file.SizeBytes);
        // A sent folder counts as one item, as on the phone.
        var items = offer.Files.Count(file => file.Folder is null) +
                    offer.Files.Where(file => file.Folder is not null).Select(file => file.Folder!.Split('/')[0]).Distinct().Count();
        // Decoded here, off the UI thread, with the size checked first.
        var pictures = Ui.OfferPictures.DecodeAll(offer.Previews);
        var tiles = offer.Files.Take(4).Select(file => new OfferTile(file.DisplayName,
            pictures.GetValueOrDefault(file.DisplayName), file.MimeType.StartsWith("video/", StringComparison.OrdinalIgnoreCase),
            Ui.RiskyFiles.IsRisky(file.DisplayName) ? Ui.RiskyFiles.Label(file.DisplayName) : null)).ToArray();
        var prompt = new OfferPrompt($"{offer.SenderName} wants to share",
            $"Not paired · {(items == 1 ? "1 item" : $"{items} items")} · {FastShare.Windows.MainWindow.FormatBytes(total)}",
            tiles, Ui.RiskyFiles.Note(offer.Files.Select(file => file.DisplayName)),
            offer.PeerFingerprint is null ? null : "Decline and block");
        var answer = await PromptWindow.AskOfferAsync(prompt, cancellationToken).ConfigureAwait(false);
        if (answer == OfferAnswer.Block && offer.PeerFingerprint is { } fingerprint && (Current as App)?.Host is { } host && !host.Trust.IsTrusted(fingerprint))
        {
            host.Blocked.Block(fingerprint, offer.SenderName);
            AppLog.Info("Blocked a device that isn't paired");
        }
        return answer == OfferAnswer.Accept;
    }

    private static Task<bool> ConfirmPairingAsync(PairingRequest request, CancellationToken cancellationToken) => PromptWindow.AskAsync(
        $"Pair with {request.PeerName}?",
        "Check that this code is the same on both devices. Once paired, this device accepts its files without asking.",
        request.Code, "Pair", "Cancel", cancellationToken);

    private void UpdateTooltip(TransferProgress progress)
    {
        var now = Environment.TickCount64;
        if (now - _lastTooltipTick < 1000 || _tray is null) return;
        _lastTooltipTick = now;
        var percent = progress.TotalBytes <= 0 ? 0 : progress.CompletedBytes * 100 / progress.TotalBytes;
        var text = progress.CompletedBytes >= progress.TotalBytes ? "FastShare" : $"FastShare: {progress.Direction.ToLowerInvariant()} {percent}%";
        _tray.Text = text;
    }

    private void CreateTray()
    {
        var menu = new Forms.ContextMenuStrip();
        menu.Items.Add("Open FastShare", null, (_, _) => ShowMainWindow());
        // Who can send without being paired: one radio-style group, the choice in force is ticked.
        var receiveItems = new (Networking.ReceiveChoice Choice, string Text)[]
        {
            (Networking.ReceiveChoice.OnlyMyDevices, "Only my devices"),
            (Networking.ReceiveChoice.TwoMinutes, "Anyone · 2 minutes"),
            (Networking.ReceiveChoice.TenMinutes, "Anyone · 10 minutes"),
            (Networking.ReceiveChoice.ThirtyMinutes, "Anyone · 30 minutes"),
            (Networking.ReceiveChoice.Always, "Anyone · always on"),
        }.Select(entry => (entry.Choice, entry.Text, Item: new Forms.ToolStripMenuItem(entry.Text, null, (_, _) => Host?.ApplyReceiveChoice(entry.Choice)))).ToArray();
        menu.Items.Add(new Forms.ToolStripSeparator());
        foreach (var entry in receiveItems) menu.Items.Add(entry.Item);
        menu.Items.Add(new Forms.ToolStripSeparator());
        menu.Opening += (_, _) =>
        {
            var current = Host is { } host ? Networking.ReceiveChoices.Current(host.Policy.OnlyMyDevices, host.Policy.Window) : Networking.ReceiveChoice.Always;
            foreach (var (choice, text, item) in receiveItems)
            {
                item.Checked = choice == current;
                var left = Host?.Policy.Window.Remaining ?? TimeSpan.Zero;
                item.Text = item.Checked && Networking.ReceiveChoices.Minutes(choice) is not null ? $"{text} ({(int)left.TotalMinutes}:{left.Seconds:00} left)" : text;
            }
        };
        menu.Items.Add("Quit", null, async (_, _) => await QuitAsync());
        _tray = new Forms.NotifyIcon { Icon = AppIcon(), Text = "FastShare", Visible = true, ContextMenuStrip = menu };
        _tray.MouseClick += (_, click) => { if (click.Button == Forms.MouseButtons.Left) ShowMainWindow(); };
        _tray.BalloonTipClicked += (_, _) =>
        {
            // The update notice restarts into the new version; any other notice opens the received files.
            if (_balloonIsUpdate) { _balloonIsUpdate = false; Updates.Shared.RestartIntoUpdate(); }
            // Only http and https links get here (TextShare.Notice): never another kind of address from another device.
            else if (_balloonLink is { } link) { _balloonLink = null; Process.Start(new ProcessStartInfo(link.AbsoluteUri) { UseShellExecute = true }); }
            else if (_balloonIsPlain) _balloonIsPlain = false;
            else Process.Start(new ProcessStartInfo(Host?.LastSavedFolder ?? BackgroundHost.Downloads) { UseShellExecute = true });
        };
        _tray.BalloonTipClosed += (_, _) => { _balloonIsUpdate = false; _balloonLink = null; _balloonIsPlain = false; };
    }

    /// <summary>The app icon at tray size, falling back to a drawn one.</summary>
    private static Icon AppIcon()
    {
        try
        {
            if (GetResourceStream(new Uri("pack://application:,,,/FastShare.ico"))?.Stream is { } stream)
                using (stream) return new Icon(stream, Forms.SystemInformation.SmallIconSize);
        }
        catch (Exception error) when (error is IOException or ArgumentException) { }
        return DrawIcon();
    }

    private static Icon DrawIcon()
    {
        using var bitmap = new Bitmap(32, 32);
        using (var graphics = Graphics.FromImage(bitmap))
        {
            graphics.SmoothingMode = SmoothingMode.AntiAlias;
            using var fill = new LinearGradientBrush(new Rectangle(0, 0, 32, 32), Color.FromArgb(0x8C, 0xA6, 0xFF), Color.FromArgb(0xB7, 0x9B, 0xFF), 45f);
            graphics.FillEllipse(fill, 1, 1, 30, 30);
            graphics.FillPolygon(Brushes.White, [new(18, 5), new(9, 18), new(15, 18), new(13, 27), new(23, 13), new(17, 13)]);
        }
        return Icon.FromHandle(bitmap.GetHicon());
    }

    /// <summary>Background running is off, so closing the window ends the app.</summary>
    public void QuitAfterWindowClosed() => Dispatcher.InvokeAsync(async () => await QuitAsync());

    private async Task QuitAsync()
    {
        if (_quitting) return;
        _quitting = true;
        // Stops anything the window is doing (sends, code sessions), so the hotspot is restored before exit.
        if (_window is not null) await _window.StopEverythingAsync();
        _window?.Close();
        if (_tray is not null) _tray.Visible = false;
        _toasts?.Close();
        _showWait?.Unregister(null);
        _hotkey?.Dispose();
        _hotkey = null;
        ApplyNetSpeedMeter(false);
        if (Host is not null) await Host.DisposeAsync();
        Shutdown();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        _tray?.Dispose();
        _showSignal?.Dispose();
        _instance?.Dispose();
        base.OnExit(e);
    }

    /// <summary>
    /// The History entry for a receive, timed as the done screen times it: the receiver's own first-to-last-byte time,
    /// or the time since the offer only when no bytes were timed (every file was already here).
    /// </summary>
    internal static HistoryEntry ReceivedHistory(ReceivedSummary summary, IReadOnlyList<string> paths, double? sinceOffer) =>
        new(DateTime.Now, true, summary.SenderName, paths, summary.TotalBytes, summary.Seconds ?? sinceOffer);
}
