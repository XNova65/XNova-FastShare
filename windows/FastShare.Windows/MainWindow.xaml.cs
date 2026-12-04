using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using FastShare.Windows.Background;
using FastShare.Windows.Networking;
using Microsoft.Win32;
using FastShare.Windows.Qr;

namespace FastShare.Windows;

public sealed record DeviceRow(NearbyPeer Peer, string Title, string Subtitle, Brush SubtitleBrush)
{
    /// <summary>What screen readers say for the tile, instead of the raw record.</summary>
    public override string ToString() => $"{Title}, {Look.Label ?? Subtitle}";

    private static readonly Geometry Phone = Freeze(Geometry.Parse("M9.5,2.5 H14.5 A2.5,2.5 0 0 1 17,5 V19 A2.5,2.5 0 0 1 14.5,21.5 H9.5 A2.5,2.5 0 0 1 7,19 V5 A2.5,2.5 0 0 1 9.5,2.5 Z M10.5,18.5 H13.5"));
    private static readonly Geometry Computer = Freeze(Geometry.Parse("M5.8,5 H18.2 A1.8,1.8 0 0 1 20,6.8 V14.2 A1.8,1.8 0 0 1 18.2,16 H5.8 A1.8,1.8 0 0 1 4,14.2 V6.8 A1.8,1.8 0 0 1 5.8,5 Z M2,19.5 H22"));
    private static Geometry Freeze(Geometry geometry) { geometry.Freeze(); return geometry; }

    /// <summary>The device's outline on its tile: a phone, or a computer.</summary>
    public Geometry Glyph => Peer.IsPhone ? Phone : Computer;

    /// <summary>The photo a paired device chose for its circle, or null (then the outline shows).</summary>
    public ImageSource? Photo { get; } = FastShare.Windows.Networking.DeviceProfile.PeerImage(Peer.CertificateFingerprint);
    public Visibility PhotoVisibility => Photo is null ? Visibility.Collapsed : Visibility.Visible;
    public Visibility GlyphVisibility => Photo is null ? Visibility.Visible : Visibility.Collapsed;

    /// <summary>
    /// How the tile looks for picking and sending to several. One stable object per device, changed in place, so a
    /// progress step redraws the ring and label without the tile being rebuilt (and its appear animation replayed).
    /// </summary>
    public TileLook Look { get; init; } = new();
}

/// <summary>A device tile's picked mark, and its own ring and label while sending to several. Changes notify the tile.</summary>
public sealed class TileLook : System.ComponentModel.INotifyPropertyChanged
{
    private bool _picked, _picking, _dimmed;
    private double? _ring;
    private string? _label;
    private Brush? _labelBrush;

    public event System.ComponentModel.PropertyChangedEventHandler? PropertyChanged;

    /// <summary>Picked to send to several at once: a violet ring and a check.</summary>
    public bool Picked { get => _picked; set => Set(ref _picked, value); }
    /// <summary>Some device is picked, so every tile shows its tick.</summary>
    public bool Picking { get => _picking; set => Set(ref _picking, value); }
    /// <summary>Sending to several: how full this device's green ring is, or null when it isn't one of them.</summary>
    public double? Ring { get => _ring; set => Set(ref _ring, value); }
    /// <summary>Sending to several and this device wasn't chosen: it fades back.</summary>
    public bool Dimmed { get => _dimmed; set => Set(ref _dimmed, value); }
    /// <summary>Sending to several: this device's own status ("64%", "Done ✓"), shown instead of the usual one.</summary>
    public string? Label { get => _label; set => Set(ref _label, value); }
    public Brush? LabelBrush { get => _labelBrush; set => Set(ref _labelBrush, value); }

    public Visibility PickedVisibility => Picked ? Visibility.Visible : Visibility.Collapsed;
    public Visibility RingVisibility => Ring is null ? Visibility.Collapsed : Visibility.Visible;
    public Visibility TickVisibility => Ring is null && !Dimmed ? Visibility.Visible : Visibility.Collapsed;
    public Visibility LabelVisibility => Label is null ? Visibility.Collapsed : Visibility.Visible;
    public Visibility SubtitleVisibility => Label is null ? Visibility.Visible : Visibility.Collapsed;
    public double TileOpacity => Dimmed ? 0.35 : 1;
    private static readonly Brush PickedFill = Freeze(new SolidColorBrush(Color.FromRgb(0xB9, 0xA7, 0xFF)));
    private static readonly Brush TickEmpty = Freeze(new SolidColorBrush(Color.FromArgb(0xA6, 0x0B, 0x0D, 0x14)));
    public Brush TickFill => Picked ? PickedFill : TickEmpty;
    public Geometry RingArc => Arc(Ring ?? 0);

    private void Set<T>(ref T field, T value)
    {
        if (EqualityComparer<T>.Default.Equals(field, value)) return;
        field = value;
        // Every shown value is derived from these few, so the tile re-reads them all.
        PropertyChanged?.Invoke(this, new System.ComponentModel.PropertyChangedEventArgs(string.Empty));
    }

    private static Brush Freeze(Brush brush) { brush.Freeze(); return brush; }
    private static Geometry Freeze(Geometry geometry) { geometry.Freeze(); return geometry; }

    /// <summary>A clockwise arc from the top of the 72 px disc, inside its 4 px stroke.</summary>
    internal static Geometry Arc(double fraction)
    {
        const double centre = 36, radius = 34;
        if (fraction <= 0) return Geometry.Empty;
        if (fraction >= 0.999) return Freeze(new EllipseGeometry(new Point(centre, centre), radius, radius));
        var angle = fraction * 2 * Math.PI;
        var end = new Point(centre + radius * Math.Sin(angle), centre - radius * Math.Cos(angle));
        var figure = new PathFigure { StartPoint = new Point(centre, centre - radius), IsClosed = false };
        figure.Segments.Add(new ArcSegment(end, new Size(radius, radius), 0, fraction > 0.5, SweepDirection.Clockwise, true));
        return Freeze(new PathGeometry([figure]));
    }
}

public partial class MainWindow : Window
{
    private readonly List<string> _selectedFiles = [];
    private readonly Dictionary<string, string> _folders = new(StringComparer.OrdinalIgnoreCase);
    private readonly Dictionary<string, string> _fileIds = new(StringComparer.OrdinalIgnoreCase);
    private readonly DispatcherTimer _queryTimer = new() { Interval = TimeSpan.FromSeconds(15) };
    private BackgroundHost? _host;
    private IDisposable? _busy;
    private CancellationTokenSource? _transferStop;
    private CancellationTokenSource? _turboSendStop;
    private CancellationTokenSource? _turboReceiveStop;
    private Stopwatch? _transferClock;
    private long _transferBytesAtStart;
    // Seconds from the first byte, bytes moved since then, and the transfer's total, from the latest progress report.
    private (double Seconds, long Moved, long Total)? _lastMoved;
    private DeviceRow? _waitingForFiles;
    private string? _sendingTo;

    public MainWindow()
    {
        InitializeComponent();
        SetUpLayout();
        _host = (Application.Current as App)?.Host;
        Closing += MainWindow_Closing;
        Closed += MainWindow_Closed;
        // The transfer effect listens to every frame: a closed window must stop it, or it keeps running in the tray.
        Closed += (_, _) => NowStage.Stop();
        _queryTimer.Tick += async (_, _) => { if (_host is not null) await _host.QueryNearbyAsync(); };
        Root.Background = Ui.Frost.SceneBrush();
        Ui.Frost.Changed += OnWallpaperChanged;
        Closed += (_, _) => Ui.Frost.Changed -= OnWallpaperChanged;
        ShowWallpaperChoice();
        Updates.Shared.Changed += OnUpdatesChanged;
        Closed += (_, _) => Updates.Shared.Changed -= OnUpdatesChanged;
        Loaded += (_, _) =>
        {
            ShowUpdates();
            SaveFolderText.Text = BackgroundHost.Downloads;
            History.Changed += OnHistoryChanged;
            if (_host is not { } host) return;
            host.ReceiveStarted += OnReceiveStarted;
            host.Received += OnReceived;
            _busy = PowerProfile.Busy();
            VisibleAsText.Text = $"Visible as {host.Name}";
            StartAtLoginCheck.IsChecked = host.Settings.StartAtLogin;
            ExplorerMenuCheck.IsChecked = host.Settings.ShowInExplorerMenu;
            MediaToLibrariesCheck.IsChecked = host.Settings.MediaToLibraries;
            ShowClipboardSettings();
            BluetoothCheck.IsChecked = host.Settings.UseBluetooth;
            NetSpeedCheck.IsChecked = host.Settings.ShowNetSpeed;
            PhonesLockCheck.IsChecked = host.Settings.LetPhonesLockPc;
            (host.Settings.LinkMode switch { "direct" => SpeedDirect, "wifi" => SpeedWifi, _ => SpeedAuto }).IsChecked = true;
            ShowSpeedDetail(host.Settings.LinkMode);
            _openWindowTimer.Tick += (_, _) => ShowOpenWindow();
            ShowOpenWindow();
            ShowSharedFolders();
            ShowOwnProfile();
            // A paired device's photo arrived or changed: draw the circles again.
            FastShare.Windows.Networking.DeviceProfile.Changed += OnProfileChanged;
            host.PeersChanged += OnDevicesChanged;
            host.Trust.Changed += OnDevicesChanged;
            host.Blocked.Changed += OnDevicesChanged;
            host.ProgressChanged += OnProgress;
            host.StatusChanged += OnStatus;
            host.SetWindowOpen(true);
            _queryTimer.Start();
            RefreshDevices();
            // Show the real state straight away, not the "Ready" placeholder.
            OnStatus("");
        };
    }

    protected override void OnSourceInitialized(EventArgs e)
    {
        base.OnSourceInitialized(e);
        ApplyGlass();
    }

    /// <summary>Real Windows 11 acrylic: the desktop blurs behind the window. Windows draws it, so it costs this app nothing.</summary>
    private void ApplyGlass()
    {
        if (Environment.OSVersion.Version.Build < 22621) return;
        var handle = new WindowInteropHelper(this).Handle;
        var dark = 1;
        DwmSetWindowAttribute(handle, DwmUseImmersiveDarkMode, ref dark, sizeof(int));
        return; // The dusk scene is the window's background now (as on the phone), so no desktop acrylic.
#pragma warning disable CS0162
        var backdrop = DwmBackdropAcrylic;
        if (DwmSetWindowAttribute(handle, DwmSystemBackdropType, ref backdrop, sizeof(int)) != 0) return;
        var margins = new Margins { Left = -1, Right = -1, Top = -1, Bottom = -1 };
        DwmExtendFrameIntoClientArea(handle, ref margins);
        // A dark tint over the blur, so the window matches the design whether or not it has focus.
        Background = new SolidColorBrush(Color.FromArgb(0x8C, 0x10, 0x12, 0x1A));
        if (HwndSource.FromHwnd(handle)?.CompositionTarget is { } target) target.BackgroundColor = Colors.Transparent;
#pragma warning restore CS0162
    }

