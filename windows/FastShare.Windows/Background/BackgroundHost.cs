using System.Collections.Concurrent;
using System.IO;
using System.Net.NetworkInformation;
using System.Text.Json;
using FastShare.Windows.Networking;
using Microsoft.Win32;

namespace FastShare.Windows.Background;

public sealed class AppSettings
{
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };
    private string? _path;

    public bool OnlyMyDevices { get; set; }
    /// <summary>Keep running in the tray after the window closes, and start with Windows.</summary>
    public bool StartAtLogin { get; set; } = true;
    /// <summary>"Send with FastShare" in File Explorer's right-click menu.</summary>
    public bool ShowInExplorerMenu { get; set; } = true;
    /// <summary>Reach paired devices over Bluetooth when there's no shared Wi-Fi.</summary>
    public bool UseBluetooth { get; set; } = true;
    /// <summary>"auto", "direct" or "wifi": how files travel to and from a paired phone.</summary>
    public string LinkMode { get; set; } = "auto";
    public bool CloseNoticeShown { get; set; }
    /// <summary>Where received files are saved; null means the Downloads folder.</summary>
    public string? SaveFolder { get; set; }
    /// <summary>Photos go to Pictures\FastShare and videos to Videos\FastShare instead of the folder above.</summary>
    public bool MediaToLibraries { get; set; } = true;
    /// <summary>The name other devices see for this PC; null means the PC's own name.</summary>
    public string? DeviceName { get; set; }
    /// <summary>Everyone nearby may see this PC's photo (true), or only paired devices (false, the default).</summary>
    public bool PhotoPublic { get; set; }
    /// <summary>Folders a paired phone may browse and pull files from. Empty means nothing is shared.</summary>
    public List<string> SharedFolders { get; set; } = [];
    /// <summary>
    /// Shared folders where a paired phone may only look and download. Every other shared folder also lets a paired phone
    /// rename, delete (to the Recycle Bin), make folders, edit text and save edited pictures.
    /// </summary>
    public List<string> ReadOnlyFolders { get; set; } = [];
    /// <summary>Text or a link from a phone goes on the clipboard (true, the default), or is only saved as a file.</summary>
    public bool CopyReceivedText { get; set; } = true;
    /// <summary>Upload and download speed of this PC in two small lines on the taskbar. Off by default.</summary>
    public bool ShowNetSpeed { get; set; }
    /// <summary>A paired phone may lock this PC (Lock this PC on the phone). On by default; strangers never can.</summary>
    public bool LetPhonesLockPc { get; set; } = true;
    /// <summary>
    /// Send clipboard's shortcut (an id from the static ClipboardShortcut.Choices), or null: off, the default. Earlier
    /// versions always used Ctrl+Alt+C and saved nothing, so they start with it off too.
    /// </summary>
    public string? ClipboardShortcut { get; set; }

    public static AppSettings Load(string path)
    {
        AppSettings settings;
        try { settings = File.Exists(path) ? JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(path)) ?? new() : new(); }
        catch (JsonException) { settings = new(); }
        settings._path = path;
        return settings;
    }

    public void Save()
    {
        if (_path is null) return;
        Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
        File.WriteAllText(_path, JsonSerializer.Serialize(this, JsonOptions));
    }

    /// <summary>Starts hidden in the tray at sign-in. Applies to this Windows user only.</summary>
    public void ApplyStartAtLogin()
    {
        using var key = Registry.CurrentUser.CreateSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run");
        if (StartAtLogin && Environment.ProcessPath is { } path) key.SetValue("FastShare", $"\"{path}\" --background");
        else key.DeleteValue("FastShare", throwOnMissingValue: false);
    }
}

/// <summary>
/// Keeps this PC reachable after the window closes. Nothing here polls: it waits on sockets and
/// network-change events, so it uses no CPU until another device makes contact.
/// </summary>
public sealed class BackgroundHost : IAsyncDisposable
{
    public static readonly TimeSpan BackgroundBeacon = TimeSpan.FromSeconds(30);
    public static readonly TimeSpan WindowOpenBeacon = TimeSpan.FromSeconds(3);
    private static readonly TimeSpan PeerExpiry = TimeSpan.FromSeconds(75);

