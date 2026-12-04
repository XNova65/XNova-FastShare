using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;
using FastShare.Windows.Background;
using FastShare.Windows.Networking;
using FastShare.Windows.Ui;

namespace FastShare.Windows;

/// <summary>A file in a list (chosen, moving, done or in History), with its real preview once Windows has made it.</summary>
public sealed class FileRow : INotifyPropertyChanged
{
    private ImageSource? _thumb;
    private string _status = "";
    private Brush? _statusBrush;

    public FileRow(string name, string size, string path)
    {
        Name = name;
        Size = size;
        Path = path;
        // A file still on its way has no copy on disk yet: its type icon shows until the real preview can be made.
        if (path.Length > 0) _ = LoadAsync(path);
        else Thumb = Ui.FileIcons.Draw(name, 160);
    }

    public string Name { get; }
    public string Size { get; }
    public override string ToString() => $"{Name}, {Size}";
    public string Path { get; }
    public ImageSource? Thumb { get => _thumb; private set { _thumb = value; Raise(); } }
    public string Status { get => _status; set { if (_status == value) return; _status = value; Raise(); } }
    public Brush? StatusBrush { get => _statusBrush; set { _statusBrush = value; Raise(); } }

    private async Task LoadAsync(string path) => Thumb = await Thumbnails.GetAsync(path, 160);

    public event PropertyChangedEventHandler? PropertyChanged;
    private void Raise([CallerMemberName] string? name = null) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}

public partial class MainWindow
{
    /// <summary>What the Send area shows: choosing files, a transfer in progress, or its result.</summary>
    private enum SendView { Choose, Transfer, Done }

    private SendView _view = SendView.Choose;
    private readonly List<FileRow> _moving = [];
    private string _movingPeer = "";
    private bool _movingReceived;
    private double _liquid;
    private string? _nowFile;
    private string? _doneFolder;

    private static readonly Geometry LinkIcon = Geometry.Parse("M3,4.8 H5.6 A2.2,2.2 0 0 1 5.6,9.2 H3 A2.2,2.2 0 0 1 3,4.8 Z M8.4,4.8 H11 A2.2,2.2 0 0 1 11,9.2 H8.4 A2.2,2.2 0 0 1 8.4,4.8 Z");
    private static readonly Geometry WifiIcon = Geometry.Parse("M1.5,5.5 A8,8 0 0 1 12.5,5.5 M3.8,8.2 A4.8,4.8 0 0 1 10.2,8.2 M6.4,11.2 A0.6,0.6 0 1 0 7.6,11.2 A0.6,0.6 0 1 0 6.4,11.2");
    private static readonly Geometry PhoneIcon = Geometry.Parse("M5.5,1 H8.5 A1.5,1.5 0 0 1 10,2.5 V11.5 A1.5,1.5 0 0 1 8.5,13 H5.5 A1.5,1.5 0 0 1 4,11.5 V2.5 A1.5,1.5 0 0 1 5.5,1 Z");
    private static readonly Geometry LaptopIcon = Geometry.Parse("M3.2,2.5 H10.8 A1.2,1.2 0 0 1 12,3.7 V8.3 A1.2,1.2 0 0 1 10.8,9.5 H3.2 A1.2,1.2 0 0 1 2,8.3 V3.7 A1.2,1.2 0 0 1 3.2,2.5 Z M0.6,11.8 H13.4");

    private Brush Mint => (Brush)FindResource("Mint");
    private Brush Muted => (Brush)FindResource("Muted");
    private static readonly Brush Violet = Frozen(Color.FromRgb(0xB7, 0x9B, 0xFF));

    private static Brush Frozen(Color color) { var brush = new SolidColorBrush(color); brush.Freeze(); return brush; }

    /// <summary>Shows the page for the chosen nav item (and, under Send, the current transfer or result).</summary>
    private void ShowPage()
    {
        var send = SendNav.IsChecked == true;
        SendPage.Visibility = send && _view == SendView.Choose ? Visibility.Visible : Visibility.Collapsed;
        TransferView.Visibility = send && _view == SendView.Transfer ? Visibility.Visible : Visibility.Collapsed;
        if (TransferView.Visibility == Visibility.Visible) NowStage.Start(); else NowStage.Stop();
        DoneView.Visibility = send && _view == SendView.Done ? Visibility.Visible : Visibility.Collapsed;
        HistoryPage.Visibility = HistoryNav.IsChecked == true ? Visibility.Visible : Visibility.Collapsed;
        DevicesPage.Visibility = DevicesNav.IsChecked == true ? Visibility.Visible : Visibility.Collapsed;
        SettingsPage.Visibility = SettingsNav.IsChecked == true ? Visibility.Visible : Visibility.Collapsed;
        if (HistoryNav.IsChecked == true) ShowHistory();
        if (SettingsNav.IsChecked == true) ShowClipboardSettings();
        UpdatePreview();
    }

