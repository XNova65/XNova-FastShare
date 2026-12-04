using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Media.Animation;
using System.Windows.Threading;
using FastShare.Windows.Background;
using FastShare.Windows.Networking;
using FastShare.Windows.Storage;

namespace FastShare.Windows;

/// <summary>
/// The receive effect on the desktop, as on the phone: a liquid pill rises in the screen corner while files
/// arrive (it fills as the bytes come in; its X stops them), then turns into the saved card with the first
/// file's real picture outlined in green, and Open.
/// </summary>
public partial class ReceiveCard : Window
{
    private static ReceiveCard? _current;
    private readonly DispatcherTimer _autoHide = new() { Interval = TimeSpan.FromSeconds(9) };
    // Keeps the pill up long enough to be seen before the saved card replaces it.
    private readonly Ui.PillHold _hold = new();
    // Which picture the pill shows, and which receive it is for.
    private readonly Ui.PillPicture _picture = new();
    private DispatcherTimer? _holdTimer;
    private string? _savedPath;
    private string _sender = "";
    private int _fileCount;
    private string[] _names = [];
    private string _noun = "files";

    private ReceiveCard()
    {
        InitializeComponent();
        _autoHide.Tick += (_, _) => SlideAway();
        Loaded += (_, _) =>
        {
            var area = FastShare.Windows.Background.ScreenPlacement.WorkAreaFor(this);
            _area = area;
            var at = Place(area, new Size(ActualWidth, ActualHeight));
            Left = at.X;
            Top = at.Y;
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            Card.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(220)));
            Slide.BeginAnimation(System.Windows.Media.TranslateTransform.YProperty, new DoubleAnimation(36, 0, TimeSpan.FromMilliseconds(320)) { EasingFunction = ease });
        };
        // Keep it in the corner as it grows when the buttons appear.
        SizeChanged += (_, _) => Top = Place(_area, new Size(ActualWidth, ActualHeight)).Y;
    }

    /// <summary>Hidden while the main window is in front, since it already shows the transfer.</summary>
    internal static bool MainWindowInFront() =>
        Application.Current.Windows.OfType<MainWindow>().Any(window => window.IsVisible && window.IsActive);

    public static void Begin(IncomingOffer offer)
    {
        if (MainWindowInFront()) return;
        var card = _current ??= Create();
        card._autoHide.Stop();
        card._autoHide.Interval = TimeSpan.FromSeconds(9);
        card.Revive();
        card._sender = offer.SenderName;
        card._fileCount = offer.Files.Count;
        card._names = offer.Files.Select(file => file.DisplayName).ToArray();
        card._noun = Noun(card._names);
        card._savedPath = null;
        card.TitleText.Text = offer.Files.Count == 1 ? offer.Files[0].DisplayName : $"{offer.Files.Count} {card._noun} · 1 of {offer.Files.Count}";
        card.DetailText.Text = $"{offer.SenderName} · starting";
        card.SpeedText.Text = "";
        card.PillThumb.Source = null;
        // The pill shows the offer's preview as soon as it decodes; without one, the first photo or video saved (Progress).
        if (card._picture.Begin(card._names, offer.Previews) is { } preview)
        {
            var round = card._picture.Round;
            _ = Task.Run(() => Ui.OfferPictures.Decode(preview))
                .ContinueWith(task => card.Dispatcher.InvokeAsync(() => card.ShowPillPicture(round, task.IsCompletedSuccessfully ? task.Result : null)), TaskScheduler.Default);
        }
        card.Liquid.BeginAnimation(WidthProperty, null);
        card.Liquid.Width = 64;
        card.Liquid.Visibility = Visibility.Visible;
        card.Pill.Visibility = Visibility.Visible;
        card.Actions.Visibility = Visibility.Collapsed;
        card.StopButton.IsEnabled = true;
        // A saved card still held back for an earlier receive is dropped: this pill gets its own full time.
        card.StopHoldTimer();
        card._hold.Shown(DateTime.UtcNow);
        if (!card.IsVisible) card.Show();
    }

    public static void Progress(TransferProgress progress)
    {
        if (_current is { } saving && progress.SavedPath is { } saved) saving.LoadPillPicture(saving._picture.Saved(saved));
        if (_current is not { } card || card.Actions.Visibility == Visibility.Visible || !card.StopButton.IsEnabled || card._hold.Finishing) return;
        var fraction = progress.TotalBytes <= 0 ? 0 : Math.Clamp((double)progress.CompletedBytes / progress.TotalBytes, 0, 1);
        var width = Math.Max(64, card.Pill.ActualWidth * fraction);
        card.Liquid.BeginAnimation(WidthProperty, new DoubleAnimation(width, TimeSpan.FromMilliseconds(240)) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
        var index = Array.IndexOf(card._names, progress.CurrentFile);
        if (card._fileCount > 1 && index >= 0) card.TitleText.Text = $"{card._fileCount} {card._noun} · {index + 1} of {card._fileCount}";
        card.DetailText.Text = $"{card._sender} · {(int)(fraction * 100)}%";
        if (progress.BytesPerSecond > 0) card.SpeedText.Text = $"{progress.BytesPerSecond / 1e6:0} MB/s";
    }

    public static void Finish(ReceivedSummary summary)
    {
        var card = _current;
        if (card is null)
        {
            if (MainWindowInFront()) return;
            card = _current = Create();
            card.Show();
        }
        // A fast receive keeps the pill up for the rest of its minimum time, the liquid filling to full, before the
        // saved card comes; the 9 s auto-hide then counts from when the saved card shows.
        card.StopHoldTimer();
        var wait = card.Pill.Visibility == Visibility.Visible ? card._hold.Finished(DateTime.UtcNow) : TimeSpan.Zero;
        if (wait <= TimeSpan.Zero)
        {
            card._hold.Stopped();
            ShowSaved(card, summary);
            return;
        }
        card.FillUp(Ui.PillHold.FillTime(wait));
        var round = card._hold.Round;
        var timer = new DispatcherTimer { Interval = wait };
        timer.Tick += (_, _) =>
        {
            timer.Stop();
            if (card._holdTimer == timer) card._holdTimer = null;
            if (card._hold.Settled(round) && !card._leaving) ShowSaved(card, summary);
        };
        card._holdTimer = timer;
        timer.Start();
    }

    /// <summary>Loads the picture of the saved file at [path] for the pill, off the UI thread (same thumbnails as the saved card).</summary>
    private void LoadPillPicture(string? path)
    {
        if (path is null) return;
        var round = _picture.Round;
        _ = Ui.Thumbnails.GetAsync(path, 200)
            .ContinueWith(task => Dispatcher.InvokeAsync(() => ShowPillPicture(round, task.IsCompletedSuccessfully ? task.Result : null)), TaskScheduler.Default);
    }

    /// <summary>
    /// A pill picture came back for receive [round]: shown when it is still this receive's and a real picture (a type icon
    /// keeps the placeholder box). When it was none, a photo or video saved meanwhile is tried instead.
    /// </summary>
    private void ShowPillPicture(int round, System.Windows.Media.ImageSource? picture)
    {
        var isPicture = picture is not null && !Ui.RoundedPicture.IsIcon(picture);
        if (_picture.Loaded(round, isPicture, out var next)) PillThumb.Source = picture;
        else LoadPillPicture(next);
    }

    /// <summary>The files are all in: the liquid rises to full over [time] and the pill says 100%.</summary>
    private void FillUp(TimeSpan time)
    {
        Liquid.BeginAnimation(WidthProperty, new DoubleAnimation(FullLiquidWidth(Pill.ActualWidth, Width), time) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
        DetailText.Text = $"{_sender} · 100%";
    }

    /// <summary>
    /// The liquid's width when full: the pill's laid-out width, or, before layout has run (0), the window's design
    /// width less the shadow room on each side, so a "100%" pill is really full.
    /// </summary>
    internal static double FullLiquidWidth(double pillWidth, double windowWidth)
    {
        var full = pillWidth > 0 ? pillWidth : windowWidth - 2 * ShadowRoom;
        return Math.Max(64, double.IsNaN(full) ? 64 : full);
    }

    private void StopHoldTimer()
    {
        _holdTimer?.Stop();
        _holdTimer = null;
    }

    /// <summary>Turns the pill into the saved card with the first file's picture, and starts its auto-hide.</summary>
    private static void ShowSaved(ReceiveCard card, ReceivedSummary summary)
    {
        card._savedPath = summary.FirstSavedPath;
        card._fileCount = summary.FileCount;
        var paths = summary.SavedPaths ?? (summary.FirstSavedPath is { } only ? [only] : []);
        var name = summary.FirstSavedPath is { } path ? Path.GetFileName(path) : "files";
        card.SavedTitle.Text = summary.FileCount == 1 ? name : $"{summary.FileCount} {Noun(paths.Select(Path.GetFileName).OfType<string>().ToArray())}";
        card.SavedDetail.Text = $"{summary.SenderName} · {MainWindow.FormatBytes(summary.TotalBytes)} · checked";
        ShowPicture(card, null, null);
        if (summary.FirstSavedPath is { } first)
            _ = Ui.Thumbnails.GetAsync(first, 200).ContinueWith(task => card.Dispatcher.InvokeAsync(() => ShowPicture(card, first, task.Result)), TaskScheduler.Default);
        card.Pill.Visibility = Visibility.Collapsed;
        card.Actions.Visibility = Visibility.Visible;
        // The saved card settles in with a small spring, as on the phone.
        var spring = new ElasticEase { Oscillations = 1, Springiness = 6, EasingMode = EasingMode.EaseOut };
        card.SavedScale.BeginAnimation(System.Windows.Media.ScaleTransform.ScaleXProperty, new DoubleAnimation(0.94, 1, TimeSpan.FromMilliseconds(480)) { EasingFunction = spring });
        card.SavedScale.BeginAnimation(System.Windows.Media.ScaleTransform.ScaleYProperty, new DoubleAnimation(0.94, 1, TimeSpan.FromMilliseconds(480)) { EasingFunction = spring });
        PlaySound("Notification.Default", IntPtr.Zero, SoundAlias | SoundAsync | SoundNoDefault);
        // A full 9 s from now, even if a stop's shorter countdown was set or running before.
        card._autoHide.Stop();
        card._autoHide.Interval = TimeSpan.FromSeconds(9);
        card._autoHide.Start();
    }

    /// <summary>The see-through room round the card on every side (its Margin in ReceiveCard.xaml), so the whole shadow fits.</summary>
    internal const double ShadowRoom = 32;

    /// <summary>
    /// Puts the first file's picture in the saved card's box, filling it, as the phone does; a file with no picture of
    /// its own shows its type icon whole in the middle instead. A null [path] empties the box while the picture loads.
    /// </summary>
    internal static void ShowPicture(ReceiveCard card, string? path, System.Windows.Media.ImageSource? picture)
    {
        if (path is not null && picture is null) picture = Ui.FileIcons.Draw(path, 112);
        card.SavedPicture.FileName = path;
        card.SavedPicture.Source = picture;
    }

    /// <summary>
    /// The receive ended without the files (the sender stopped, the link broke, or it was cancelled here): say so and
    /// slide away, instead of staying on "starting" or a percentage. Incomplete files were already removed.
    /// </summary>
    public static void Stopped(string why)
    {
        // Once the files are all in the saved card is on its way (only held for the pill's minimum time): leave it be.
        if (_current is not { } card || card.Actions.Visibility == Visibility.Visible || !card.IsVisible || card._hold.Finishing) return;
        // A stop shows at once; it's never held back like the saved card.
        card._hold.Stopped();
        card.StopHoldTimer();
        card.Liquid.BeginAnimation(WidthProperty, null);
        card.Liquid.Visibility = Visibility.Collapsed;
        card.SpeedText.Text = "";
        card.DetailText.Text = $"{card._sender} · {why}";
        card.StopButton.IsEnabled = false;
        card._autoHide.Stop();
        card._autoHide.Interval = TimeSpan.FromSeconds(5);
        card._autoHide.Start();
    }

    /// <summary>"photos" when every file is a picture, "videos" for videos, otherwise "files".</summary>
    internal static string Noun(string[] names)
    {
        static string Ext(string name) => Path.GetExtension(name).ToLowerInvariant();
        if (names.Length > 0 && names.All(name => Ext(name) is ".jpg" or ".jpeg" or ".png" or ".heic" or ".webp" or ".gif" or ".bmp")) return "photos";
        if (names.Length > 0 && names.All(name => Ext(name) is ".mp4" or ".mov" or ".mkv" or ".avi" or ".webm" or ".3gp")) return "videos";
        return "files";
    }

    /// <summary>True while the card is on screen.</summary>
    internal static bool IsShowing => _current is { IsVisible: true };

    /// <summary>The card's height on screen, so prompts can sit above it instead of on top of it.</summary>
    public static double VisibleHeight => _current is { IsVisible: true } card ? HeightBelowPrompts(card.ActualHeight) : 0;

    /// <summary>Where the window goes in the bottom-right corner of [area], for a window of [size].</summary>
    /// The window is flush with the work area's corner and never past it (so it doesn't cover the taskbar or reach the next
    /// screen); its see-through margin holds the shadow, which puts the card itself 32 px in.
    internal static Point Place(Rect area, Size size) =>
        new(Math.Max(area.Left, area.Right - size.Width), Math.Max(area.Top, area.Bottom - size.Height));

    /// <summary>How much room prompts leave below themselves for a card window [windowHeight] tall.</summary>
    /// A prompt sits 8 px above this, and its own 12 px margin puts its card 24 px above this card, as before the window
    /// grew to hold the shadow: the card's height, its top margin, less 28.
    internal static double HeightBelowPrompts(double windowHeight) => Math.Max(0, windowHeight - ShadowRoom + 4);

    private bool _leaving;
    private Rect _area = SystemParameters.WorkArea;

    /// <summary>A new transfer arrived while the card was sliding away: bring it back instead of closing.</summary>
    private void Revive()
    {
        if (!_leaving) return;
        _leaving = false;
        Card.BeginAnimation(OpacityProperty, null);
        Slide.BeginAnimation(System.Windows.Media.TranslateTransform.YProperty, null);
        Card.Opacity = 1;
        Slide.Y = 0;
    }

    private static ReceiveCard Create()
    {
        var card = new ReceiveCard();
        card.Closed += (_, _) =>
        {
            card.StopHoldTimer();
            card._autoHide.Stop();
            if (_current == card) _current = null;
        };
        return card;
    }

    private void SlideAway()
    {
        _autoHide.Stop();
        StopHoldTimer();
        _leaving = true;
        var fade = new DoubleAnimation(1, 0, TimeSpan.FromMilliseconds(200));
        fade.Completed += (_, _) => { if (_leaving) Close(); };
        Card.BeginAnimation(OpacityProperty, fade);
        Slide.BeginAnimation(System.Windows.Media.TranslateTransform.YProperty, new DoubleAnimation(0, 24, TimeSpan.FromMilliseconds(200)));
    }

    private void Open_Click(object sender, RoutedEventArgs e)
    {
        var target = _fileCount == 1 && _savedPath is not null ? _savedPath : SavedFolder();
        try { Process.Start(new ProcessStartInfo(target) { UseShellExecute = true }); }
        catch (System.ComponentModel.Win32Exception) { }
        SlideAway();
    }

    private void ShowInFolder_Click(object sender, RoutedEventArgs e)
    {
        if (_savedPath is not null && File.Exists(_savedPath)) Process.Start("explorer.exe", $"/select,\"{_savedPath}\"");
        else Process.Start(new ProcessStartInfo(SavedFolder()) { UseShellExecute = true });
        SlideAway();
    }

    /// <summary>The folder the received files went to: photos and videos may be in Pictures or Videos, not Downloads.</summary>
    private string SavedFolder() => SaveFolder.FolderOf(_savedPath) ?? BackgroundHost.Downloads;

    private void Close_Click(object sender, RoutedEventArgs e) => SlideAway();

    /// <summary>Stops the files arriving (what's already saved stays; the rest can resume next time).</summary>
    private void Stop_Click(object sender, RoutedEventArgs e)
    {
        // The files are already all in; the pill is only finishing its minimum time, so there's nothing to stop.
        if (!_hold.TryStop()) return;
        StopHoldTimer();
        (Application.Current as App)?.Host?.CancelIncoming();
        StopButton.IsEnabled = false;
        TitleText.Text = $"Stopped receiving from {_sender}";
        DetailText.Text = "Incomplete files were removed";
        SpeedText.Text = "";
        Liquid.Visibility = Visibility.Collapsed;
        _autoHide.Stop();
        _autoHide.Interval = TimeSpan.FromSeconds(2.5);
        _autoHide.Start();
    }

    // Hover keeps it on screen so it doesn't vanish under the pointer.
    protected override void OnMouseEnter(System.Windows.Input.MouseEventArgs e) { base.OnMouseEnter(e); _autoHide.Stop(); }
    protected override void OnMouseLeave(System.Windows.Input.MouseEventArgs e) { base.OnMouseLeave(e); if (Actions.Visibility == Visibility.Visible) _autoHide.Start(); }

    private const uint SoundAsync = 0x0001;
    private const uint SoundNoDefault = 0x0002;
    private const uint SoundAlias = 0x00010000;

    [DllImport("winmm.dll", CharSet = CharSet.Unicode)]
    private static extern bool PlaySound(string sound, IntPtr module, uint flags);
}
