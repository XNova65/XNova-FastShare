using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using Windows.Devices.WiFiDirect;
using Windows.Networking.Connectivity;
using Windows.Security.Credentials;
using Windows.Networking.NetworkOperators;

namespace FastShare.Windows.Networking;

/// <summary>Credentials and address of the private PC-hosted Wi-Fi link.</summary>
public sealed record TurboLink(string Ssid, string Passphrase, string HostAddress, string Band);

/// <summary>
/// Hosts a direct PC-to-phone Wi-Fi link with Windows Mobile Hotspot, preferring 5 GHz.
/// The previous hotspot configuration and on/off state are restored when the link stops.
/// </summary>
public sealed class TurboHotspot : IAsyncDisposable
{
    private NetworkOperatorTetheringManager? _manager;
    private WiFiDirectAdvertisementPublisher? _publisher;
    private WiFiDirectConnectionListener? _listener;
    private NetworkOperatorTetheringAccessPointConfiguration? _original;
    private bool _wasOn;
    private bool _started;

    /// <summary>Starts the link. A paired device passes its own fixed name and password, so the phone can rejoin without a code.</summary>
    public async Task<TurboLink> StartAsync(CancellationToken cancellationToken = default, string? ssid = null, string? passphrase = null)
    {
        // Preferred: a Wi-Fi Direct network of its own. It leaves the user's Mobile hotspot settings
        // untouched and works even when this PC has no network connection at all.
        var direct = await TryWiFiDirectAsync(ssid ?? RandomName(),
            passphrase ?? RandomPassphrase(16), cancellationToken).ConfigureAwait(false);
        if (direct is not null) return direct;
        return await StartMobileHotspotAsync(cancellationToken, ssid, passphrase).ConfigureAwait(false);
    }

    private async Task<TurboLink?> TryWiFiDirectAsync(string ssid, string passphrase, CancellationToken cancellationToken)
    {
        WiFiDirectAdvertisementPublisher? publisher = null;
        try
        {
            publisher = new WiFiDirectAdvertisementPublisher();
            var advertisement = publisher.Advertisement;
            advertisement.IsAutonomousGroupOwnerEnabled = true;
            advertisement.ListenStateDiscoverability = WiFiDirectAdvertisementListenStateDiscoverability.None;
            advertisement.LegacySettings.IsEnabled = true;
            advertisement.LegacySettings.Ssid = ssid;
            advertisement.LegacySettings.Passphrase = new PasswordCredential { Password = passphrase };
            var started = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            publisher.StatusChanged += (_, args) =>
            {
                if (args.Status == WiFiDirectAdvertisementPublisherStatus.Started) started.TrySetResult(true);
                else if (args.Status == WiFiDirectAdvertisementPublisherStatus.Aborted) started.TrySetResult(false);
            };
            publisher.Start();
            var finished = await Task.WhenAny(started.Task, Task.Delay(TimeSpan.FromSeconds(8), cancellationToken)).ConfigureAwait(false);
            if (finished != started.Task || !await started.Task.ConfigureAwait(false)) throw new InvalidOperationException("Wi-Fi Direct did not start");
            // Phones join as ordinary Wi-Fi clients; the listener keeps Windows accepting them.
            _listener = new WiFiDirectConnectionListener();
            _listener.ConnectionRequested += (_, _) => { };
            _publisher = publisher;
            var host = await WaitForHostAddressAsync(cancellationToken).ConfigureAwait(false);
            return new TurboLink(ssid, passphrase, host, "WiFiDirect");
        }
        catch (Exception error) when (error is COMException or UnauthorizedAccessException or InvalidOperationException or TypeLoadException)
        {
            try { publisher?.Stop(); } catch (Exception stop) when (stop is COMException or InvalidOperationException) { }
            _publisher = null;
            _listener = null;
            return null;
        }
    }