    private void SetView(SendView view)
    {
        if (_view == view) return;
        _view = view;
        ShowPage();
        FrameworkElement shown = view switch { SendView.Transfer => TransferView, SendView.Done => DoneView, _ => SendPage };
        if (shown.IsVisible) GlideIn(shown);
    }

    /// <summary>A transfer starts: the big preview, the liquid pill and the list of files with their progress.</summary>
    private void BeginTransferView(string peer, bool received, IReadOnlyList<FileRow> files, bool directLink)
    {
        _moving.Clear();
        _moving.AddRange(files);
        _movingPeer = peer;
        _movingReceived = received;
        _nowFile = null;
        _liquid = 0;
        LiquidFill.Width = 64;
        TransferPillIcon.Data = received ? PhoneIcon : directLink ? LinkIcon : WifiIcon;
        TransferPillIcon.Stroke = received ? (Brush)FindResource("Ink") : Violet;
        TransferPillText.Text = received ? $"Receiving from {peer}" : $"{(directLink ? "Direct link" : "Same Wi-Fi")} · to {peer}";
        TransferSpeed.Text = "";
        TransferStatus.Text = received ? "" : $"Connecting to {peer}…";
        LiquidTitle.Text = files.Count == 1 ? files[0].Name : $"{Plural(files.Count, "file")} · 1 of {files.Count}";
        LiquidSub.Text = $"{peer} · starting";
        LiquidBytes.Text = "";
        CancelButton.IsEnabled = true;
        LiquidStop.IsEnabled = true;
        foreach (var row in files) { row.Status = "Next"; row.StatusBrush = Muted; }
        SideTitle.Text = received ? $"{Plural(files.Count, "file")} from {peer}" : $"{Plural(files.Count, "file")} to {peer}";
        SideList.ItemsSource = _moving.ToArray();
        ShowFile(files.FirstOrDefault());
        SetView(SendView.Transfer);
    }

    /// <summary>The pill's link label once it's known which way the files actually went.</summary>
    private void ShowRoute(string status)
    {
        if (_movingReceived || _view != SendView.Transfer) return;
        if (status.Contains("direct link", StringComparison.OrdinalIgnoreCase)) { TransferPillIcon.Data = LinkIcon; TransferPillText.Text = $"Direct link · to {_movingPeer}"; }
        else if (status.Contains("Wi-Fi", StringComparison.OrdinalIgnoreCase) && status.StartsWith("Sending", StringComparison.Ordinal)) { TransferPillIcon.Data = WifiIcon; TransferPillText.Text = $"Same Wi-Fi · to {_movingPeer}"; }
    }

    private void ShowFile(FileRow? row)
    {
        if (row is null || row.Name == _nowFile) return;
        _nowFile = row.Name;
        var index = _moving.IndexOf(row);
        NowName.Text = row.Name;
        ShowStage(row);
        NowDetail.Text = _moving.Count > 1 ? $"{index + 1} of {_moving.Count} · {row.Size}" : row.Size;
        // Arriving files have no copy on disk yet: the large view shows the type icon instead of an empty tile.
        NowImage.FileName = row.Name;
        NowImage.Source = row.Path.Length == 0 ? Ui.FileIcons.Draw(row.Name, 640) : row.Thumb;
        LiquidThumb.Source = row.Thumb;
        if (row.Path.Length > 0 && row.Thumb is null)
            _ = Thumbnails.GetAsync(row.Path, 640).ContinueWith(task => Dispatcher.InvokeAsync(() =>
            {
                if (_nowFile != row.Name) return;
                NowImage.Source = task.Result;
                LiquidThumb.Source = task.Result;
            }), TaskScheduler.Default);
        else if (row.Path.Length > 0)
            _ = Thumbnails.GetAsync(row.Path, 640).ContinueWith(task => Dispatcher.InvokeAsync(() => { if (_nowFile == row.Name) NowImage.Source = task.Result; }), TaskScheduler.Default);
    }

    /// <summary>
    /// A photo or video shows its picture, larger, inside the grains; anything else shows its icon inside the progress ring
    /// (Penpot board 30, as on the phone).
    /// </summary>
    private void ShowStage(FileRow row)
    {
        var picture = row.Path.Length > 0 && Ui.FileIcons.StyleOf(row.Name, folder: false) is "photo" or "video";
        NowStage.ShowRing = !picture;
        NowStage.RingRadius = picture ? 130 : 105;
        NowFrame.Width = NowFrame.Height = picture ? 230 : 128;
        NowFrame.Background = picture ? (Brush)FindResource("Glass") : Brushes.Transparent;
        // A PDF's first page or a text page is shown whole, not cropped to fill like a photo.
        NowImage.Whole = !picture;
        NowStage.InvalidateVisual();
    }