    private readonly ConcurrentDictionary<string, (NearbyPeer Peer, DateTime Seen)> _peers = new(StringComparer.Ordinal);
    private readonly SemaphoreSlim _receiverLock = new(1, 1);
    private readonly Progress<TransferProgress> _progress = new();
    private LanTransferServer? _server;
    private LanDiscoveryService? _discovery;
    private ReceiverSession? _session;
    private TurboReceiveHost? _turboHost;
    private CancellationTokenSource? _networkDebounce;
    private BleLinkService? _ble;
    private bool _windowOpen;
    private bool _paused;
    private bool _disposed;

    public BackgroundHost(string? root = null)
    {
        Root = root ?? AppData.Root;
        Identity = DeviceIdentity.LoadOrCreate(Root);
        Trust = new TrustStore(Path.Combine(Root, "trusted-devices.json"));
        Blocked = new BlockList(Path.Combine(Root, "blocked-devices.json"));
        // "Decline and block" is checked before any prompt; previews go only to devices that will prompt.
        OfferGate.Shared.Blocked = Blocked.IsBlocked;
        OfferPreviewMaker.IsPaired = Trust.IsTrusted;
        Settings = AppSettings.Load(Path.Combine(Root, "settings.json"));
        Pull = new PullShare(() => Settings.SharedFolders,
            () => Settings.SharedFolders.Where(folder => !Settings.ReadOnlyFolders.Contains(folder, StringComparer.OrdinalIgnoreCase)).ToList()) { Send = SendPulledAsync, Thumbnail = (path, size) => Ui.Thumbnails.JpegAsync(path, size) };
        Policy = new ReceivePolicy { OnlyMyDevices = Settings.OnlyMyDevices };
        PcLock = new PcLockGate(new WorkstationLocker(), () => Settings.LetPhonesLockPc, () => _sessionLocked);
        PcLock.Locked += device => LockedByPhone?.Invoke(device.Name);
        // A folder chosen earlier, if it's still there (an unplugged drive falls back to Downloads).
        if (Settings.SaveFolder is { } saved && Directory.Exists(saved)) Downloads = saved;
        _progress.ProgressChanged += (_, value) => ProgressChanged?.Invoke(value);
        Received += summary => LastSavedFolder = Storage.SaveFolder.FolderOf(summary.FirstSavedPath) ?? LastSavedFolder;
    }

    /// <summary>The folder the latest received file went to, or null before any. Photos and videos may not be in Downloads.</summary>
    public string? LastSavedFolder { get; private set; }

    public string Root { get; }
    public string PrivateRoot => Path.Combine(Root, "Partial");
    /// <summary>The user's real Downloads folder, even if it was moved (to OneDrive or another drive).</summary>
    public static string DefaultDownloads { get; } = FindDownloads();

    /// <summary>Where received files are saved: the folder chosen in Settings, or Downloads.</summary>
    public static string Downloads { get; private set; } = DefaultDownloads;

    /// <summary>
    /// Saves received files to [folder] from now on (null: back to Downloads). Applies at once to the running
    /// receivers, including a direct link that's already up, so nothing has to restart.
    /// </summary>
    public void SetSaveFolder(string? folder)
    {
        var target = string.IsNullOrWhiteSpace(folder) || string.Equals(folder, DefaultDownloads, StringComparison.OrdinalIgnoreCase) ? null : folder;
        Settings.SaveFolder = target;
        Settings.Save();
        Downloads = target ?? DefaultDownloads;
        if (_server is { } server) server.DestinationDirectory = Downloads;
        if (_turboHost is { } turbo) turbo.Destination = Downloads;
        AppLog.Info("Received files now go to the chosen folder");
    }

    private static string FindDownloads()
    {
        try
        {
            var folder = new Guid("374DE290-123F-4565-9164-39C4925E467B");
            if (SHGetKnownFolderPath(folder, 0, IntPtr.Zero, out var path) == 0 && Directory.Exists(path)) return path;
        }
        catch (Exception error) when (error is DllNotFoundException or EntryPointNotFoundException) { }
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
    }