    /// <summary>"Phone not showing?": opens Settings at the code section, so the phone can scan it.</summary>
    private void UseCode_Click(object sender, RoutedEventArgs e)
    {
        SettingsNav.IsChecked = true;
        Dispatcher.BeginInvoke(() => CodeSection.BringIntoView(), System.Windows.Threading.DispatcherPriority.Loaded);
    }

    private void Nav_Checked(object sender, RoutedEventArgs e)
    {
        if (SendPage is null || HistoryPage is null) return;
        ShowPage();
        FrameworkElement shown = SendNav.IsChecked == true ? (_view switch { SendView.Transfer => TransferView, SendView.Done => DoneView, _ => SendPage })
            : HistoryNav.IsChecked == true ? HistoryPage : DevicesNav.IsChecked == true ? DevicesPage : SettingsPage;
        GlideIn(shown);
        // New pairings are only allowed under "Only my devices" while this screen is open.
        if (_host is { } host)
        {
            host.Policy.PairingOpen = DevicesNav.IsChecked == true;
            _ = host.QueryNearbyAsync();
        }
    }

    /// <summary>A device that shows up rises into place, a little after the one before it, instead of popping in.</summary>
    private void DeviceTile_Loaded(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement tile || tile.Tag is not DeviceRow row) return;
        // Only a device that has just shown up rises in; a tile rebuilt for a new status, or shown again, just appears.
        if (!_appeared.Add(row.Peer.CertificateFingerprint)) return;
        var index = Math.Max(0, _rows.ToList().FindIndex(item => item.Peer.CertificateFingerprint == row.Peer.CertificateFingerprint));
        var shift = tile.RenderTransform as TranslateTransform ?? new TranslateTransform();
        tile.RenderTransform = shift;
        var delay = TimeSpan.FromMilliseconds(Math.Min(index, 6) * 60);
        var ease = new System.Windows.Media.Animation.CubicEase { EasingMode = System.Windows.Media.Animation.EasingMode.EaseOut };
        // The fade lets go when it ends, so a tile faded back while sending to several (its own Opacity) shows as such.
        tile.BeginAnimation(OpacityProperty, new System.Windows.Media.Animation.DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(240)) { BeginTime = delay, FillBehavior = System.Windows.Media.Animation.FillBehavior.Stop });
        shift.BeginAnimation(TranslateTransform.YProperty, new System.Windows.Media.Animation.DoubleAnimation(14, 0, TimeSpan.FromMilliseconds(320)) { BeginTime = delay, EasingFunction = ease });
    }

    /// <summary>A short fade and rise, used for pages and panels as they appear.</summary>
    private static void GlideIn(FrameworkElement element)
    {
        var shift = element.RenderTransform as TranslateTransform ?? new TranslateTransform();
        element.RenderTransform = shift;
        var ease = new System.Windows.Media.Animation.CubicEase { EasingMode = System.Windows.Media.Animation.EasingMode.EaseOut };
        element.BeginAnimation(OpacityProperty, new System.Windows.Media.Animation.DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(220)));
        shift.BeginAnimation(TranslateTransform.YProperty, new System.Windows.Media.Animation.DoubleAnimation(12, 0, TimeSpan.FromMilliseconds(280)) { EasingFunction = ease });
    }

    private void Window_DragEnter(object sender, DragEventArgs e)
    {
        if (!CanTakeDrop(e)) return;
        if (_added.Running)
        {
            AddDropOutline.Visibility = Visibility.Visible;
            return;
        }
        // The drop zone lights up and grows slightly, so it's obvious where the files will go.
        DropZone.BorderBrush = (Brush)FindResource("Mint");
        AnimateDropZone(1.02);
    }

    private void Window_DragLeave(object sender, DragEventArgs e) => ResetDropZone();

    /// <summary>Files can be dropped when nothing is being sent, or on a send they can be added to.</summary>
    private bool CanTakeDrop(DragEventArgs e) => e.Data.GetDataPresent(DataFormats.FileDrop) && (_transferStop is null || _added.Running);

    private void ResetDropZone()
    {
        AddDropOutline.Visibility = Visibility.Collapsed;
        DropZone.BorderBrush = (Brush)FindResource("GlassEdge");
        AnimateDropZone(1.0);
    }

    private void AnimateDropZone(double scale)
    {
        var ease = new System.Windows.Media.Animation.CubicEase { EasingMode = System.Windows.Media.Animation.EasingMode.EaseOut };
        foreach (var property in new[] { ScaleTransform.ScaleXProperty, ScaleTransform.ScaleYProperty })
            DropScale.BeginAnimation(property, new System.Windows.Media.Animation.DoubleAnimation(scale, TimeSpan.FromMilliseconds(180)) { EasingFunction = ease });
    }

    // What each device tile says during a send: "Connecting…", "Sending 45%", "Sent".
    private readonly Dictionary<string, string> _tileStatus = new(StringComparer.Ordinal);
    private int _lastTilePercent = -1;

    private void SetTileStatus(string fingerprint, string? status)
    {
        if (status is null) _tileStatus.Remove(fingerprint); else _tileStatus[fingerprint] = status;
        RefreshDevices();
    }

    private readonly System.Collections.ObjectModel.ObservableCollection<DeviceRow> _rows = [];
    // Devices whose tile has risen in already (until they leave the list).
    private readonly HashSet<string> _appeared = new(StringComparer.Ordinal);

    /// <summary>Changes only the tiles that changed, so the rest don't flicker or lose a click mid-refresh.</summary>
    private void SyncRows(IReadOnlyList<DeviceRow> rows)
    {
        if (PeerDevices.ItemsSource != _rows) PeerDevices.ItemsSource = _rows;
        for (var i = _rows.Count - 1; i >= 0; i--)
            if (rows.All(row => row.Peer.CertificateFingerprint != _rows[i].Peer.CertificateFingerprint))
            {
                _appeared.Remove(_rows[i].Peer.CertificateFingerprint);
                _looks.Remove(_rows[i].Peer.CertificateFingerprint);
                _rows.RemoveAt(i);
            }
        for (var i = 0; i < rows.Count; i++)
        {
            var existing = -1;
            for (var j = 0; j < _rows.Count; j++)
                if (_rows[j].Peer.CertificateFingerprint == rows[i].Peer.CertificateFingerprint) { existing = j; break; }
            if (existing < 0) _rows.Insert(Math.Min(i, _rows.Count), rows[i]);
            else
            {
                if (existing != i) _rows.Move(existing, Math.Min(i, _rows.Count - 1));
                if (!Equals(_rows[i], rows[i])) _rows[i] = rows[i];
            }
        }
    }

    /// <summary>Shows these devices, each with its kept look (picked, or its progress while sending to several).</summary>
    internal void ShowRows(IEnumerable<DeviceRow> rows) => SyncRows(rows.Select(Decorate).ToList());

    private void OnDevicesChanged() => Dispatcher.InvokeAsync(RefreshDevices);

    private void RefreshDevices()
    {
        if (_host is not { } host) return;
        var nearby = host.Peers;
        var trusted = host.Trust.All;
        var rows = new List<DeviceRow>();
        var mint = (Brush)FindResource("Mint");
        var muted = (Brush)FindResource("MutedOnScene");
        foreach (var device in trusted)
        {
            var seen = nearby.FirstOrDefault(peer => peer.CertificateFingerprint == device.Fingerprint);
            if (seen is not null) rows.Add(new DeviceRow(seen, device.Name, _tileStatus.GetValueOrDefault(device.Fingerprint, "My device"), mint));
            else if (device.Address is not null)
            {
                // Not heard recently, usually because it's asleep. Connecting wakes it.
                var remembered = new NearbyPeer(device.DeviceId, device.Name, device.Address, device.Port, device.DeviceId, device.Fingerprint);
                rows.Add(new DeviceRow(remembered, device.Name, _tileStatus.GetValueOrDefault(device.Fingerprint, "My device"), _tileStatus.ContainsKey(device.Fingerprint) ? mint : muted));
            }
        }
        foreach (var peer in nearby.Where(peer => !host.Trust.IsTrusted(peer.CertificateFingerprint)))
            rows.Add(new DeviceRow(peer, peer.DisplayName, _tileStatus.GetValueOrDefault(peer.CertificateFingerprint, "Nearby"), _tileStatus.ContainsKey(peer.CertificateFingerprint) ? mint : muted));
        foreach (var device in trusted.Where(device => device.Address is null && device.LinkSecret is not null &&
                                                       nearby.All(peer => peer.CertificateFingerprint != device.Fingerprint)))
        {
            // Never seen on a network: reachable over Bluetooth only.
            var viaBluetooth = new NearbyPeer(device.DeviceId, device.Name, "0.0.0.0", device.Port, device.DeviceId, device.Fingerprint);
            rows.Add(new DeviceRow(viaBluetooth, device.Name, "My device", muted));
        }
        _picked.IntersectWith(rows.Select(row => row.Peer.CertificateFingerprint));
        ShowRows(rows);
        DiscoveryStatus.Text = _severalShown.Count > 0 ? SeveralStatus()
            : rows.Count == 0 ? "Open FastShare on your phone, on the same Wi-Fi as this PC."
            : _selectedFiles.Count == 0 ? "Choose files, or choose a device first." : "Choose a device to send to.";
        if (_severalShown.Count == 0 && AddedNotice.Length > 0) DiscoveryStatus.Text = $"{AddedNotice}. {DiscoveryStatus.Text}";
        UpdateSeveralHeader(rows.Count);
        TrustedList.ItemsSource = trusted;
        NoDevicesText.Visibility = trusted.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        PairableList.ItemsSource = nearby.Where(peer => !host.Trust.IsTrusted(peer.CertificateFingerprint)).ToArray();
        var blocked = host.Blocked.All;
        BlockedList.ItemsSource = blocked;
        BlockedPanel.Visibility = blocked.Count == 0 ? Visibility.Collapsed : Visibility.Visible;
    }

    private void OnStatus(string status) => Dispatcher.InvokeAsync(() =>
    {
        if (_host is null) return;
        var reachable = _host.IsReachable;
        ReadyText.Text = reachable ? "Ready" : "Waiting for Wi-Fi";
        ReadyDot.Stroke = reachable ? (Brush)FindResource("Mint") : (Brush)FindResource("Muted");
        if (status.StartsWith("Transfer stopped:", StringComparison.Ordinal) && _transferStop is null && _view == SendView.Transfer)
        {
            TransferStatus.Text = "The transfer stopped. Ask them to send again.";
            CancelButton.IsEnabled = false;
            LiquidStop.IsEnabled = false;
            _ = Task.Delay(TimeSpan.FromSeconds(3)).ContinueWith(_ => Dispatcher.InvokeAsync(() => { if (_view == SendView.Transfer && _transferStop is null) SetView(SendView.Choose); }));
        }
    });

    private void OnProgress(TransferProgress progress) => Dispatcher.InvokeAsync(() => UpdateProgress(progress));

    private void ChooseFiles_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Title = "Choose files to send",
            Multiselect = true,
            CheckFileExists = true,
            CheckPathExists = true,
        };
        if (dialog.ShowDialog(this) != true) return;
        SetSelection(dialog.FileNames);
    }

    /// <summary>Sends whatever text or link is on the clipboard, as a small text file the other device recognizes.</summary>
    internal void SendClipboard_Click(object sender, RoutedEventArgs e)
    {
        // What was copied is never added to a send that is running: it may be meant for someone else.
        if (_transferStop is not null || _added.Running)
        {
            SelectedFilesSummary.Text = "Wait for the current transfer to finish";
            return;
        }
        string? text = null;
        try { if (Clipboard.ContainsText()) text = Clipboard.GetText(); }
        catch (System.Runtime.InteropServices.COMException) { }
        if (string.IsNullOrWhiteSpace(text))
        {
            SelectedFilesSummary.Text = "Copy some text or a link first, then press Send clipboard.";
            return;
        }
        try
        {
            SetSelection([FastShare.Windows.Storage.TextShare.CreateFile(text, Path.Combine(Path.GetTempPath(), "FastShare"))]);
        }
        catch (ArgumentException error)
        {
            SelectedFilesSummary.Text = error.Message;
        }
    }

    private void ChooseFolder_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFolderDialog { Title = "Choose folders to send", Multiselect = true };
        if (dialog.ShowDialog(this) != true) return;
        SetSelection(dialog.FolderNames);
    }

    private void Window_DragOver(object sender, DragEventArgs e)
    {
        e.Effects = CanTakeDrop(e) ? DragDropEffects.Copy : DragDropEffects.None;
        e.Handled = true;
    }

    /// <summary>Drop files or whole folders anywhere on the window.</summary>
    private void Window_Drop(object sender, DragEventArgs e)
    {
        ResetDropZone();
        if (!CanTakeDrop(e) || e.Data.GetData(DataFormats.FileDrop) is not string[] paths) return;
        SendNav.IsChecked = true;
        SetSelection(paths);
    }

    /// <summary>
    /// Files are picked, so a send is coming: your paired phones nearby start setting up the direct link
    /// now, so the files start at full speed when one is tapped instead of waiting for the link.
    /// </summary>
    private void WarmLinks()
    {
        if (_host is not { } host || host.Settings.LinkMode == "wifi") return;
        foreach (var peer in host.Peers.Where(peer => host.Trust.Get(peer.CertificateFingerprint) is not null))
            _ = TurboCoordinator.RequestHoldAsync(peer, host.Identity, CancellationToken.None);
    }

    /// <summary>Makes these the files to send. False when they weren't (nothing usable, too many, or added to the send running).</summary>
    internal bool SetSelection(IEnumerable<string> paths)
    {
        var (files, folders) = LanTransferClient.ExpandSelection(paths);
        if (files.Count == 0) return false;
        if (_added.Running)
        {
            AddToSend(files, folders);
            return false;
        }
        if (files.Count > 10_000)
        {
            SelectedFilesSummary.Text = "Choose up to 10,000 files at a time.";
            return false;
        }
        AddedNotice = "";
        _selectedFiles.Clear();
        _selectedFiles.AddRange(files);
        WarmLinks();
        _folders.Clear();
        foreach (var pair in folders) _folders[pair.Key] = pair.Value;
        foreach (var path in _selectedFiles)
            if (!_fileIds.ContainsKey(path)) _fileIds[path] = Guid.NewGuid().ToString("N");
        // New files go straight in, even from the "Sent" screen: no need to press Done first.
        if (_view == SendView.Done) SetView(SendView.Choose);
        ShowSelection();
        if (_waitingForFiles is { } device)
        {
            _waitingForFiles = null;
            _ = SendToAsync(device);
        }
        return true;
    }

    // Files added to the send that is running, to one device or to several (by fingerprint).
    private readonly AddedFiles<string, string> _added = new(StringComparer.OrdinalIgnoreCase);
    internal AddedFiles<string, string> Added => _added;
    internal IReadOnlyList<string> SelectedFiles => _selectedFiles;
    internal IReadOnlyDictionary<string, string> Folders => _folders;
    /// <summary>Added files that had to be left out of the last send; stays until the next choice of files or send.</summary>
    internal string AddedNotice { get; private set; } = "";
    private int _addedLeftOut;

    private void BeginAdding(IReadOnlyList<string> files, IReadOnlyList<string> devices)
    {
        AddedNotice = "";
        _addedLeftOut = 0;
        _added.Begin(files, devices);
        ShowAdded();
    }

    /// <summary>A send is running: these go next, to the same devices, and what is being sent stays as it is.</summary>
    private void AddToSend(List<string> files, Dictionary<string, string> folders)
    {
        if (files.Count + _added.Waiting > 10_000)
        {
            ShowAdded("Choose up to 10,000 files at a time.");
            return;
        }
        foreach (var path in _added.Add(files) ?? [])
        {
            if (!_fileIds.ContainsKey(path)) _fileIds[path] = Guid.NewGuid().ToString("N");
            if (folders.TryGetValue(path, out var folder)) _folders[path] = folder;
        }
        ShowAdded();
    }

    private void ShowAdded(string? problem = null)
    {
        AddedText.Text = string.Join("\n", new[] { AddedNotice, problem ?? Ui.AddedFilesCopy.Subtitle(_added.Waiting) }.Where(line => line.Length > 0));
        AddedText.Visibility = AddedText.Text.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (_several is not null) DiscoveryStatus.Text = problem ?? SeveralStatus();
    }

    /// <summary>What goes next now that a send has ended (only files still there), or null when nothing more is sent.</summary>
    internal AddedFiles<string, string>.Next? NextAdded(IReadOnlyCollection<string> done, bool stopped)
    {
        var next = _added.Finish(done, stopped);
        while (next is { IsFollowUp: true })
        {
            var files = next.Files.Where(File.Exists).ToList();
            NoteLeftOut(next.Files.Count - files.Count);
            if (files.Count > 0)
            {
                ReplaceSelection(files);
                ShowAdded();
                return next with { Files = files };
            }
            next = _added.Finish(next.Devices, stopped: false);
        }
        // What did not reach every device stays chosen, to try again.
        if (next is { Files.Count: > 0 } && !next.Files.SequenceEqual(_selectedFiles))
        {
            var files = next.Files.Where(File.Exists).ToList();
            NoteLeftOut(next.Files.Count - files.Count);
            ReplaceSelection(files);
        }
        // Only now: during the send, a device that didn't finish still needs the folders for its retry.
        foreach (var path in _folders.Keys.Except(_selectedFiles, StringComparer.OrdinalIgnoreCase).ToList()) _folders.Remove(path);
        ShowAdded();
        return null;
    }

    private void NoteLeftOut(int count)
    {
        _addedLeftOut += count;
        if (count > 0) AddedNotice = Ui.AddedFilesCopy.LeftOut(_addedLeftOut);
    }

    private void ReplaceSelection(IReadOnlyList<string> files)
    {
        _selectedFiles.Clear();
        _selectedFiles.AddRange(files);
        ShowSelection();
    }

    /// <summary>Shows the chosen files (or the empty drop zone when there are none).</summary>
    private void ShowSelection()
    {
        if (_selectedFiles.Count == 0)
        {
            SelectedFilesSummary.Text = "Any type and any size";
            QueueList.ItemsSource = null;
            QueuePanel.Visibility = Visibility.Collapsed;
            ClearSelectionButton.Visibility = Visibility.Collapsed;
            UpdatePreview();
            RefreshDevices();
            return;
        }
        var total = _selectedFiles.Sum(path => new FileInfo(path).Length);
        var folderCount = _selectedFiles.Where(_folders.ContainsKey).Select(path => _folders[path]).Select(folder => folder.Split('/')[0]).Distinct(StringComparer.OrdinalIgnoreCase).Count();
        var count = _selectedFiles.Count;
        SelectedFilesSummary.Text = folderCount > 0
            ? $"{Plural(folderCount, "folder")}, {Plural(count, "file")} · {FormatBytes(total)}"
            : $"{Plural(count, "file")} · {FormatBytes(total)}";
        QueueList.ItemsSource = _selectedFiles.Take(50).Select(path =>
        {
            var info = new FileInfo(path);
            return new FileRow(info.Name, FormatBytes(info.Length), path);
        }).ToArray();
        QueuePanel.Visibility = Visibility.Visible;
        ClearSelectionButton.Visibility = Visibility.Visible;
        UpdatePreview();
        RefreshDevices();
    }

    private void OnUpdatesChanged() => Dispatcher.InvokeAsync(ShowUpdates);

    /// <summary>The Updates card in Settings: the version, what's happening, and the buttons that fit.</summary>
    private void ShowUpdates()
    {
        var u = Updates.Shared;
        UpdateText.Text = u.Stage switch
        {
            UpdateStage.NotInstalled => $"FastShare {u.CurrentVersion}. Updates work in the installed app from the Releases page.",
            UpdateStage.Checking => "Checking for a new version…",
            UpdateStage.UpToDate => $"FastShare {u.CurrentVersion} · up to date · checked {u.CheckedAt:HH:mm}",
            UpdateStage.Downloading => $"Downloading FastShare {u.NewVersion} in the background · {u.Percent}%",
            UpdateStage.Ready => $"FastShare {u.NewVersion} is ready. You have {u.CurrentVersion}. It installs and restarts in a second.",
            UpdateStage.Failed => u.Problem ?? "The update check didn't work. Try again later.",
            _ => $"FastShare {u.CurrentVersion}. New versions download by themselves.",
        };
        UpdateRestartButton.Visibility = u.Stage == UpdateStage.Ready ? Visibility.Visible : Visibility.Collapsed;
        AboutText.Text = $"Version {u.CurrentVersion} · MIT license · source, releases and issues";
        UpdateCheckButton.IsEnabled = u.Stage is not (UpdateStage.NotInstalled or UpdateStage.Checking or UpdateStage.Downloading);
    }

    private async void UpdateCheck_Click(object sender, RoutedEventArgs e) => await Updates.Shared.CheckAsync(manual: true);

    private void UpdateRestart_Click(object sender, RoutedEventArgs e) => Updates.Shared.RestartIntoUpdate();

    public const string RepositoryUrl = "https://github.com/XNova65/XNova-FastShare";

    private void OpenRepo_Click(object sender, RoutedEventArgs e) => OpenRepository();

    private void RepoLink_RequestNavigate(object sender, System.Windows.Navigation.RequestNavigateEventArgs e)
    {
        OpenRepository();
        e.Handled = true;
    }

    /// <summary>Opens FastShare's GitHub page in the default browser.</summary>
    private static void OpenRepository()
    {
        try { Process.Start(new ProcessStartInfo(RepositoryUrl) { UseShellExecute = true }); }
        catch (Exception error) when (error is System.ComponentModel.Win32Exception or InvalidOperationException) { AppLog.Warn("Couldn't open the browser", error); }
    }

    /// <summary>Wrong files chosen: remove them all (not while they're being sent).</summary>
    private void ClearSelection_Click(object sender, RoutedEventArgs e)
    {
        if (_transferStop is not null) return;
        _selectedFiles.Clear();
        _folders.Clear();
        _waitingForFiles = null;
        ShowSelection();
    }

    /// <summary>Removes one wrongly chosen file from the list.</summary>
    private void RemoveFile_Click(object sender, RoutedEventArgs e)
    {
        if (_transferStop is not null || (sender as FrameworkElement)?.Tag is not string path) return;
        _selectedFiles.Remove(path);
        _folders.Remove(path);
        ShowSelection();
    }

    /// <summary>
    /// The right column: the first chosen file's real preview while choosing; the list of files (with
    /// Sent / 58% / Next, then Saved) during and after a transfer. Hidden on the other pages, and in a window
    /// narrower than the wide layout (the page itself lists the chosen and moving files).
    /// </summary>
    private void UpdatePreview()
    {
        var send = SendNav.IsChecked == true;
        var list = send && _view != SendView.Choose;
        var preview = send && _view == SendView.Choose && _selectedFiles.Count > 0;
        var beside = (list || preview) && Ui.WindowLayout.SidePanelBeside(_layout);
        PreviewPanel.Visibility = beside ? Visibility.Visible : Visibility.Collapsed;
        PreviewColumn.Width = beside ? new GridLength(322) : new GridLength(0);
        PreviewContent.Visibility = preview ? Visibility.Visible : Visibility.Collapsed;
        SideListContent.Visibility = list ? Visibility.Visible : Visibility.Collapsed;
        // Hidden in a narrower window: the picture is made when the window is wide again (ApplyLayout calls this).
        if (!preview || !beside) return;
        var path = _selectedFiles[0];
        var info = new FileInfo(path);
        PreviewName.Text = info.Name;
        PreviewDetail.Text = FormatBytes(info.Length) + (_selectedFiles.Count > 1 ? $" · and {Plural(_selectedFiles.Count - 1, "more file")}" : "");
        PreviewImage.Source = null;
        PreviewImage.FileName = info.Name;
        PreviewKind.Text = "";
        _ = Ui.Thumbnails.GetAsync(path, 640).ContinueWith(task => Dispatcher.InvokeAsync(() =>
        {
            if (_selectedFiles.Count == 0 || _selectedFiles[0] != path) return;
            PreviewImage.Source = task.Result;
            PreviewKind.Text = task.Result is null ? KindOf(info.Extension).Kind : "";
        }), TaskScheduler.Default);
    }

    private async void Device_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not Button { Tag: DeviceRow device } || _transferStop is not null) return;
        // Ctrl+click, or any click once something is picked, picks or unpicks instead of sending.
        if (_picked.Count > 0 || System.Windows.Input.Keyboard.Modifiers.HasFlag(System.Windows.Input.ModifierKeys.Control))
        {
            TogglePicked(device.Peer.CertificateFingerprint);
            return;
        }
        if (_selectedFiles.Count == 0)
        {
            _waitingForFiles = device;
            ChooseFiles_Click(sender, e);
            _waitingForFiles = null;
            return;
        }
        await SendToAsync(device);
    }

    private async Task SendToAsync(DeviceRow device)
    {
        if (_host is not { } host || _transferStop is not null) return;
        _transferStop = new CancellationTokenSource();
        // The results of an earlier send to several give way, so this device's own progress shows.
        _severalShown.Clear();
        SetTransferEnabled(false);
        _transferClock = null;
        _lastMoved = null;
        _sendingTo = device.Peer.CertificateFingerprint;
        _lastTilePercent = -1;
        SetTileStatus(_sendingTo, "Connecting…");
        var files = _selectedFiles.ToList();
        var folders = new Dictionary<string, string>(_folders, StringComparer.OrdinalIgnoreCase);
        BeginAdding(files, [device.Peer.CertificateFingerprint]);
        var paired = host.Trust.Get(device.Peer.CertificateFingerprint) is not null;
        BeginTransferView(device.Title, received: false,
            files.Select(path => new FileRow(Path.GetFileName(path), FormatBytes(new FileInfo(path).Length), path)).ToList(),
            directLink: paired && host.Settings.LinkMode != "wifi");
        var clock = Stopwatch.StartNew();
        var sent = false;
        try
        {
            TransferResult result;
            double seconds;
            while (true)
            {
                result = await TurboCoordinator.SendToPhoneAsync(device.Peer, host.Name, files,
                    files.Select(path => _fileIds[path]).ToArray(), new Progress<TransferProgress>(UpdateProgress),
                    status => Dispatcher.InvokeAsync(() => { TransferStatus.Text = status; ShowRoute(status); }), _transferStop.Token, folders, host.Identity,
                    host.Trust.Get(device.Peer.CertificateFingerprint), host.Settings.UseBluetooth, host.Settings.LinkMode);
                seconds = clock.Elapsed.TotalSeconds;
                var next = NextAdded([device.Peer.CertificateFingerprint], _transferStop.IsCancellationRequested);
                if (next is null) break;
                // Files added meanwhile go next, as a send of their own.
                History.Add(new HistoryEntry(DateTime.Now, false, device.Title, files, result.TotalBytes, seconds));
                AppLog.Info($"Phase: sending {next.Files.Count} added file(s) next");
                files = next.Files.ToList();
                folders = new Dictionary<string, string>(_folders, StringComparer.OrdinalIgnoreCase);
                _transferClock = null;
                _lastMoved = null;
                _lastTilePercent = -1;
                SetTileStatus(device.Peer.CertificateFingerprint, "Connecting…");
                BeginTransferView(device.Title, received: false,
                    files.Select(path => new FileRow(Path.GetFileName(path), FormatBytes(new FileInfo(path).Length), path)).ToList(),
                    directLink: paired && host.Settings.LinkMode != "wifi");
                clock.Restart();
            }
            SetTileStatus(device.Peer.CertificateFingerprint, "Sent");
            var sentTo = device.Peer.CertificateFingerprint;
            _ = Task.Delay(TimeSpan.FromSeconds(5)).ContinueWith(_ => Dispatcher.InvokeAsync(() => { if (_sendingTo is null) SetTileStatus(sentTo, null); }));
            History.Add(new HistoryEntry(DateTime.Now, false, device.Title, files, result.TotalBytes, seconds));
            ShowDone(false, device.Title, files, result.TotalBytes, seconds);
            if (AddedNotice.Length > 0) DoneCaption.Text = $"{AddedNotice}. {DoneCaption.Text}";
            sent = true;
        }
        catch (OperationCanceledException)
        {
            SetView(SendView.Choose);
            DiscoveryStatus.Text = "Sending cancelled. Your files are still chosen.";
        }
        catch (Exception error)
        {
            AppLog.Warn("Send failed", error);
            SetView(SendView.Choose);
            DiscoveryStatus.Text = $"The transfer stopped: {error.Message}";
        }
        finally
        {
            _transferStop?.Dispose();
            _transferStop = null;
            if (_sendingTo is { } fingerprint && _tileStatus.GetValueOrDefault(fingerprint) != "Sent") SetTileStatus(fingerprint, null);
            _sendingTo = null;
            SetTransferEnabled(true);
            // Nothing more goes by itself: files added meanwhile stay chosen.
            NextAdded([], stopped: true);
            // Delivered: the result stays on screen, but the files are no longer chosen, so the next send starts fresh.
            // (Cancelled or failed sends keep them, to try again.)
            if (sent && _selectedFiles.SequenceEqual(files)) ClearSelection_Click(this, new RoutedEventArgs());
            else if (sent && _selectedFiles.Count > 0) SetView(SendView.Choose);
            // The window was closed during the transfer, which kept going. Finish closing now.
            if (!IsVisible) Close();
        }
    }

    // Send to several devices: the tiles picked (by fingerprint), and while sending, where each one is.
    private readonly HashSet<string> _picked = new(StringComparer.Ordinal);
    // One look per device, kept across refreshes so its tile is updated in place.
    private readonly Dictionary<string, TileLook> _looks = new(StringComparer.Ordinal);
    private readonly Dictionary<string, DeviceProgress> _severalShown = new(StringComparer.Ordinal);
    private long _severalEachBytes;
    private int _severalSendingTo;
    private MultiSend<string>? _several;

    private void TogglePicked(string fingerprint)
    {
        // Picking again: the results of the last send to several give way.
        _severalShown.Clear();
        if (!_picked.Remove(fingerprint)) _picked.Add(fingerprint);
        RefreshDevices();
    }

    /// <summary>The tick on a tile picks or unpicks it; it never sends.</summary>
    private void Tick_MouseLeftButtonDown(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        e.Handled = true;
        if (_transferStop is not null || (sender as FrameworkElement)?.DataContext is not DeviceRow device) return;
        TogglePicked(device.Peer.CertificateFingerprint);
    }

    /// <summary>One device's progress while sending to several: the tiles are updated in place, nothing is rebuilt.</summary>
    internal void ShowSeveralProgress(string fingerprint, DeviceProgress progress)
    {
        _severalShown[fingerprint] = progress;
        foreach (var row in _rows) Decorate(row);
        DiscoveryStatus.Text = SeveralStatus();
        UpdateSeveralHeader(_rows.Count);
    }

    private string SeveralStatus() => Ui.MultiSendCopy.Status(_severalShown.Values.ToList(), _severalEachBytes, _added.Waiting, _severalSendingTo)
        + (AddedNotice.Length > 0 ? $" · {AddedNotice}" : "");

    /// <summary>A tile as it looks with what's picked, or with its own progress while sending to several.</summary>
    private DeviceRow Decorate(DeviceRow row)
    {
        var fingerprint = row.Peer.CertificateFingerprint;
        if (!_looks.TryGetValue(fingerprint, out var look)) _looks[fingerprint] = look = new TileLook();
        if (_severalShown.Count > 0)
        {
            look.Picked = false;
            look.Picking = false;
            if (!_severalShown.TryGetValue(fingerprint, out var progress))
            {
                look.Dimmed = true;
                look.Ring = null;
                look.Label = null;
                return row with { Look = look };
            }
            look.Dimmed = false;
            look.LabelBrush = progress.Result?.Kind switch
            {
                DeviceResultKind.Done => (Brush)FindResource("Mint"),
                null => (Brush)FindResource("Ink"),
                _ => (Brush)FindResource("MutedOnScene"),
            };
            look.Label = Ui.MultiSendCopy.DeviceLabel(progress);
            look.Ring = progress.Fraction;
            return row with { Look = look };
        }
        look.Dimmed = false;
        look.Ring = null;
        look.Label = null;
        look.Picked = _picked.Contains(fingerprint);
        look.Picking = _picked.Count > 0;
        return row with { Look = look };
    }

    /// <summary>"Send to N devices" while picking, Stop while sending to several, otherwise how to pick.</summary>
    private void UpdateSeveralHeader(int deviceCount)
    {
        var sending = _several is not null;
        SendSeveralButton.Visibility = sending || _picked.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        SendSeveralButton.Content = sending ? "Stop" : Ui.MultiSendCopy.SendButton(_picked.Count);
        SendSeveralButton.Style = (Style)FindResource(sending ? "QuietButton" : "PrimaryButton");
        PickHint.Text = Ui.MultiSendCopy.Hint;
        PickHint.Visibility = !sending && _picked.Count == 0 && _severalShown.Count == 0 && deviceCount >= 2 && _transferStop is null
            ? Visibility.Visible : Visibility.Collapsed;
    }

    private async void SendSeveral_Click(object sender, RoutedEventArgs e)
    {
        if (_several is not null)
        {
            SendSeveralButton.IsEnabled = false;
            _several.Stop();
            return;
        }
        var devices = _rows.Where(row => _picked.Contains(row.Peer.CertificateFingerprint)).ToList();
        if (devices.Count == 0 || _transferStop is not null) return;
        if (_selectedFiles.Count == 0)
        {
            DiscoveryStatus.Text = "Choose files first, then send them to the devices you picked.";
            ChooseFiles_Click(sender, e);
            if (_selectedFiles.Count == 0) return;
        }
        _picked.Clear();
        if (devices.Count == 1) await SendToAsync(devices[0]);
        else await SendToSeveralAsync(devices);
    }

    /// <summary>
    /// Sends the chosen files to several devices at the same time, up to three at once, each through the same send as a
    /// single device (Accept, direct link, checks). Only one of them may use a direct link (this PC has one Wi-Fi radio):
    /// a device already holding one with this PC, otherwise the first of your own. The rest go over the shared Wi-Fi.
    /// </summary>
    private async Task SendToSeveralAsync(IReadOnlyList<DeviceRow> devices)
    {
        if (_host is not { } host || _transferStop is not null) return;
        var multi = new MultiSend<string>();
        _several = multi;
        _transferStop = new CancellationTokenSource();
        using var stopAll = _transferStop.Token.Register(multi.Stop);
        ChooseFilesButton.IsEnabled = false;
        ChooseFolderButton.IsEnabled = false;
        SendSeveralButton.IsEnabled = true;
        var files = _selectedFiles.ToList();
        BeginAdding(files, devices.Select(device => device.Peer.CertificateFingerprint).ToList());
        var byFingerprint = devices.ToDictionary(device => device.Peer.CertificateFingerprint);
        var linkMode = host.Settings.LinkMode;
        var linkHolder = linkMode == "wifi" ? null
            : (devices.FirstOrDefault(device => HeldLinks.Get(device.Peer.CertificateFingerprint) is not null)
               ?? devices.FirstOrDefault(device => host.Trust.Get(device.Peer.CertificateFingerprint) is not null))?.Peer.CertificateFingerprint;
        _severalShown.Clear();
        IReadOnlyDictionary<string, DeviceResult> results = new Dictionary<string, DeviceResult>();
        try
        {
            IReadOnlyList<string> batch = byFingerprint.Keys.ToList();
            while (true)
            {
                var sending = files;
                var ids = sending.Select(path => _fileIds[path]).ToArray();
                var folders = new Dictionary<string, string>(_folders, StringComparer.OrdinalIgnoreCase);
                _severalEachBytes = sending.Sum(path => new FileInfo(path).Length);
                _severalSendingTo = batch.Count;
                var shownPercent = new System.Collections.Concurrent.ConcurrentDictionary<string, int>(StringComparer.Ordinal);
                results = new Dictionary<string, DeviceResult>();
                AppLog.Info($"Phase: sending to {batch.Count} devices at once");
                results = await multi.RunAsync(batch, (fingerprint, progress) =>
                {
                    // Only whole-percent changes reach the tiles, so three sends don't redraw them hundreds of times a second.
                    if (progress.Kind == DeviceProgressKind.Sending && shownPercent.TryGetValue(fingerprint, out var last) &&
                        last == (int)(progress.Fraction * 100)) return;
                    if (progress.Kind == DeviceProgressKind.Sending) shownPercent[fingerprint] = (int)(progress.Fraction * 100);
                    Dispatcher.InvokeAsync(() => ShowSeveralProgress(fingerprint, progress));
                }, async (fingerprint, report, token) =>
                {
                    var device = byFingerprint[fingerprint];
                    var mayLink = fingerprint == linkHolder;
                    var clock = Stopwatch.StartNew();
                    var result = await TurboCoordinator.SendToPhoneAsync(device.Peer, host.Name, sending, ids,
                        new InlineProgress(progress => { if (progress.Direction == "Sending" && progress.TotalBytes > 0) report((double)progress.CompletedBytes / progress.TotalBytes); }),
                        null, token, folders, host.Identity, host.Trust.Get(fingerprint),
                        useBluetooth: mayLink && host.Settings.UseBluetooth, linkMode: mayLink ? linkMode : "wifi").ConfigureAwait(false);
                    var seconds = clock.Elapsed.TotalSeconds;
                    await Dispatcher.InvokeAsync(() => History.Add(new HistoryEntry(DateTime.Now, false, device.Title, sending, result.TotalBytes, seconds)));
                });
                foreach (var (fingerprint, result) in results)
                    AppLog.Info($"Phase: send to {byFingerprint[fingerprint].Title}: {result.Kind} {result.Reason}");
                // Files added meanwhile go next, to the devices that have the others.
                var next = NextAdded(results.Where(pair => pair.Value.Kind == DeviceResultKind.Done).Select(pair => pair.Key).ToList(), multi.Stopped);
                if (next is null) break;
                batch = next.Devices;
                files = next.Files.ToList();
            }
        }
        finally
        {
            // Nothing more goes by itself: files added meanwhile stay chosen.
            NextAdded([], stopped: true);
            _several = null;
            _transferStop?.Dispose();
            _transferStop = null;
            SendSeveralButton.IsEnabled = true;
            SetTransferEnabled(true);
            // Every device has them: the next send starts fresh. Otherwise they stay chosen, to try the others again.
            var allDone = results.Count > 0 && results.Values.All(result => result.Kind == DeviceResultKind.Done);
            if (allDone && _selectedFiles.SequenceEqual(files)) ClearSelection_Click(this, new RoutedEventArgs());
            RefreshDevices();
            // Each device's result stays a moment, then the tiles go back to normal.
            var shown = new Dictionary<string, DeviceProgress>(_severalShown);
            _ = Task.Delay(TimeSpan.FromSeconds(6)).ContinueWith(_ => Dispatcher.InvokeAsync(() =>
            {
                if (_several is not null || !_severalShown.SequenceEqual(shown)) return;
                _severalShown.Clear();
                RefreshDevices();
            }), TaskScheduler.Default);
            if (!IsVisible) Close();
        }
    }

    /// <summary>Reports straight away on the sending thread (Progress&lt;T&gt; would queue every report on the window).</summary>
    private sealed class InlineProgress(Action<TransferProgress> report) : IProgress<TransferProgress>
    {
        public void Report(TransferProgress value) => report(value);
    }

    private async void CancelButton_Click(object sender, RoutedEventArgs e)
    {
        CancelButton.IsEnabled = false;
        LiquidStop.IsEnabled = false;
        if (_transferStop is not null)
        {
            TransferStatus.Text = "Cancelling…";
            await _transferStop.CancelAsync();
            return;
        }
        // Nothing being sent: this stops files arriving from the phone.
        _host?.CancelIncoming();
        TransferStatus.Text = "Stopped. Incomplete files were removed.";
        await Task.Delay(1500);
        if (_view == SendView.Transfer && _transferStop is null) SetView(SendView.Choose);
    }

    private bool _pairing;

    private async void Pair_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not Button { Tag: NearbyPeer peer } button || _host is not { } host || _pairing) return;
        _pairing = true;
        button.IsEnabled = false;
        PairStatus.Text = $"Connecting to {peer.DisplayName}…";
        try
        {
            var paired = await Pairing.InitiateAsync(peer, host.Identity, host.Trust, host.Name, (request, token) => PromptWindow.AskAsync(
                $"Pair with {request.PeerName}?", "Check that this code is the same on both devices. Once paired, files arrive without asking.",
                request.Code, "Pair", "Cancel", token), CancellationToken.None);
            PairStatus.Text = paired ? $"{peer.DisplayName} is now one of your devices." : "Pairing cancelled.";
        }
        catch (Exception error) when (error is IOException or InvalidDataException or OperationCanceledException
            or System.Net.Sockets.SocketException or System.Security.Authentication.AuthenticationException
            or ArgumentException or System.Text.Json.JsonException or UnauthorizedAccessException)
        {
            AppLog.Warn("Pairing failed", error);
            PairStatus.Text = $"Couldn't pair with {peer.DisplayName}. Check that FastShare is open on it, then try again.";
        }
        finally
        {
            _pairing = false;
            button.IsEnabled = true;
        }
    }

    private async void Unpair_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not Button { Tag: TrustedDevice device } || _host is not { } host) return;
        var confirmed = await PromptWindow.AskAsync($"Remove {device.Name}?",
            "It will need your approval to send files again, and it will forget this PC too if it can be reached right now.",
            null, "Remove", "Keep", CancellationToken.None);
        if (!confirmed) return;
        try { await Pairing.UnpairAsync(device, host.Identity, host.Trust, CancellationToken.None); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or ArgumentException)
        {
            AppLog.Warn("Remove failed", error);
            PairStatus.Text = $"Couldn't remove {device.Name}. Try again.";
        }
    }

    /// <summary>The wallpaper changed: repaint the window background and the Settings text.</summary>
    private void OnWallpaperChanged()
    {
        Root.Background = Ui.Frost.SceneBrush();
        ShowWallpaperChoice();
    }

    private void ShowWallpaperChoice()
    {
        var custom = Ui.Frost.HasWallpaper;
        WallpaperText.Text = custom ? "Your picture is behind the glass." : "The dusk scene is behind the glass. Choose any picture instead.";
        WallpaperResetButton.Visibility = custom ? Visibility.Visible : Visibility.Collapsed;
        WallpaperChooseButton.Content = custom ? "Change picture" : "Choose picture";
    }

    private async void WallpaperChoose_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new Microsoft.Win32.OpenFileDialog
        {
            Title = "Choose a wallpaper for FastShare",
            Filter = "Pictures|*.jpg;*.jpeg;*.png;*.bmp;*.gif;*.tif;*.tiff;*.webp;*.heic|All files|*.*",
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.MyPictures),
        };
        if (dialog.ShowDialog(this) != true) return;
        WallpaperChooseButton.IsEnabled = false;
        WallpaperText.Text = "Opening your picture…";
        try
        {
            // Decoding a big photo takes a moment; it happens off the screen thread so the window never freezes.
            if (!await Ui.Frost.SetWallpaperAsync(dialog.FileName))
                WallpaperText.Text = "That picture couldn't be opened or saved. Try another.";
        }
        finally { WallpaperChooseButton.IsEnabled = true; }
    }

    private void WallpaperReset_Click(object sender, RoutedEventArgs e) => Ui.Frost.ClearWallpaper();

    private void OnProfileChanged() => Dispatcher.InvokeAsync(() => { RefreshDevices(); ShowOwnProfile(); });

    /// <summary>Shows this PC's name and photo in Settings.</summary>
    private void ShowOwnProfile()
    {
        if (_host is not { } host) return;
        DeviceNameBox.Text = host.Name;
        DeviceNameResetButton.Visibility = string.IsNullOrWhiteSpace(host.Settings.DeviceName) ? Visibility.Collapsed : Visibility.Visible;
        OwnInitial.Text = host.Name.Trim().Length > 0 ? host.Name.Trim()[..1].ToUpperInvariant() : "?";
        var photo = FastShare.Windows.Networking.DeviceProfile.OwnImage();
        OwnPhotoBrush.ImageSource = photo;
        OwnPhoto.Visibility = photo is null ? Visibility.Collapsed : Visibility.Visible;
        OwnPhotoRemoveButton.Visibility = photo is null ? Visibility.Collapsed : Visibility.Visible;
        OwnPhotoChooseButton.Content = photo is null ? "Choose photo" : "Change photo";
        VisibleAsText.Text = $"Visible as {host.Name}";
        PhotoPublicCheck.IsChecked = host.Settings.PhotoPublic;
        PhotoPublicText.Text = host.Settings.PhotoPublic
            ? "On. Anyone on this Wi-Fi can see your photo."
            : "Off. Only devices you've paired can see your photo.";
    }

    private void PhotoPublic_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.PhotoPublic = PhotoPublicCheck.IsChecked == true;
        host.Settings.Save();
        ShowOwnProfile();
    }

    private async void ChooseOwnPhoto_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        var dialog = new OpenFileDialog
        {
            Title = "Choose a photo for your device",
            Filter = "Pictures|*.jpg;*.jpeg;*.png;*.bmp;*.gif;*.tif;*.tiff;*.webp;*.heic|All files|*.*",
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.MyPictures),
        };
        if (dialog.ShowDialog(this) != true) return;
        var picture = FastShare.Windows.Networking.DeviceProfile.LoadForCrop(dialog.FileName);
        if (picture is null)
        {
            OwnProfileText.Text = "That picture couldn't be used. Try another.";
            return;
        }
        // The circle editor: the person moves and zooms until the circle shows what they want others to see.
        var editor = new PhotoCropWindow(picture) { Owner = this };
        if (editor.ShowDialog() != true || editor.Result is not { } crop) return;
        if (!FastShare.Windows.Networking.DeviceProfile.SetOwnFromCrop(editor.Source, crop.Left, crop.Top, crop.Side))
        {
            OwnProfileText.Text = "That picture couldn't be used. Try another.";
            return;
        }
        OwnProfileText.Text = "How you appear on other devices.";
        ShowOwnProfile();
        await host.ApplyProfileAsync();
    }

    private async void RemoveOwnPhoto_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        FastShare.Windows.Networking.DeviceProfile.ClearOwn();
        ShowOwnProfile();
        await host.ApplyProfileAsync();
    }

    private async void SaveDeviceName_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        var name = new string(DeviceNameBox.Text.Where(character => !char.IsControl(character)).ToArray()).Trim();
        host.Settings.DeviceName = name.Length == 0 || string.Equals(name, Environment.MachineName, StringComparison.Ordinal) ? null : name[..Math.Min(40, name.Length)];
        host.Settings.Save();
        ShowOwnProfile();
        await host.ApplyProfileAsync();
    }

    private async void ResetDeviceName_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.DeviceName = null;
        host.Settings.Save();
        ShowOwnProfile();
        await host.ApplyProfileAsync();
    }

    private sealed record SharedFolderRow(string Path, bool Writable);

    /// <summary>The folders a paired phone may browse and pull from ("Pull from PC").</summary>
    private void ShowSharedFolders()
    {
        if (_host is not { } host) return;
        var folders = host.Settings.SharedFolders;
        SharedFoldersList.ItemsSource = folders.Select(folder => new SharedFolderRow(folder,
            !host.Settings.ReadOnlyFolders.Contains(folder, StringComparer.OrdinalIgnoreCase))).ToArray();
        SharedFoldersText.Text = folders.Count == 0
            ? "Nothing is shared. Add a folder and your paired phones can browse it and download files from it."
            : "Paired phones can browse these folders, download from them and change files in them. Turn the switch off for a folder you only want to share.";
    }

    private void AddSharedFolder_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        var dialog = new OpenFolderDialog { Title = "Choose a folder to share with your phone" };
        if (dialog.ShowDialog(this) != true) return;
        var folder = Path.GetFullPath(dialog.FolderName).TrimEnd(Path.DirectorySeparatorChar);
        var profile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile).TrimEnd(Path.DirectorySeparatorChar);
        var windows = Environment.GetFolderPath(Environment.SpecialFolder.Windows).TrimEnd(Path.DirectorySeparatorChar);
        // A whole drive, the Windows folder or the whole user profile would share far more than anyone means to.
        if (Path.GetPathRoot(folder)?.TrimEnd(Path.DirectorySeparatorChar) == folder ||
            string.Equals(folder, profile, StringComparison.OrdinalIgnoreCase) ||
            folder.StartsWith(windows, StringComparison.OrdinalIgnoreCase))
        {
            SharedFoldersText.Text = "Choose a specific folder, such as Documents or Videos, not a whole drive or your whole profile.";
            return;
        }
        if (!host.Settings.SharedFolders.Contains(folder, StringComparer.OrdinalIgnoreCase))
        {
            host.Settings.SharedFolders.Add(folder);
            host.Settings.Save();
        }
        ShowSharedFolders();
    }

    private void WritableFolder_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host || sender is not System.Windows.Controls.CheckBox { Tag: string folder } box) return;
        host.Settings.ReadOnlyFolders.RemoveAll(item => string.Equals(item, folder, StringComparison.OrdinalIgnoreCase));
        if (box.IsChecked != true) host.Settings.ReadOnlyFolders.Add(folder);
        host.Settings.Save();
        ShowSharedFolders();
    }

    private void RemoveSharedFolder_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host || (sender as FrameworkElement)?.Tag is not string folder) return;
        host.Settings.SharedFolders.RemoveAll(item => string.Equals(item, folder, StringComparison.OrdinalIgnoreCase));
        host.Settings.ReadOnlyFolders.RemoveAll(item => string.Equals(item, folder, StringComparison.OrdinalIgnoreCase));
        host.Settings.Save();
        ShowSharedFolders();
    }

    /// <summary>Choose where received files go. Takes effect for the next file, even on a link that's already up.</summary>
    private void ChangeSaveFolder_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        var dialog = new OpenFolderDialog { Title = "Save received files to", InitialDirectory = BackgroundHost.Downloads };
        if (dialog.ShowDialog(this) != true) return;
        try
        {
            host.SetSaveFolder(dialog.FolderName);
            SaveFolderText.Text = BackgroundHost.Downloads;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or ArgumentException)
        {
            AppLog.Warn("Couldn't change the save folder", error);
            SaveFolderText.Text = $"{BackgroundHost.Downloads} (couldn't change it: {error.Message})";
        }
    }

    /// <summary>Photos and videos to Pictures and Videos, or to the chosen folder. Read for each file, so it applies at once.</summary>
    /// <summary>Settings → Clipboard: the shortcut (or that it can't be used), where copied text goes, and the copy switch.</summary>
    private void ShowClipboardSettings()
    {
        if (_host is not { } host) return;
        var saved = ClipboardShortcut.ToRegister(host.Settings.ClipboardShortcut);
        _showingClipboardShortcut = true;
        try
        {
            ClipboardShortcutChoices.SelectedIndex = ClipboardShortcut.MenuIndex(host.Settings.ClipboardShortcut);
        }
        finally { _showingClipboardShortcut = false; }
        // The drop-down already says Off or which keys; the lines beside it only add where copies go, or that the keys are taken.
        var hotkey = (Application.Current as App)?.ClipboardHotkey;
        var problem = ClipboardShortcut.Problem(saved, hotkey?.Available == true);
        ClipboardKeysText.Text = problem ?? "";
        ClipboardKeysText.Visibility = problem is null ? Visibility.Collapsed : Visibility.Visible;
        var history = History.All;
        var target = LastTarget.Pick(host.Trust.All, history);
        var lastUsed = target is not null && history.Any(entry => !entry.Received && string.Equals(entry.Peer, target.Name, StringComparison.CurrentCultureIgnoreCase));
        ClipboardTargetText.Text = target is null ? "Send to: pair a phone first" : $"Send to: {target.Name}{(lastUsed ? " (last used)" : "")}";
        ClipboardTargetText.Visibility = saved is null ? Visibility.Collapsed : Visibility.Visible;
        CopyReceivedTextCheck.IsChecked = host.Settings.CopyReceivedText;
    }

    /// <summary>Settings → Blocked devices → Remove: that device may ask again.</summary>
    private void Unblock_Click(object sender, RoutedEventArgs e)
    {
        if (_host is { } host && sender is FrameworkElement { Tag: BlockedDevice device }) host.Blocked.Unblock(device.Fingerprint);
    }

    private void PhonesLock_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.LetPhonesLockPc = PhonesLockCheck.IsChecked == true;
        AppLog.Info($"Let my phones lock this PC: {(host.Settings.LetPhonesLockPc ? "on" : "off")}");
        try { host.Settings.Save(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't save settings", error); }
    }

    /// <summary>True while <see cref="ShowClipboardSettings"/> sets the drop-down, so that isn't taken as a pick.</summary>
    private bool _showingClipboardShortcut;

    /// <summary>Settings → Clipboard shortcut: the pick is saved, and registered (or let go) at once.</summary>
    private void ClipboardShortcut_Changed(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_showingClipboardShortcut || _host is not { } host || ClipboardShortcutChoices.SelectedItem is not ClipboardShortcut.MenuItem { Id: var id }) return;
        if (string.Equals(ClipboardShortcut.ToRegister(host.Settings.ClipboardShortcut)?.Id ?? "", id, StringComparison.Ordinal)) return;
        host.Settings.ClipboardShortcut = ClipboardShortcut.ToRegister(id)?.Id;
        AppLog.Info($"Send clipboard shortcut: {ClipboardShortcut.ToRegister(host.Settings.ClipboardShortcut)?.Keys ?? "off"}");
        try { host.Settings.Save(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't save settings", error); }
        (Application.Current as App)?.ApplyClipboardShortcut(host.Settings.ClipboardShortcut);
        ShowClipboardSettings();
    }

    private void CopyReceivedText_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.CopyReceivedText = CopyReceivedTextCheck.IsChecked == true;
        try { host.Settings.Save(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't save settings", error); }
    }

    private void MediaToLibraries_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.MediaToLibraries = MediaToLibrariesCheck.IsChecked == true;
        try { host.Settings.Save(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't save settings", error); }
    }

    /// <summary>Settings → Network speed on the taskbar: saved, and the meter shows or hides at once.</summary>
    private void NetSpeed_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.ShowNetSpeed = NetSpeedCheck.IsChecked == true;
        try { host.Settings.Save(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't save settings", error); }
        (Application.Current as App)?.ApplyNetSpeedMeter(host.Settings.ShowNetSpeed);
    }

    private void ExplorerMenu_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.ShowInExplorerMenu = ExplorerMenuCheck.IsChecked == true;
        try { host.Settings.Save(); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't save settings", error); }
        (Application.Current as App)?.UpdateShellMenu();
    }

    /// <summary>
    /// Files chosen with "Send with FastShare" in Explorer: sent straight to the paired device picked in its submenu, or
    /// ready to send with a device to pick. A device that is no longer paired means picking. While a send to another device
    /// is running, these wait for it to finish, so they never join a send to the wrong device.
    /// </summary>
    public void SelectFromShell(string[] paths, string? fingerprint = null)
    {
        SendNav.IsChecked = true;
        var paired = fingerprint is not null && _host?.Trust.Get(fingerprint) is not null;
        switch (ShellMenu.Decide(fingerprint, paired, ShellBusy, _sendingTo, _several is not null))
        {
            case ShellPick.Hold:
                _heldShellSends.Enqueue((paths, fingerprint!));
                if (!_heldShellTimer.IsEnabled)
                {
                    _heldShellTimer.Tick -= SendHeldShellFiles;
                    _heldShellTimer.Tick += SendHeldShellFiles;
                    _heldShellTimer.Start();
                }
                AppLog.Info("Right-click: files for another device wait for the send in progress");
                return;
            case ShellPick.SendNow:
                if (!SetSelection(paths)) return;
                RefreshDevices();
                if (_rows.FirstOrDefault(row => row.Peer.CertificateFingerprint == fingerprint) is { } device) _ = SendToAsync(device);
                return;
            default:
                // Choose: ready to send, pick a device. AddToRunning: the send going to that same device takes them.
                SetSelection(paths);
                return;
        }
    }

    /// <summary>
    /// A send is running, or the file dialog opened by clicking a device is up (the files chosen there go to that
    /// device, so files picked for another device must not become the selection meanwhile).
    /// </summary>
    internal bool ShellBusy => _transferStop is not null || _added.Running || _waitingForFiles is not null;

    internal DeviceRow? WaitingForFiles { get => _waitingForFiles; set => _waitingForFiles = value; }

    internal int HeldShellSends => _heldShellSends.Count;

    private readonly Queue<(string[] Paths, string Fingerprint)> _heldShellSends = new();
    private readonly DispatcherTimer _heldShellTimer = new() { Interval = TimeSpan.FromMilliseconds(500) };

    /// <summary>The send in progress has finished: files picked meanwhile for another device go now, one batch at a time.</summary>
    private void SendHeldShellFiles(object? sender, EventArgs e)
    {
        if (ShellBusy) return;
        if (_heldShellSends.Count == 0)
        {
            _heldShellTimer.Stop();
            return;
        }
        var (paths, fingerprint) = _heldShellSends.Dequeue();
        SelectFromShell(paths, fingerprint);
    }

    private void StartAtLogin_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.StartAtLogin = StartAtLoginCheck.IsChecked == true;
        try
        {
            host.Settings.Save();
            host.Settings.ApplyStartAtLogin();
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or System.Security.SecurityException)
        {
            AppLog.Warn("Couldn't change start with Windows", error);
        }
    }

    private void Speed_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host || sender is not RadioButton { Tag: string mode }) return;
        host.Settings.LinkMode = mode;
        try { host.Settings.Save(); } catch (IOException error) { AppLog.Warn("Couldn't save settings", error); }
        ShowSpeedDetail(mode);
    }

    private void ShowSpeedDetail(string mode) => SpeedDetail.Text = mode switch
    {
        "direct" => "Always Wi-Fi Direct: straight to your phone, skipping the router, at up to about 75 MB/s. Both stay on your Wi-Fi.",
        "wifi" => "Always through your router, at about 15 MB/s. Nothing extra is switched on.",
        _ => "Wi-Fi Direct for big files, your router for small ones. Both stay on your Wi-Fi either way.",
    };

    private void Bluetooth_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host) return;
        host.Settings.UseBluetooth = BluetoothCheck.IsChecked == true;
        try { host.Settings.Save(); } catch (IOException error) { AppLog.Warn("Couldn't save settings", error); }
        host.ApplyBluetooth();
    }

    private void ReceiveChoice_Click(object sender, RoutedEventArgs e)
    {
        if (_host is not { } host || sender is not RadioButton { Tag: string name } || !Enum.TryParse<ReceiveChoice>(name, out var choice)) return;
        host.ApplyReceiveChoice(choice);
        ShowOpenWindow();
    }

    private readonly DispatcherTimer _openWindowTimer = new() { Interval = TimeSpan.FromSeconds(1) };

    /// <summary>Who can send to this PC: ticks the choice in force, with a countdown while a timed one is open and a note while it is always on.</summary>
    private void ShowOpenWindow()
    {
        if (_host is not { } host) return;
        var choice = ReceiveChoices.Current(host.Policy.OnlyMyDevices, host.Policy.Window);
        (choice switch
        {
            ReceiveChoice.TwoMinutes => ReceiveTwo,
            ReceiveChoice.TenMinutes => ReceiveTen,
            ReceiveChoice.ThirtyMinutes => ReceiveThirty,
            ReceiveChoice.Always => ReceiveAlways,
            _ => ReceiveOnlyMine,
        }).IsChecked = true;
        var timed = ReceiveChoices.Minutes(choice) is not null;
        if (timed)
        {
            var left = host.Policy.Window.Remaining;
            OpenWindowStatus.Text = $"Open to anyone · closes in {(int)left.TotalMinutes}:{left.Seconds:00}";
        }
        else OpenWindowStatus.Text = choice == ReceiveChoice.Always ? "Open to anyone · always on, until you switch it off" : "";
        OpenWindowStatus.Visibility = OpenWindowStatus.Text.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (timed && !_openWindowTimer.IsEnabled) _openWindowTimer.Start();
        else if (!timed) _openWindowTimer.Stop();
    }

    private void OpenDownloads_Click(object sender, RoutedEventArgs e)
    {
        try { Process.Start(new ProcessStartInfo(BackgroundHost.Downloads) { UseShellExecute = true }); }
        catch (System.ComponentModel.Win32Exception error) { AppLog.Warn("Couldn't open Downloads", error); }
    }

    private void UpdateProgress(TransferProgress progress)
    {
        if (_transferClock is null)
        {
            _transferClock = Stopwatch.StartNew();
            _transferBytesAtStart = progress.CompletedBytes;
        }
        var fraction = progress.TotalBytes <= 0 ? 0 : (double)progress.CompletedBytes / progress.TotalBytes;
        var percent = (int)(fraction * 100);
        if (_sendingTo is { } target && progress.Direction == "Sending" && percent / 5 != _lastTilePercent / 5)
        {
            _lastTilePercent = percent;
            SetTileStatus(target, $"Sending {percent}%");
        }
        ShowTransferProgress(progress);
        // The done screen's time is first byte to last byte, the same window the phone measures, and its average is
        // size / that time (Ui.Sizes), so the three numbers agree on both devices.
        _lastMoved = (_transferClock.Elapsed.TotalSeconds, progress.CompletedBytes - _transferBytesAtStart, progress.TotalBytes);
        if (progress.TotalBytes > 0 && progress.CompletedBytes >= progress.TotalBytes) _transferClock = null;
    }

    private static string FormatSpeed(long bytesPerSecond) => $"{bytesPerSecond / 1_000_000.0:0.0} MB/s";

    private static string Plural(int count, string noun) => count == 1 ? $"1 {noun}" : $"{count} {noun}s";

    private static (string Kind, Brush Tint) KindOf(string extension)
    {
        var label = extension.TrimStart('.').ToUpperInvariant();
        if (label.Length == 0) label = "FILE";
        if (label.Length > 5) label = label[..5];
        var color = extension.ToLowerInvariant() switch
        {
            ".pdf" => Color.FromRgb(0xE5, 0x4B, 0x4B),
            ".zip" or ".rar" or ".7z" or ".tar" or ".gz" => Color.FromRgb(0x8B, 0x6C, 0xF0),
            ".apk" or ".exe" or ".msi" => Color.FromRgb(0x2F, 0xB5, 0x8A),
            ".xls" or ".xlsx" or ".csv" => Color.FromRgb(0x2E, 0x9E, 0x5F),
            ".mp3" or ".flac" or ".wav" or ".m4a" => Color.FromRgb(0xE8, 0x5C, 0x9C),
            ".mp4" or ".mov" or ".mkv" or ".avi" => Color.FromRgb(0x4B, 0x7B, 0xE8),
            ".jpg" or ".jpeg" or ".png" or ".gif" or ".webp" or ".heic" => Color.FromRgb(0x3A, 0xA6, 0xC8),
            _ => Color.FromRgb(0x4A, 0x4E, 0x5A),
        };
        var brush = new SolidColorBrush(color);
        brush.Freeze();
        return (label, brush);
    }

    // FastShare's own QR maker: level M, 8 px per module, 4-module quiet zone, black on white.
    private static BitmapSource RenderQr(string text) => QrImage.Render(text, QrLevel.M, 8);

    // ---- Direct link with a code: for devices that can't see each other on a network ----
    private async void TurboSend_Click(object sender, RoutedEventArgs e)
    {
        if (_turboSendStop is not null || _transferStop is not null || _host is not { } host) return;
        if (_selectedFiles.Count == 0)
        {
            ChooseFiles_Click(sender, e);
            if (_selectedFiles.Count == 0) return;
        }
        _turboSendStop = new CancellationTokenSource(TimeSpan.FromMinutes(10));
        var token = _turboSendStop.Token;
        TurboSendPanel.Visibility = Visibility.Visible;
        TurboSendQrFrame.Visibility = Visibility.Visible;
        TurboSendStopButton.Content = "Stop";
        TurboSendQr.Source = null;
        var stopped = false;
        TurboSendStatus.Text = "Starting the direct link…";
        SetTransferEnabled(false);
        TurboSendButton.IsEnabled = false;
        var hotspot = new TurboHotspot();
        var rendezvous = new TurboRendezvous();
        try
        {
            var link = await hotspot.StartAsync(token);
            rendezvous.Start();
            var uri = TurboOffer.BuildUri(TurboOffer.ModeSend, link, TurboRendezvous.Port,
                rendezvous.SessionId, rendezvous.Fingerprint, host.Name);
            TurboSendQr.Source = RenderQr(uri);
            TurboSendStatus.Text = $"Link ready ({BandLabel(link.Band)}). Scan this code in FastShare on your phone.";
            var phone = await rendezvous.WaitForPhoneAsync(token);
            TurboSendStatus.Text = $"Connected to {phone.Name}. Sending…";
            _transferStop = CancellationTokenSource.CreateLinkedTokenSource(token);
            _transferClock = null;
            _lastMoved = null;
            var result = await new LanTransferClient(host.Identity).SendAsync(
                phone.Address, phone.Port, phone.ReceiverSessionId, phone.Fingerprint,
                host.Name, _selectedFiles, _selectedFiles.Select(path => _fileIds[path]).ToArray(),
                (_, _) => Task.FromResult(true), new Progress<TransferProgress>(UpdateProgress), _transferStop.Token, _folders);
            TurboSendStatus.Text = $"Sent {Plural(result.FileCount, "file")} · {FormatBytes(result.TotalBytes)}.";
        }
        catch (OperationCanceledException)
        {
            stopped = true;
        }
        catch (Exception error)
        {
            TurboSendStatus.Text = "Stopped: " + error.Message;
        }
        finally
        {
            await rendezvous.DisposeAsync();
            await hotspot.DisposeAsync();
            _transferStop?.Dispose();
            _transferStop = null;
            _turboSendStop?.Dispose();
            _turboSendStop = null;
            TurboSendQr.Source = null;
            // Stopped: the panel goes away. Finished or failed: the result stays, without an empty code, until Close.
            if (stopped) TurboSendPanel.Visibility = Visibility.Collapsed;
            TurboSendQrFrame.Visibility = Visibility.Collapsed;
            TurboSendStopButton.Content = "Close";
            TurboSendButton.IsEnabled = true;
            SetTransferEnabled(true);
            if (!IsVisible) Close();
        }
    }

    private async void TurboSendStop_Click(object sender, RoutedEventArgs e)
    {
        if (_turboSendStop is not null) await _turboSendStop.CancelAsync();
        else TurboSendPanel.Visibility = Visibility.Collapsed;
    }

    private async void TurboReceive_Click(object sender, RoutedEventArgs e)
    {
        if (_turboReceiveStop is not null || _host is not { } host) return;
        _turboReceiveStop = new CancellationTokenSource(TimeSpan.FromMinutes(15));
        var token = _turboReceiveStop.Token;
        TurboReceivePanel.Visibility = Visibility.Visible;
        TurboReceiveQrFrame.Visibility = Visibility.Visible;
        TurboReceiveStopButton.Content = "Stop";
        TurboReceiveQr.Source = null;
        _turboReceiveStopPressed = false;
        var stopped = false;
        TurboReceiveStatus.Text = "Starting the direct link…";
        TurboReceiveButton.IsEnabled = false;
        // The normal receiver uses the same port, so it pauses while this runs.
        await host.PauseReceiverAsync();
        var completed = new TaskCompletionSource();
        var hotspot = new TurboHotspot();
        var server = host.CreateCodeReceiver(status =>
        {
            if (status.StartsWith("Received ", StringComparison.Ordinal)) completed.TrySetResult();
            _ = Dispatcher.InvokeAsync(() => TurboReceiveStatus.Text = FriendlyTurboStatus(status));
        });
        try
        {
            var link = await hotspot.StartAsync(token);
            var session = await server.StartAsync(token);
            var uri = TurboOffer.BuildUri(TurboOffer.ModeReceive, link, session.Port,
                session.SessionId, session.CertificateFingerprint, host.Name);
            TurboReceiveQr.Source = RenderQr(uri);
            _transferClock = null;
            _lastMoved = null;
            TurboReceiveStatus.Text = $"Link ready ({BandLabel(link.Band)}). On your phone, choose files, then scan this code.";
            using (token.Register(() => completed.TrySetCanceled()))
                await completed.Task;
            TurboReceiveStatus.Text = $"Files received and saved to {_host?.LastSavedFolder ?? BackgroundHost.Downloads}.";
        }
        catch (OperationCanceledException)
        {
            stopped = _turboReceiveStopPressed;
            if (!stopped) TurboReceiveStatus.Text = "The code expired after 15 minutes. Start again when your phone is ready.";
        }
        catch (Exception error)
        {
            TurboReceiveStatus.Text = "Stopped: " + error.Message;
        }
        finally
        {
            await server.DisposeAsync();
            await hotspot.DisposeAsync();
            _turboReceiveStop?.Dispose();
            _turboReceiveStop = null;
            TurboReceiveQr.Source = null;
            if (stopped) TurboReceivePanel.Visibility = Visibility.Collapsed;
            TurboReceiveQrFrame.Visibility = Visibility.Collapsed;
            TurboReceiveStopButton.Content = "Close";
            TurboReceiveButton.IsEnabled = true;
            await host.ResumeReceiverAsync();
            if (!IsVisible) Close();
        }
    }

    // Set when Stop is pressed, so a code that simply expired (15 minutes) can say so instead of vanishing.
    private bool _turboReceiveStopPressed;

    private async void TurboReceiveStop_Click(object sender, RoutedEventArgs e)
    {
        _turboReceiveStopPressed = true;
        if (_turboReceiveStop is not null) await _turboReceiveStop.CancelAsync();
        else TurboReceivePanel.Visibility = Visibility.Collapsed;
    }

    private static string FriendlyTurboStatus(string status) =>
        status.StartsWith("Receiving on", StringComparison.Ordinal) ? "Waiting for your phone…"
        : status.StartsWith("Secure connection", StringComparison.Ordinal) ? "Phone connected."
        : status.StartsWith("Reviewing", StringComparison.Ordinal) ? "Check the prompt in the corner of your screen."
        : status.StartsWith("Transfer stopped:", StringComparison.Ordinal) ? "The transfer stopped. Scan again to retry."
        : status;

    private static string BandLabel(string band) => band switch
    {
        "FiveGigahertz" => "5 GHz",
        "SixGigahertz" => "6 GHz",
        "TwoPointFourGigahertz" => "2.4 GHz",
        _ => "auto band",
    };

    private void SetTransferEnabled(bool enabled)
    {
        ChooseFilesButton.IsEnabled = enabled;
        ChooseFolderButton.IsEnabled = enabled;
        PeerDevices.IsEnabled = enabled;
        CancelButton.IsEnabled = !enabled;
    }

    /// <summary>One unit with the speed: 1 MB = 1,000,000 bytes (Ui.Sizes, the same rules as the phone).</summary>
    public static string FormatBytes(long bytes) => Ui.Sizes.Format(bytes);

    /// <summary>Quit was chosen: end sends and code sessions so the hotspot is put back before exit.</summary>
    public async Task StopEverythingAsync()
    {
        foreach (var source in new[] { _transferStop, _turboSendStop, _turboReceiveStop })
        {
            if (source is null) continue;
            try { await source.CancelAsync(); } catch (ObjectDisposedException) { }
        }
        for (var i = 0; i < 40 && (_transferStop is not null || _turboSendStop is not null || _turboReceiveStop is not null); i++)
            await Task.Delay(100);
    }

    private void MainWindow_Closing(object? sender, CancelEventArgs e)
    {
        if ((Application.Current as App)?.IsQuitting == true) return;
        // A running transfer keeps going without the window.
        if (_transferStop is not null || _turboSendStop is not null || _turboReceiveStop is not null)
        {
            e.Cancel = true;
            Hide();
        }
        // With background running off, closing the window quits FastShare entirely.
        if (_host?.Settings.StartAtLogin == false && !e.Cancel) (Application.Current as App)?.QuitAfterWindowClosed();
        else (Application.Current as App)?.NoteStillRunning();
    }

    private void MainWindow_Closed(object? sender, EventArgs e)
    {
        _queryTimer.Stop();
        History.Changed -= OnHistoryChanged;
        if (_host is { } host)
        {
            host.PeersChanged -= OnDevicesChanged;
            host.Trust.Changed -= OnDevicesChanged;
            host.Blocked.Changed -= OnDevicesChanged;
            host.ProgressChanged -= OnProgress;
            host.StatusChanged -= OnStatus;
            host.ReceiveStarted -= OnReceiveStarted;
            host.Received -= OnReceived;
            FastShare.Windows.Networking.DeviceProfile.Changed -= OnProfileChanged;
            host.Policy.PairingOpen = false;
            host.SetWindowOpen(false);
        }
        _busy?.Dispose();
        _busy = null;
    }

    private const int DwmUseImmersiveDarkMode = 20;
    private const int DwmSystemBackdropType = 38;
    private const int DwmBackdropAcrylic = 3;

    [StructLayout(LayoutKind.Sequential)]
    private struct Margins { public int Left, Right, Top, Bottom; }

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr window, int attribute, ref int value, int size);

    [DllImport("dwmapi.dll")]
    private static extern int DwmExtendFrameIntoClientArea(IntPtr window, ref Margins margins);
}