    /// <summary>Progress: the liquid fills, the current file shows large, the list says Sent / 58% / Next.</summary>
    private void ShowTransferProgress(TransferProgress progress)
    {
        if (_view != SendView.Transfer) return;
        var fraction = progress.TotalBytes <= 0 ? 0 : Math.Clamp((double)progress.CompletedBytes / progress.TotalBytes, 0, 1);
        NowStage.Progress = fraction;
        NowStage.BytesPerSecond = progress.BytesPerSecond;
        NowStage.Receiving = progress.Direction != "Sending";
        var width = Math.Max(64, LiquidPill.ActualWidth * fraction);
        if (Math.Abs(width - _liquid) > 1)
        {
            LiquidFill.BeginAnimation(WidthProperty, new DoubleAnimation(width, TimeSpan.FromMilliseconds(260)) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
            _liquid = width;
        }
        var index = _moving.FindIndex(row => row.Name == progress.CurrentFile);
        if (index >= 0)
        {
            ShowFile(_moving[index]);
            for (var i = 0; i < _moving.Count; i++)
            {
                if (i < index) { _moving[i].Status = _movingReceived ? "Saved" : "Sent"; _moving[i].StatusBrush = Mint; }
                else if (i == index) { _moving[i].Status = $"{(int)(fraction * 100)}%"; _moving[i].StatusBrush = Violet; }
            }
            LiquidTitle.Text = _moving.Count == 1 ? _moving[0].Name : $"{Plural(_moving.Count, "file")} · {index + 1} of {_moving.Count}";
        }
        LiquidSub.Text = $"{_movingPeer} · {(int)(fraction * 100)}%";
        var left = progress.BytesPerSecond > 0 ? (progress.TotalBytes - progress.CompletedBytes) / progress.BytesPerSecond : -1;
        LiquidBytes.Text = $"{FormatBytes(progress.CompletedBytes)} of {FormatBytes(progress.TotalBytes)}" +
            (left < 0 ? "" : left < 1 ? " · under 1 s left" : $" · {left} s left");
        if (progress.BytesPerSecond > 0) TransferSpeed.Text = FormatSpeed(progress.BytesPerSecond);
        TransferStatus.Text = "";
    }

    /// <summary>Finished: the files (real pictures, outlined green), the numbers, and what to do next.</summary>
    private void ShowDone(bool received, string peer, IReadOnlyList<string> paths, long bytes, double? seconds,
        (double Seconds, long Moved, long Total)? timed = null)
    {
        _movingReceived = received;
        _doneFolder = paths.Select(Path.GetDirectoryName).FirstOrDefault(folder => folder is not null) ?? BackgroundHost.Downloads;
        var rows = paths.Select(path => new FileRow(Path.GetFileName(path), File.Exists(path) ? FormatBytes(new FileInfo(path).Length) : "", path)).ToList();
        foreach (var row in rows) { row.Status = received ? "Saved" : "Sent"; row.StatusBrush = Mint; }
        DonePillIcon.Data = received ? PhoneIcon : LaptopIcon;
        DonePillText.Text = received ? $"Received from {peer}" : $"Delivered to {peer}";
        DoneGrid.ItemsSource = rows.Take(6).ToArray();
        DoneTitle.Text = $"{(received ? "Received" : "Sent")} {Plural(paths.Count, "file")}";
        // First byte to last byte when the progress reports saw it (the phone measures the same), however short: the
        // whole send also counts connecting and the wait for Accept. Too quick to time: "Under 1 s" and no speed tile.
        var (speed, time) = Ui.DoneNumbers.For(bytes, seconds, timed ?? _bytes.Last);
        _bytes.Reset();
        StatSpeed.Text = speed ?? "";
        StatSpeedTile.Visibility = speed is null ? Visibility.Collapsed : Visibility.Visible;
        StatGrid.Columns = speed is null ? 2 : 3;
        StatTimeTile.Margin = speed is null ? new Thickness(0, 0, 4, 0) : new Thickness(4, 0, 4, 0);
        StatTime.Text = time;
        StatSize.Text = FormatBytes(bytes);
        DonePrimary.Content = received ? "Open folder" : "Send more";
        DoneCaption.Text = received ? $"Saved to {_doneFolder}. Click a picture to open it." : "Click a picture to open it.";
        SideTitle.Text = received ? $"{Plural(paths.Count, "file")} from {peer}" : $"{Plural(paths.Count, "file")} to {peer}";
        SideList.ItemsSource = rows;
        SetView(SendView.Done);
    }

    private void DonePrimary_Click(object sender, RoutedEventArgs e)
    {
        if (_movingReceived) OpenPath(_doneFolder ?? BackgroundHost.Downloads);
        else
        {
            ClearSelection_Click(sender, e);
            SetView(SendView.Choose);
        }
    }

    private void DoneClose_Click(object sender, RoutedEventArgs e)
    {
        if (!_movingReceived) ClearSelection_Click(sender, e);
        SetView(SendView.Choose);
    }

    private void OpenFile_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is string path) OpenPath(File.Exists(path) || Directory.Exists(path) ? path : BackgroundHost.Downloads);
    }

    private static void OpenPath(string path)
    {
        try { Process.Start(new ProcessStartInfo(path) { UseShellExecute = true }); }
        catch (Exception error) when (error is Win32Exception or FileNotFoundException or InvalidOperationException) { AppLog.Warn("Couldn't open a file", error); }
    }

    /// <summary>Files are arriving while this window is open: show them here, like the phone does.</summary>
    private void OnReceiveStarted(IncomingOffer offer) => Dispatcher.InvokeAsync(() =>
    {
        if (_transferStop is not null || !IsVisible) return;
        var rows = offer.Files.Select(file => new FileRow(file.DisplayName, FormatBytes(file.SizeBytes), "")).ToList();
        BeginTransferView(offer.SenderName, received: true, rows, directLink: false);
        _receiveClock = Stopwatch.StartNew();
        _bytes.Reset();
    });

    private Stopwatch? _receiveClock;

    /// <summary>The receiver's own first-to-last-byte window for a finished receive, or null when it timed none.</summary>
    internal static (double Seconds, long Moved, long Total)? ReceivedWindow(ReceivedSummary summary) =>
        summary.Seconds is { } seconds ? (seconds, summary.MovedBytes, summary.TotalBytes) : null;

    private void OnReceived(ReceivedSummary summary) => Dispatcher.InvokeAsync(() =>
    {
        if (_transferStop is not null || !_movingReceived || _view != SendView.Transfer) return;
        var paths = summary.SavedPaths ?? (summary.FirstSavedPath is { } first ? [first] : []);
        // The receiver's own first-to-last-byte time, the same number History keeps.
        ShowDone(true, summary.SenderName, paths, summary.TotalBytes, _receiveClock?.Elapsed.TotalSeconds, ReceivedWindow(summary));
        _receiveClock = null;
    });

    private void OnHistoryChanged() => Dispatcher.InvokeAsync(() => { if (HistoryPage.IsVisible) ShowHistory(); });

    private HistoryFilter _historyFilter = HistoryFilter.All;

    private void HistorySearch_TextChanged(object sender, TextChangedEventArgs e)
    {
        HistorySearchHint.Visibility = HistorySearchBox.Text.Length == 0 ? Visibility.Visible : Visibility.Collapsed;
        HistorySearchClear.Visibility = HistorySearchBox.Text.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
        ShowHistory();
    }

    private void HistorySearchClear_Click(object sender, RoutedEventArgs e)
    {
        HistorySearchBox.Clear();
        HistorySearchBox.Focus();
    }

    private void HistoryFilter_Click(object sender, RoutedEventArgs e)
    {
        if (sender is RadioButton { Tag: string tag } && Enum.TryParse<HistoryFilter>(tag, out var kind)) _historyFilter = kind;
        ShowHistory();
    }

    /// <summary>The History page: every finished transfer, newest first; click one to open it.</summary>
    private void ShowHistory()
    {
        var everything = History.All;
        var searching = HistorySearchBox.Text.Trim().Length > 0 || _historyFilter != HistoryFilter.All;
        var entries = History.Filter(everything, HistorySearchBox.Text, _historyFilter);
        HistorySummary.Text = everything.Count == 0 ? ""
            : searching ? $"{entries.Count} of {Plural(everything.Count, "transfer")}"
            : $"{Plural(entries.Count, "transfer")} · {FormatBytes(entries.Sum(entry => entry.Bytes))} moved";
        HistoryEmpty.Text = everything.Count == 0 ? "Files you send and receive appear here." : "No transfers match.";
        HistoryEmpty.Visibility = entries.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        HistoryList.ItemsSource = entries.Take(100).Select(entry =>
        {
            var first = entry.Paths.FirstOrDefault() ?? "";
            var name = Path.GetFileName(first) + (entry.Paths.Count > 1 ? $" + {entry.Paths.Count - 1}" : "");
            var detail = $"{(entry.Received ? "From" : "Sent to")} {entry.Peer} · {FormatBytes(entry.Bytes)}"
                + (first.Length > 0 && !File.Exists(first) && !Directory.Exists(first) ? " · Moved or deleted" : "");
            return new FileRow(name, detail, first) { Status = When(entry.Time) };
        }).ToArray();
    }

    private static string When(DateTime time)
    {
        var day = time.Date == DateTime.Today ? "Today" : time.Date == DateTime.Today.AddDays(-1) ? "Yesterday" : time.ToString("d MMM");
        return $"{day}, {time:HH:mm}";
    }
}
