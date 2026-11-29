using System.IO;
using System.Net;
using System.Net.Sockets;
using global::Windows.Devices.Enumeration;
using global::Windows.Devices.WiFiDirect;

namespace FastShare.Windows.Networking;

/// <summary>
/// A direct Wi-Fi link to a phone that leaves both devices on their normal Wi-Fi.
/// The phone makes itself visible over Wi-Fi Direct and this PC connects to it, so files skip the
/// router: about five times faster than going through it, and nobody loses their internet.
/// The first time, Windows and Android confirm the pairing with a PIN; after that they reconnect on their own.
/// </summary>
public sealed class WifiDirectLink : IAsyncDisposable
{
    /// <summary>Stands in for a network name in Turbo details: "the link is Wi-Fi Direct, nothing to join".</summary>
    public const string Marker = "wifi-direct";
    public const string MarkerPassphrase = "wifi-direct-link";

    /// <summary>Asks the person for the PIN the phone shows. Set by the app; null answers mean "cancelled".</summary>
    public static Func<string, CancellationToken, Task<string?>>? AskForPin { get; set; }

    /// <summary>Shows a PIN the person must type on the phone.</summary>
    public static Action<string, string>? ShowPin { get; set; }

    private readonly WiFiDirectDevice _device;
    /// <summary>A Windows pairing made only for this link, to be removed when it closes.</summary>
    private string? _forgetOnClose;

    public IPAddress LocalAddress { get; }
    public IPAddress RemoteAddress { get; }

    /// <summary>Raised when the phone ends the link, so whatever waits on it can finish at once.</summary>
    public event Action? Disconnected;

    private WifiDirectLink(WiFiDirectDevice device, IPAddress local, IPAddress remote)
    {
        _device = device;
        _device.ConnectionStatusChanged += OnStatusChanged;
        LocalAddress = local;
        RemoteAddress = remote;
    }

    /// <summary>Finds the phone by its Wi-Fi Direct address or name and connects.</summary>
    /// <param name="temporary">For a device that isn't paired with FastShare: a Windows pairing this link has to make
    /// is removed again when the link closes, and the device isn't remembered.</param>
    public static async Task<WifiDirectLink> ConnectAsync(string? deviceName, string? deviceAddress, string peerName,
        CancellationToken cancellationToken, bool temporary = false)
    {
        var selector = WiFiDirectDevice.GetDeviceSelector(WiFiDirectDeviceSelectorType.AssociationEndpoint);
        DeviceInformation? match = null;
        var clock = System.Diagnostics.Stopwatch.StartNew();
        // A phone linked before is remembered: connect straight away and skip the ~5 second scan.
        // (Android hides its Wi-Fi Direct address from apps, so the name is the key.)
        // Windows only connects straight to a phone it has seen in a scan since this app started;
        // before that, each direct try waits 10 seconds and fails. So: scan once, then go direct.
        if (!temporary && deviceName is { Length: > 0 } && KnownIds.TryGetValue(deviceName, out var knownId) && SeenThisRun.Contains(knownId))
        {
            // Windows sometimes reports a failure even though the phone accepted; trying the same phone
            // again (2-4 s) is much quicker than a fresh scan (5-20 s) followed by a new attempt.
            for (var attempt = 1; attempt <= 3; attempt++)
            {
                try
                {
                    var known = await WiFiDirectDevice.FromIdAsync(knownId, new WiFiDirectConnectionParameters { GroupOwnerIntent = 0 })
                        .AsTask(cancellationToken).ConfigureAwait(false);
                    if (known is not null) return Ready(known, deviceName, knownId, clock);
                }
                catch (Exception error) when (!cancellationToken.IsCancellationRequested &&
                    error is System.Runtime.InteropServices.COMException or ArgumentException or IOException)
                {
                    Background.AppLog.Info($"Wi-Fi Direct: connect {attempt} to {deviceName} failed ({error.HResult:X8}) after {clock.ElapsedMilliseconds} ms");
                    // "Not found": Windows lost track of the phone; a scan finds it again faster than retries.
                    if (error is ArgumentException || error.HResult == unchecked((int)0x80070288))
                    {
                        SeenThisRun.Remove(knownId);
                        break;
                    }
                }
                await Task.Delay(700, cancellationToken).ConfigureAwait(false);
            }
        }
        var deadline = DateTime.UtcNow + TimeSpan.FromSeconds(30);
        while (match is null)
        {
            var found = await DeviceInformation.FindAllAsync(selector).AsTask(cancellationToken).ConfigureAwait(false);
            match = found.FirstOrDefault(device => IsAddress(device.Id, deviceAddress))
                ?? found.FirstOrDefault(device => deviceName is { Length: > 0 } && device.Name == deviceName);
            if (match is not null) break;
            if (DateTime.UtcNow > deadline) throw new IOException($"{peerName} didn't show up over Wi-Fi Direct");
            await Task.Delay(300, cancellationToken).ConfigureAwait(false);
        }

        Background.AppLog.Info($"Wi-Fi Direct: found {match.Name} ({deviceAddress}) in {clock.ElapsedMilliseconds} ms (paired={match.Pairing.IsPaired})");
        clock.Restart();
        // The phone becomes the group owner, so it keeps its own Wi-Fi as it is.
        var parameters = new WiFiDirectConnectionParameters { GroupOwnerIntent = 0 };
        var madeForThisLink = temporary && !match.Pairing.IsPaired;
        if (!match.Pairing.IsPaired) await PairAsync(match, parameters, peerName, cancellationToken).ConfigureAwait(false);
        try
        {
            var link = await OpenAsync(match, parameters, temporary ? null : deviceName, peerName, clock, cancellationToken)
                .ConfigureAwait(false);
            if (madeForThisLink) link._forgetOnClose = match.Id;
            return link;
        }
        catch when (madeForThisLink)
        {
            await ForgetAsync(match.Id).ConfigureAwait(false);
            throw;
        }
    }