    private async Task<TurboLink> StartMobileHotspotAsync(CancellationToken cancellationToken, string? ssid, string? passphrase)
    {
        _manager = CreateManager();
        var current = _manager.GetCurrentAccessPointConfiguration();
        _wasOn = _manager.TetheringOperationalState == TetheringOperationalState.On;
        var ours = IsOurs(current.Ssid);

        if (_wasOn && ours)
        {
            // A FastShare link is still up, for example after a crash. Reuse it if it matches, otherwise restart it.
            if (ssid is null || current.Ssid == ssid)
            {
                _started = true;
                _wasOn = false;
                return new TurboLink(current.Ssid, current.Passphrase,
                    await WaitForHostAddressAsync(cancellationToken).ConfigureAwait(false), current.Band.ToString());
            }
            await _manager.StopTetheringAsync().AsTask(cancellationToken).ConfigureAwait(false);
            _wasOn = false;
        }
        if (_wasOn && ssid is not null && current.Ssid != ssid)
            throw new InvalidOperationException("Mobile hotspot is already on with other settings. Turn it off to link without Wi-Fi.");
        if (_wasOn)
        {
            // Reuse the user's running hotspot unchanged.
            return new TurboLink(current.Ssid, current.Passphrase,
                await WaitForHostAddressAsync(cancellationToken).ConfigureAwait(false), current.Band.ToString());
        }

        // The user's own hotspot settings, kept on disk so they come back even if FastShare crashes.
        var saved = LoadOriginal();
        if (saved is null && !ours)
        {
            saved = (current.Ssid, current.Passphrase, current.Band);
            SaveOriginal(saved.Value);
        }
        if (saved is { } original)
        {
            _original = new NetworkOperatorTetheringAccessPointConfiguration
            {
                Ssid = original.Ssid,
                Passphrase = original.Passphrase,
                Band = original.Band,
            };
        }

        var config = new NetworkOperatorTetheringAccessPointConfiguration
        {
            Ssid = ssid ?? RandomName(),
            Passphrase = passphrase ?? RandomPassphrase(16),
            Band = TetheringWiFiBand.Auto,
        };
        if (config.IsBandSupported(TetheringWiFiBand.FiveGigahertz)) config.Band = TetheringWiFiBand.FiveGigahertz;

        await _manager.ConfigureAccessPointAsync(config).AsTask(cancellationToken).ConfigureAwait(false);
        var result = await _manager.StartTetheringAsync().AsTask(cancellationToken).ConfigureAwait(false);
        if (result.Status != TetheringOperationStatus.Success)
        {
            await RestoreConfigAsync().ConfigureAwait(false);
            throw new InvalidOperationException($"Windows could not start the Turbo link ({result.Status}). {result.AdditionalErrorMessage}".Trim());
        }
        _started = true;
        var host = await WaitForHostAddressAsync(cancellationToken).ConfigureAwait(false);
        return new TurboLink(config.Ssid, config.Passphrase, host, config.Band.ToString());
    }

    /// <summary>
    /// Windows hosts its hotspot from an existing connection. The internet one is preferred, but any
    /// connected network works, such as Ethernet without internet or Wi-Fi at a different place.
    /// </summary>
    private static NetworkOperatorTetheringManager CreateManager()
    {
        var profiles = new List<ConnectionProfile>();
        if (NetworkInformation.GetInternetConnectionProfile() is { } internet) profiles.Add(internet);
        profiles.AddRange(NetworkInformation.GetConnectionProfiles().Where(profile =>
            profile.GetNetworkConnectivityLevel() != NetworkConnectivityLevel.None));
        foreach (var profile in profiles)
        {
            try { return NetworkOperatorTetheringManager.CreateFromConnectionProfile(profile); }
            catch (Exception error) when (error is COMException or ArgumentException or UnauthorizedAccessException) { }
        }
        throw new InvalidOperationException("Windows needs this PC on a network (Wi-Fi or Ethernet, internet not required) to start the direct link.");
    }

    public async ValueTask DisposeAsync()
    {
        if (_publisher is not null)
        {
            try { _publisher.Stop(); } catch (Exception error) when (error is COMException or InvalidOperationException) { }
            _publisher = null;
            _listener = null;
        }
        if (_manager is null) return;
        try
        {
            if (_started && !_wasOn)
                await _manager.StopTetheringAsync().AsTask().ConfigureAwait(false);
        }
        catch { }
        await RestoreConfigAsync().ConfigureAwait(false);
        _manager = null;
        _started = false;
    }

    private async Task RestoreConfigAsync()
    {
        if (_manager is null || _original is null) return;
        try
        {
            await _manager.ConfigureAccessPointAsync(_original).AsTask().ConfigureAwait(false);
            DeleteOriginal();
        }
        catch { }
        _original = null;
    }

    /// <summary>
    /// At startup: switches off a FastShare link left running by a crash and puts the user's own
    /// hotspot name and password back. Leaves a hotspot the user turned on alone.
    /// </summary>
    public static async Task RecoverAsync()
    {
        try
        {
            var manager = CreateManager();
            var current = manager.GetCurrentAccessPointConfiguration();
            if (manager.TetheringOperationalState == TetheringOperationalState.On && IsOurs(current.Ssid) && manager.ClientCount == 0)
                await manager.StopTetheringAsync().AsTask().ConfigureAwait(false);
            if (LoadOriginal() is { } original && IsOurs(manager.GetCurrentAccessPointConfiguration().Ssid) &&
                manager.TetheringOperationalState != TetheringOperationalState.On)
            {
                await manager.ConfigureAccessPointAsync(new NetworkOperatorTetheringAccessPointConfiguration
                {
                    Ssid = original.Ssid, Passphrase = original.Passphrase, Band = original.Band,
                }).AsTask().ConfigureAwait(false);
                DeleteOriginal();
            }
        }
        catch (Exception error) when (error is InvalidOperationException or COMException or UnauthorizedAccessException) { }
    }