    [System.Runtime.InteropServices.DllImport("shell32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
    private static extern int SHGetKnownFolderPath([System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.LPStruct)] Guid id,
        uint flags, IntPtr token, out string path);
    public DeviceIdentity Identity { get; }
    public TrustStore Trust { get; }
    /// <summary>Devices refused with "Decline and block".</summary>
    public BlockList Blocked { get; }
    public AppSettings Settings { get; }
    public ReceivePolicy Policy { get; }
    /// <summary>The name other devices see: the one chosen in Settings, or this PC's own name.</summary>
    public string Name => string.IsNullOrWhiteSpace(Settings.DeviceName) ? Environment.MachineName : Settings.DeviceName!;

    /// <summary>A changed name or photo is announced when the receiver starts, so it restarts to apply one.</summary>
    public async Task ApplyProfileAsync()
    {
        await StopReceiverAsync().ConfigureAwait(false);
        await EnsureReceiverAsync().ConfigureAwait(false);
    }

    private readonly HashSet<string> _fetchingAvatars = [];
    private readonly ConcurrentDictionary<string, DateTime> _avatarDeclinedAt = new(StringComparer.Ordinal);

    /// <summary>Fetches a paired device's new photo when its tag changes, and forgets it when the device removes it.</summary>
    private void SyncAvatar(NearbyPeer peer)
    {
        var cached = DeviceProfile.PeerTag(peer.CertificateFingerprint);
        if (peer.AvatarTag is null)
        {
            if (cached is not null) DeviceProfile.ForgetPeer(peer.CertificateFingerprint);
            return;
        }
        if (cached == peer.AvatarTag) return;
        // A device that keeps its photo private says no; ask again only now and then, in case it turns public.
        if (_avatarDeclinedAt.TryGetValue(peer.CertificateFingerprint, out var declined) && DateTime.UtcNow - declined < TimeSpan.FromMinutes(2)) return;
        lock (_fetchingAvatars) if (!_fetchingAvatars.Add(peer.CertificateFingerprint)) return;
        _ = Task.Run(async () =>
        {
            try
            {
                var photo = await AvatarClient.FetchAsync(peer, Identity, CancellationToken.None).ConfigureAwait(false);
                if (photo is null) _avatarDeclinedAt[peer.CertificateFingerprint] = DateTime.UtcNow;
                else if (photo.Tag == peer.AvatarTag) DeviceProfile.SavePeer(peer.CertificateFingerprint, photo.Tag, photo.Bytes);
            }
            catch (Exception error) when (error is IOException or System.Net.Sockets.SocketException or OperationCanceledException
                or System.Security.Authentication.AuthenticationException or System.IO.InvalidDataException or ArgumentException)
            {
                AppLog.Warn($"Couldn't get the photo of {peer.DisplayName}", error);
            }
            finally { lock (_fetchingAvatars) _fetchingAvatars.Remove(peer.CertificateFingerprint); }
        });
    }

    /// <summary>Folders shared with paired phones for "Pull from PC". Empty until the person adds one.</summary>
    public PullShare Pull { get; }

    /// <summary>Lock the PC from a paired phone: who may, and how often.</summary>
    public PcLockGate PcLock { get; }

    /// <summary>A paired phone just locked this PC; its name.</summary>
    public event Action<string>? LockedByPhone;

    // Whether Windows shows the lock screen, so a phone never locks a locked PC again. Only Windows' own events set it.
    private volatile bool _sessionLocked;

    private void OnSessionSwitch(object? sender, SessionSwitchEventArgs e)
    {
        if (e.Reason == SessionSwitchReason.SessionLock) _sessionLocked = true;
        else if (e.Reason is SessionSwitchReason.SessionUnlock or SessionSwitchReason.SessionLogon) _sessionLocked = false;
    }

    /// <summary>A paired phone asked for files from a shared folder: send them like any other transfer.</summary>
    private Task SendPulledAsync(TrustedDevice device, IReadOnlyList<string> files, IReadOnlyDictionary<string, string> folders) =>
        TurboCoordinator.SendToPhoneAsync(PeerFor(device), Name, files, files.Select(_ => Guid.NewGuid().ToString("N")).ToArray(),
            Progress, status => AppLog.Info($"Pull: {status}"), CancellationToken.None, folders, Identity, device,
            Settings.UseBluetooth, Settings.LinkMode);

    /// <summary>A paired device as seen nearby, or else at the address it was last seen at.</summary>
    private NearbyPeer PeerFor(TrustedDevice device) =>
        _peers.Values.Select(entry => entry.Peer).FirstOrDefault(item => item.CertificateFingerprint == device.Fingerprint)
            ?? (device.Address is { } address
                ? new NearbyPeer(device.DeviceId, device.Name, address, device.Port, device.DeviceId, device.Fingerprint, "android")
                : null)
            ?? throw new IOException($"{device.Name} isn't reachable right now");

    private int _sendingClipboard;

    /// <summary>
    /// Send clipboard (the shortcut): sends copied text to the paired device last sent to, as a small text file the phone
    /// copies to its clipboard. Recorded in History like any send. Returns the short message to show. Never throws.
    /// </summary>
    public async Task<string> SendClipboardAsync(string? text)
    {
        var plan = ClipboardSend.Plan(text, Trust.All, History.All);
        if (plan is not ClipboardPlan.Send send) return plan.Message;
        // A second press while the first is still on its way would only send the same text twice.
        if (Interlocked.Exchange(ref _sendingClipboard, 1) == 1) return "Still sending what you copied";
        try
        {
            var path = Storage.TextShare.CreateFile(send.Text, Path.Combine(Path.GetTempPath(), "FastShare"));
            var clock = System.Diagnostics.Stopwatch.StartNew();
            AppLog.Info($"Send clipboard to {send.Device.Name} ({send.Text.Length} characters)");
            var result = await TurboCoordinator.SendToPhoneAsync(PeerFor(send.Device), Name, [path], [Guid.NewGuid().ToString("N")],
                null, status => AppLog.Info($"Clipboard: {status}"), CancellationToken.None, null, Identity, send.Device,
                Settings.UseBluetooth, Settings.LinkMode).ConfigureAwait(false);
            History.Add(new HistoryEntry(DateTime.Now, false, send.Device.Name, [path], result.TotalBytes, clock.Elapsed.TotalSeconds));
            return plan.Message;
        }
        catch (Exception error)
        {
            AppLog.Warn("Send clipboard failed", error);
            return $"Couldn't send to {send.Device.Name}. Check that it's nearby, then try again.";
        }
        finally { Interlocked.Exchange(ref _sendingClipboard, 0); }
    }
    public bool IsReachable => _session is not null;

    public Func<IncomingOffer, CancellationToken, Task<bool>> ApproveOffer { get; set; } = (_, _) => Task.FromResult(false);
    public Func<PairingRequest, CancellationToken, Task<bool>> ConfirmPairing { get; set; } = (_, _) => Task.FromResult(false);
    public event Action? PeersChanged;
    public event Action<string>? StatusChanged;
    public event Action<TransferProgress>? ProgressChanged;
    public event Action<ReceivedSummary>? Received;
    /// <summary>Files from another device have started to arrive.</summary>
    public event Action<IncomingOffer>? ReceiveStarted;

    public IProgress<TransferProgress> Progress => _progress;

    /// <summary>Stops whatever is arriving from another device right now.</summary>
    public void CancelIncoming()
    {
        // Files may be arriving over Wi-Fi or over the direct link; stop both.
        _server?.CancelActive();
        _turboHost?.CancelActive();
    }

#if DEBUG
    /// <summary>
    /// Test hook, debug builds only (like the phone's debug intent): files listed one per line in
    /// %LocalAppData%\FastShare\debug-send.txt are sent to the first paired phone nearby, as a tap would.
    /// </summary>
    private void WatchDebugSends() => _ = Task.Run(async () =>
    {
        var trigger = Path.Combine(Root, "debug-send.txt");
        while (true)
        {
            await Task.Delay(1000).ConfigureAwait(false);
            if (!File.Exists(trigger)) continue;
            string[] files;
            try { files = File.ReadAllLines(trigger).Where(File.Exists).ToArray(); File.Delete(trigger); }
            catch (IOException) { continue; }
            var peer = _peers.Values.Select(entry => entry.Peer).FirstOrDefault(p => Trust.Get(p.CertificateFingerprint) is not null);
            if (peer is null || files.Length == 0) { AppLog.Info("Debug send: no paired phone or no files"); continue; }
            var clock = System.Diagnostics.Stopwatch.StartNew();
            try
            {
                var result = await Networking.TurboCoordinator.SendToPhoneAsync(peer, Name, files,
                    files.Select(_ => Guid.NewGuid().ToString("N")).ToArray(), null, status => AppLog.Info("Debug send: " + status),
                    CancellationToken.None, null, Identity, Trust.Get(peer.CertificateFingerprint), Settings.UseBluetooth, Settings.LinkMode)
                    .ConfigureAwait(false);
                AppLog.Info($"Debug send: {result.TotalBytes / 1_000_000} MB done in {clock.ElapsedMilliseconds} ms");
            }
            catch (Exception error) { AppLog.Warn("Debug send failed", error); }
        }
    });
#endif

    public async Task StartAsync()
    {
#if DEBUG
        WatchDebugSends();
#endif
        NetworkChange.NetworkAddressChanged += OnNetworkChanged;
        SystemEvents.SessionSwitch += OnSessionSwitch;
        await TurboHotspot.RecoverAsync().ConfigureAwait(false);
        RemoveStalePartials();
        ApplyBluetooth();
        await EnsureReceiverAsync().ConfigureAwait(false);
    }

    /// <summary>Deletes partial copies from interrupted transfers that weren't resumed within three days.</summary>
    private void RemoveStalePartials()
    {
        try
        {
            if (!Directory.Exists(PrivateRoot)) return;
            var cutoff = DateTime.UtcNow - TimeSpan.FromDays(3);
            foreach (var file in Directory.EnumerateFiles(PrivateRoot, "*.part", SearchOption.AllDirectories))
                if (File.GetLastWriteTimeUtc(file) < cutoff) File.Delete(file);
            foreach (var folder in Directory.EnumerateDirectories(PrivateRoot))
                if (!Directory.EnumerateFileSystemEntries(folder).Any()) Directory.Delete(folder);
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { AppLog.Warn("Couldn't clear old partial files", error); }
    }

    /// <summary>Listens for paired phones over Bluetooth, or stops, to match the setting.</summary>
    public void ApplyBluetooth()
    {
        if (Settings.UseBluetooth)
        {
            if (_ble is not null) return;
            _ble = new BleLinkService(Trust);
            _ble.LinkRequested += device => _ = OpenLinkForAsync(device);
            _ble.StartListening();
        }
        else
        {
            _ble?.Dispose();
            _ble = null;
        }
    }

    public bool BluetoothListening => _ble?.IsListening == true;

    /// <summary>A paired phone with no shared Wi-Fi wants to send: open the direct link it already knows.</summary>
    private async Task OpenLinkForAsync(TrustedDevice device)
    {
        if (device.LinkSecret is not { } secret || _turboHost is null) return;
        StatusChanged?.Invoke($"{device.Name} is sending over the direct link");
        await _turboHost.StartAsync(Name, CancellationToken.None, LinkKeys.Ssid(secret), LinkKeys.Passphrase(secret)).ConfigureAwait(false);
    }

    /// <summary>Nearby devices heard recently. Paired devices are listed separately and stay visible.</summary>
    public IReadOnlyList<NearbyPeer> Peers
    {
        get
        {
            var cutoff = DateTime.UtcNow - PeerExpiry;
            return _peers.Values.Where(item => item.Seen >= cutoff).Select(item => item.Peer)
                .OrderBy(peer => peer.DisplayName, StringComparer.CurrentCultureIgnoreCase).ToArray();
        }
    }

    public void SetWindowOpen(bool open)
    {
        _windowOpen = open;
        if (_discovery is { } discovery) discovery.AdvertiseInterval = open ? WindowOpenBeacon : BackgroundBeacon;
        if (open) _ = QueryNearbyAsync();
    }

    public async Task QueryNearbyAsync()
    {
        try { await LanDiscoveryService.SendQueryAsync().ConfigureAwait(false); }
        catch (Exception error) when (error is NetworkInformationException or IOException or ObjectDisposedException) { }
        PeersChanged?.Invoke();
    }

    /// <summary>Frees the receive port while a code-based Turbo session uses it.</summary>
    public async Task PauseReceiverAsync()
    {
        _paused = true;
        await StopReceiverAsync().ConfigureAwait(false);
    }

    public async Task ResumeReceiverAsync()
    {
        _paused = false;
        await EnsureReceiverAsync().ConfigureAwait(false);
    }

    private void SetOnlyMyDevices(bool value)
    {
        Settings.OnlyMyDevices = value;
        Policy.OnlyMyDevices = value;
        Settings.Save();
    }

    /// <summary>One of the five receive choices: only my devices, anyone for 2, 10 or 30 minutes, or anyone until switched off.</summary>
    public void ApplyReceiveChoice(ReceiveChoice choice) => choice.Apply(Policy.Window, value =>
    {
        // A settings file that won't save must not stop the door from opening or closing.
        try { SetOnlyMyDevices(value); }
        catch (IOException error) { AppLog.Warn("Couldn't save settings", error); }
    });

    public LanTransferServer CreateCodeReceiver(Action<string> status) => new(PrivateRoot, Downloads, (offer, token) => ApproveOffer(offer, token),
        Progress, status, System.Net.IPAddress.Any, identity: Identity, trust: Trust, policy: Policy,
        confirmPairing: null, received: summary => Received?.Invoke(summary), started: offer => ReceiveStarted?.Invoke(offer), pull: Pull, displayName: Name, ownAvatar: DeviceProfile.OwnBytes, photoPublic: () => Settings.PhotoPublic,
        mediaToLibraries: () => Settings.MediaToLibraries);

    private void OnNetworkChanged(object? sender, EventArgs e)
    {
        // Wi-Fi changes arrive in bursts; act once they settle.
        var debounce = new CancellationTokenSource();
        Interlocked.Exchange(ref _networkDebounce, debounce)?.Cancel();
        _ = Task.Delay(TimeSpan.FromSeconds(2), debounce.Token).ContinueWith(
            _ => EnsureReceiverAsync(), debounce.Token, TaskContinuationOptions.OnlyOnRanToCompletion, TaskScheduler.Default).Unwrap();
    }

    private async Task EnsureReceiverAsync()
    {
        await _receiverLock.WaitAsync().ConfigureAwait(false);
        try
        {
            if (_disposed || _paused) return;
            string? address = null;
            try { address = LanTransferServer.GetLocalIpv4Address().ToString(); }
            catch (InvalidOperationException) { }
            // Created even with no Wi-Fi at all: that's exactly when a phone calls over Bluetooth.
            _turboHost ??= new TurboReceiveHost(PrivateRoot, Downloads, (offer, token) => ApproveOffer(offer, token), Progress,
                status => StatusChanged?.Invoke(status), Identity, Trust, Policy, summary => Received?.Invoke(summary),
                offer => ReceiveStarted?.Invoke(offer), mediaToLibraries: () => Settings.MediaToLibraries);
            if (address == _session?.Address && (address is null || _server is not null))
            {
                if (address is null) StatusChanged?.Invoke("Waiting for Wi-Fi");
                return;
            }
            await StopReceiverCoreAsync().ConfigureAwait(false);
            if (address is null)
            {
                StatusChanged?.Invoke("Waiting for Wi-Fi");
                return;
            }
            var server = new LanTransferServer(PrivateRoot, Downloads, (offer, token) => ApproveOffer(offer, token), Progress,
                status => StatusChanged?.Invoke(status),
                offerGate: OfferGate.Shared,
                turboRequested: (peer, request, token) => peer?.LinkSecret is { } secret
                    ? _turboHost.StartAsync(Name, token, LinkKeys.Ssid(secret), LinkKeys.Passphrase(secret), request, peer.Name, peer.Fingerprint)
                    : _turboHost.StartAsync(Name, token, request: request, peerName: peer?.Name ?? "your phone"),
                identity: Identity, trust: Trust, policy: Policy,
                confirmPairing: (request, token) => ConfirmPairing(request, token),
                received: summary => Received?.Invoke(summary),
                started: offer => ReceiveStarted?.Invoke(offer),
                pull: Pull, displayName: Name, ownAvatar: DeviceProfile.OwnBytes, photoPublic: () => Settings.PhotoPublic,
        mediaToLibraries: () => Settings.MediaToLibraries, pcLock: PcLock);
            try
            {
                _session = await server.StartAsync().ConfigureAwait(false);
                _server = server;
                var discovery = new LanDiscoveryService { AdvertiseInterval = _windowOpen ? WindowOpenBeacon : BackgroundBeacon };
                discovery.PeerSeen += OnPeerSeen;
                discovery.StartAdvertising(_session, DeviceProfile.OwnTag());
                discovery.StartListening();
                _discovery = discovery;
                StatusChanged?.Invoke("Ready");
            }
            catch (Exception error) when (error is IOException or System.Net.Sockets.SocketException or InvalidOperationException)
            {
                await server.DisposeAsync().ConfigureAwait(false);
                _session = null;
                _server = null;
                StatusChanged?.Invoke("Waiting for Wi-Fi");
            }
        }
        finally { _receiverLock.Release(); }
    }

    private void OnPeerSeen(NearbyPeer peer)
    {
        var isNew = !_peers.TryGetValue(peer.DeviceId, out var previous) || previous.Peer != peer;
        _peers[peer.DeviceId] = (peer, DateTime.UtcNow);
        Trust.UpdateAddress(peer.CertificateFingerprint, peer.Address, peer.Port);
        if (isNew) PeersChanged?.Invoke();
        SyncAvatar(peer);
        RefreshName(peer);
        WarmUpOnce(peer);
    }

    private readonly ConcurrentDictionary<string, DateTime> _nameAskedAt = new(StringComparer.OrdinalIgnoreCase);

    /// <summary>
    /// A paired device that announces a different name than the one saved (the person renamed it) is asked, over the secure
    /// link, what it is called now. The saved name changes only on its own answer, and at most one question per 5 minutes.
    /// </summary>
    private void RefreshName(NearbyPeer peer)
    {
        var saved = Trust.Get(peer.CertificateFingerprint);
        if (saved is null || string.Equals(saved.Name, peer.DisplayName, StringComparison.Ordinal)) return;
        var now = DateTime.UtcNow;
        if (_nameAskedAt.TryGetValue(peer.CertificateFingerprint, out var asked) && now - asked < TimeSpan.FromMinutes(5)) return;
        _nameAskedAt[peer.CertificateFingerprint] = now;
        _ = Task.Run(async () =>
        {
            try
            {
                var name = await AvatarClient.NameAsync(peer, Identity, CancellationToken.None).ConfigureAwait(false);
                AppLog.Info($"Name check: {peer.DisplayName} says it is called {name ?? "(nothing)"}");
                if (name is not null) Trust.Rename(peer.CertificateFingerprint, name);
            }
            catch (Exception error) when (error is not OutOfMemoryException)
            {
                AppLog.Warn($"Couldn't ask {peer.DisplayName} for its name", error);
            }
        });
    }

    private readonly ConcurrentDictionary<string, bool> _warmed = new(StringComparer.OrdinalIgnoreCase);

    /// <summary>
    /// Windows needs up to ~30 s to find a phone over Wi-Fi Direct the first time after this app starts, and
    /// 2-8 s after that. So the first time a paired phone shows up, one link is set up in the background
    /// (the phone lets it go after a few idle minutes), and the user's first real send is fast too.
    /// </summary>
    private void WarmUpOnce(NearbyPeer peer)
    {
        if (Settings.LinkMode == "wifi" || Trust.Get(peer.CertificateFingerprint) is null) return;
        if (!_warmed.TryAdd(peer.CertificateFingerprint, true)) return;
        _ = Task.Run(async () =>
        {
            await Task.Delay(TimeSpan.FromSeconds(3)).ConfigureAwait(false);
            var asked = await Networking.TurboCoordinator.RequestHoldAsync(peer, Identity, CancellationToken.None).ConfigureAwait(false);
            AppLog.Info($"Phase: warm-up link with {peer.DisplayName} asked: {asked}");
        });
    }

    private async Task StopReceiverAsync()
    {
        await _receiverLock.WaitAsync().ConfigureAwait(false);
        try { await StopReceiverCoreAsync().ConfigureAwait(false); }
        finally { _receiverLock.Release(); }
    }

    private async Task StopReceiverCoreAsync()
    {
        var server = _server;
        var discovery = _discovery;
        _server = null;
        _discovery = null;
        _session = null;
        if (server is not null) await server.DisposeAsync().ConfigureAwait(false);
        if (discovery is not null) await discovery.DisposeAsync().ConfigureAwait(false);
    }

    public async ValueTask DisposeAsync()
    {
        _disposed = true;
        NetworkChange.NetworkAddressChanged -= OnNetworkChanged;
        SystemEvents.SessionSwitch -= OnSessionSwitch;
        _ble?.Dispose();
        if (_turboHost is not null) await _turboHost.StopAsync().ConfigureAwait(false);
        await StopReceiverAsync().ConfigureAwait(false);
        Identity.Dispose();
    }
}