    private static async Task<WifiDirectLink> OpenAsync(DeviceInformation match, WiFiDirectConnectionParameters parameters,
        string? rememberAs, string peerName, System.Diagnostics.Stopwatch clock, CancellationToken cancellationToken)
    {
        // The phone may only just have become visible; a first attempt can fail while it settles.
        WiFiDirectDevice? device = null;
        for (var attempt = 1; device is null; attempt++)
        {
            try
            {
                device = await WiFiDirectDevice.FromIdAsync(match.Id, parameters).AsTask(cancellationToken).ConfigureAwait(false)
                    ?? throw new IOException($"Couldn't connect to {peerName} over Wi-Fi Direct");
            }
            catch (Exception error) when (attempt < 3 && !cancellationToken.IsCancellationRequested &&
                error is System.Runtime.InteropServices.COMException or IOException or OperationCanceledException)
            {
                Background.AppLog.Warn($"Wi-Fi Direct connect attempt {attempt} failed", error);
                await Task.Delay(1500, cancellationToken).ConfigureAwait(false);
            }
        }
        return Ready(device, rememberAs, match.Id, clock);
    }

    private static async Task ForgetAsync(string deviceId)
    {
        try
        {
            var device = await DeviceInformation.CreateFromIdAsync(deviceId, null, DeviceInformationKind.AssociationEndpoint)
                .AsTask().ConfigureAwait(false);
            var result = await device.Pairing.UnpairAsync().AsTask().ConfigureAwait(false);
            Background.AppLog.Info($"Wi-Fi Direct: removed the temporary Windows pairing ({result.Status})");
        }
        catch (Exception error) when (error is System.Runtime.InteropServices.COMException or ArgumentException
            or FileNotFoundException or InvalidOperationException or UnauthorizedAccessException)
        {
            Background.AppLog.Warn("Wi-Fi Direct: couldn't remove the temporary Windows pairing", error);
        }
    }

    /// <summary>Reads the link's addresses and remembers the phone for next time.</summary>
    private static WifiDirectLink Ready(WiFiDirectDevice device, string? deviceName, string id, System.Diagnostics.Stopwatch clock)
    {
        try
        {
            var pair = device.GetConnectionEndpointPairs().FirstOrDefault()
                ?? throw new IOException("The Wi-Fi Direct link has no address");
            if (!IPAddress.TryParse(pair.LocalHostName.CanonicalName, out var local) ||
                !IPAddress.TryParse(pair.RemoteHostName.CanonicalName, out var remote))
                throw new IOException("The Wi-Fi Direct link has no address");
            Background.AppLog.Info($"Wi-Fi Direct link up: {local} -> {remote} in {clock.ElapsedMilliseconds} ms");
            if (deviceName is { Length: > 0 }) Remember(deviceName, id);
            SeenThisRun.Add(id);
            return new WifiDirectLink(device, local, remote);
        }
        catch
        {
            device.Dispose();
            throw;
        }
    }

    private static readonly string KnownIdsPath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare", "wifi-direct-devices.json");

    private static readonly Dictionary<string, string> KnownIds = LoadKnownIds();
    private static readonly HashSet<string> SeenThisRun = [];

    private static Dictionary<string, string> LoadKnownIds()
    {
        try
        {
            return System.Text.Json.JsonSerializer.Deserialize<Dictionary<string, string>>(File.ReadAllText(KnownIdsPath)) ?? [];
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or System.Text.Json.JsonException)
        {
            return [];
        }
    }