    private static bool IsOurs(string? ssid) => ssid?.Contains("FastShare-", StringComparison.Ordinal) == true;

    private static string RandomName()
    {
        var code = Convert.ToHexString(RandomNumberGenerator.GetBytes(3));
        return $"DIRECT-{code[..2]}-FastShare-{code[2..]}";
    }

    private static string OriginalPath => System.IO.Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare", "hotspot-original.json");

    private sealed record SavedHotspot(string Ssid, string Passphrase, TetheringWiFiBand Band);

    private static (string Ssid, string Passphrase, TetheringWiFiBand Band)? LoadOriginal()
    {
        try
        {
            if (!System.IO.File.Exists(OriginalPath)) return null;
            var saved = System.Text.Json.JsonSerializer.Deserialize<SavedHotspot>(
                System.Security.Cryptography.ProtectedData.Unprotect(System.IO.File.ReadAllBytes(OriginalPath), null,
                    System.Security.Cryptography.DataProtectionScope.CurrentUser));
            return saved is null ? null : (saved.Ssid, saved.Passphrase, saved.Band);
        }
        catch (Exception error) when (error is System.IO.IOException or System.Text.Json.JsonException or CryptographicException) { return null; }
    }

    // The user's hotspot password is encrypted for this Windows user, like the device identity.
    private static void SaveOriginal((string Ssid, string Passphrase, TetheringWiFiBand Band) value)
    {
        System.IO.Directory.CreateDirectory(System.IO.Path.GetDirectoryName(OriginalPath)!);
        var json = System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(new SavedHotspot(value.Ssid, value.Passphrase, value.Band));
        System.IO.File.WriteAllBytes(OriginalPath, System.Security.Cryptography.ProtectedData.Protect(json, null,
            System.Security.Cryptography.DataProtectionScope.CurrentUser));
    }

    private static void DeleteOriginal()
    {
        try { System.IO.File.Delete(OriginalPath); } catch (System.IO.IOException) { }
    }

    private static async Task<string> WaitForHostAddressAsync(CancellationToken cancellationToken)
    {
        for (var attempt = 0; attempt < 40; attempt++)
        {
            var address = FindHotspotAddress();
            if (address is not null) return address.ToString();
            await Task.Delay(250, cancellationToken).ConfigureAwait(false);
        }
        return "192.168.137.1";
    }

    /// <summary>
    /// The link's address. Windows always gives a hosted link 192.168.137.x, but names the adapter
    /// differently per Wi-Fi card (for example "Killer Wi-Fi 7 … #2"), so the address is what's matched.
    /// </summary>
    internal static IPAddress? FindHotspotAddress() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(nic => nic.OperationalStatus == OperationalStatus.Up && nic.NetworkInterfaceType == NetworkInterfaceType.Wireless80211)
        .SelectMany(nic => nic.GetIPProperties().UnicastAddresses)
        .Select(unicast => unicast.Address)
        .FirstOrDefault(address => address.AddressFamily == AddressFamily.InterNetwork &&
                                   address.ToString().StartsWith("192.168.137.", StringComparison.Ordinal));

    private static string RandomPassphrase(int length)
    {
        const string alphabet = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        return string.Create(length, alphabet, (span, chars) =>
        {
            for (var i = 0; i < span.Length; i++) span[i] = chars[RandomNumberGenerator.GetInt32(chars.Length)];
        });
    }
}

/// <summary>Builds the QR/deep-link payload that tells the phone how to join and whom to trust.</summary>
public static class TurboOffer
{
    public const string ModeReceive = "recv"; // PC receives files from the phone
    public const string ModeSend = "send";    // PC sends files to the phone

    public static string BuildUri(string mode, TurboLink link, int port, string sessionId, string fingerprint, string pcName)
    {
        static string E(string value) => Uri.EscapeDataString(value);
        return $"fastshare://turbo?v=2&mode={mode}&ssid={E(link.Ssid)}&psk={E(link.Passphrase)}" +
               $"&host={E(link.HostAddress)}&port={port}&sid={sessionId}&fp={fingerprint}&name={E(pcName)}";
    }
}