    private static void Remember(string name, string id)
    {
        lock (KnownIds)
        {
            if (KnownIds.TryGetValue(name, out var existing) && existing == id) return;
            KnownIds[name] = id;
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(KnownIdsPath)!);
                File.WriteAllText(KnownIdsPath, System.Text.Json.JsonSerializer.Serialize(KnownIds));
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                Background.AppLog.Warn("Couldn't save the Wi-Fi Direct device list", error);
            }
        }
    }

    private static bool IsAddress(string id, string? address) =>
        address is { Length: 17 } && address != "02:00:00:00:00:00" &&
        id.EndsWith(address, StringComparison.OrdinalIgnoreCase);

    private static async Task PairAsync(DeviceInformation device, WiFiDirectConnectionParameters parameters, string peerName,
        CancellationToken cancellationToken)
    {
        var custom = device.Pairing.Custom;
        async void OnRequested(DeviceInformationCustomPairing _, DevicePairingRequestedEventArgs request)
        {
            var deferral = request.GetDeferral();
            try
            {
                switch (request.PairingKind)
                {
                    case DevicePairingKinds.ConfirmOnly:
                        request.Accept();
                        break;
                    case DevicePairingKinds.DisplayPin:
                        ShowPin?.Invoke(peerName, request.Pin);
                        request.Accept();
                        break;
                    case DevicePairingKinds.ProvidePin:
                        var pin = AskForPin is null ? null : await AskForPin(peerName, cancellationToken).ConfigureAwait(false);
                        if (pin is { Length: > 0 }) request.Accept(pin.Trim());
                        break;
                }
            }
            catch (Exception error) when (error is OperationCanceledException or InvalidOperationException)
            {
                // No answer: the pairing simply fails and the files go another way.
            }
            finally
            {
                deferral.Complete();
            }
        }
        custom.PairingRequested += OnRequested;
        try
        {
            var result = await custom.PairAsync(
                DevicePairingKinds.ConfirmOnly | DevicePairingKinds.DisplayPin | DevicePairingKinds.ProvidePin,
                DevicePairingProtectionLevel.Default, parameters).AsTask(cancellationToken).ConfigureAwait(false);
            if (result.Status is not (DevicePairingResultStatus.Paired or DevicePairingResultStatus.AlreadyPaired))
                throw new IOException($"Wi-Fi Direct pairing with {peerName} didn't finish ({result.Status})");
        }
        finally
        {
            custom.PairingRequested -= OnRequested;
        }
    }

    /// <summary>Waits until the phone is listening on the link, since it starts as soon as the link forms.</summary>
    public async Task WaitForListenerAsync(int port, CancellationToken cancellationToken)
    {
        var deadline = DateTime.UtcNow + TimeSpan.FromSeconds(15);
        while (true)
        {
            using var probe = new TcpClient(AddressFamily.InterNetwork);
            try
            {
                using var attempt = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
                attempt.CancelAfter(TimeSpan.FromSeconds(2));
                await probe.ConnectAsync(RemoteAddress, port, attempt.Token).ConfigureAwait(false);
                return;
            }
            catch (Exception error) when (!cancellationToken.IsCancellationRequested &&
                error is SocketException or OperationCanceledException && DateTime.UtcNow < deadline)
            {
                await Task.Delay(400, cancellationToken).ConfigureAwait(false);
            }
        }
    }

    private int _disposed;

    private void OnStatusChanged(WiFiDirectDevice sender, object _)
    {
        // Windows can still deliver a status change while (or after) the link is being shut down on another
        // thread; touching the closed device then is what took the whole app down. Ignore late events.
        if (Volatile.Read(ref _disposed) != 0) return;
        try
        {
            if (sender.ConnectionStatus == WiFiDirectConnectionStatus.Disconnected) Disconnected?.Invoke();
        }
        catch (Exception error) when (error is ObjectDisposedException or System.Runtime.InteropServices.COMException or InvalidOperationException) { }
    }

    public ValueTask DisposeAsync()
    {
        // Once only (a replaced link and its own shutdown can both get here), with the event unhooked first.
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return ValueTask.CompletedTask;
        try { _device.ConnectionStatusChanged -= OnStatusChanged; }
        catch (Exception error) when (error is System.Runtime.InteropServices.COMException or ObjectDisposedException) { }
        _device.Dispose();
        return _forgetOnClose is { } temporaryPairing ? new ValueTask(ForgetAsync(temporaryPairing)) : ValueTask.CompletedTask;
    }
}
