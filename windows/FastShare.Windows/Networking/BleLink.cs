using System.Runtime.InteropServices;
using System.Runtime.InteropServices.WindowsRuntime;
using System.Security.Cryptography;
using System.Text;
using Windows.Devices.Bluetooth.Advertisement;

namespace FastShare.Windows.Networking;

/// <summary>
/// Values both paired devices derive from the secret they agreed while pairing. Nothing here is
/// sent in the clear: Bluetooth carries only a short code that changes every five minutes, and
/// the direct-link network name and password are never transmitted at all. The Android app
/// computes the same values.
/// </summary>
public static class LinkKeys
{
    public const byte RequestLink = 1;  // phone → PC: open the link, I'm sending
    public const byte OfferLink = 2;    // PC → phone: link is open, come and receive

    public static string Secret(string initiatorFingerprint, string responderFingerprint, string initiatorNonce, string responderNonce) =>
        Hex(SHA256.HashData(Encoding.UTF8.GetBytes(
            $"fastshare-link-v1|{initiatorFingerprint}|{responderFingerprint}|{initiatorNonce}|{responderNonce}")));

    /// <summary>A Wi-Fi Direct name ("DIRECT-" plus two characters), so the phone can join with no prompt.</summary>
    public static string Ssid(string secret)
    {
        var code = Mac(secret, "ssid")[..6].ToUpperInvariant();
        return $"DIRECT-{code[..2]}-FastShare-{code[2..]}";
    }

    public static string Passphrase(string secret) => Mac(secret, "psk")[..24];

    public static string SessionId(string secret) => Mac(secret, "sid")[..32];

    public static long Window(DateTimeOffset time) => time.ToUnixTimeSeconds() / 300;

    public static byte[] Token(string secret, byte type, long window) =>
        HMACSHA256.HashData(Convert.FromHexString(secret), Encoding.UTF8.GetBytes($"fs-ble-v1|{type}|{window}"))[..8];

    /// <summary>Bluetooth payload: "FS", version, type, then the 8-byte code.</summary>
    public static byte[] Payload(string secret, byte type, DateTimeOffset now) =>
        [0x46, 0x53, 0x01, type, .. Token(secret, type, Window(now))];

    /// <summary>The paired device whose code this is, allowing for clocks a few minutes apart.</summary>
    public static TrustedDevice? Match(byte[] payload, byte type, IEnumerable<TrustedDevice> devices, DateTimeOffset now)
    {
        if (payload.Length != 12 || payload[0] != 0x46 || payload[1] != 0x53 || payload[2] != 0x01 || payload[3] != type) return null;
        var token = payload.AsSpan(4, 8);
        var window = Window(now);
        foreach (var device in devices)
        {
            if (device.LinkSecret is not { Length: 64 } secret) continue;
            for (var offset = -1; offset <= 1; offset++)
                if (CryptographicOperations.FixedTimeEquals(token, Token(secret, type, window + offset))) return device;
        }
        return null;
    }

    private static string Mac(string secret, string label) =>
        Hex(HMACSHA256.HashData(Convert.FromHexString(secret), Encoding.UTF8.GetBytes("fastshare-link-v1|" + label)));

    private static string Hex(byte[] bytes) => Convert.ToHexString(bytes).ToLowerInvariant();
}

/// <summary>
/// Finds paired devices over Bluetooth when there's no shared Wi-Fi. Listening is passive and
/// filtered by the radio, so it costs almost nothing; this PC only transmits while a link is starting.
/// </summary>
public sealed class BleLinkService : IDisposable
{
    private const ushort CompanyId = 0xFFFF;
    private readonly TrustStore _trust;
    private BluetoothLEAdvertisementWatcher? _watcher;
    private readonly Dictionary<string, DateTime> _recent = new(StringComparer.Ordinal);

    public BleLinkService(TrustStore trust) => _trust = trust;

    /// <summary>A paired phone asks this PC to open the direct link so it can send.</summary>
    public event Action<TrustedDevice>? LinkRequested;

    public bool IsListening => _watcher?.Status == BluetoothLEAdvertisementWatcherStatus.Started;

    public void StartListening()
    {
        if (_watcher is not null) return;
        var watcher = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Passive };
        var filter = new BluetoothLEManufacturerData { CompanyId = CompanyId, Data = new byte[] { 0x46, 0x53 }.AsBuffer() };
        watcher.AdvertisementFilter.Advertisement.ManufacturerData.Add(filter);
        watcher.Received += OnReceived;
        try
        {
            watcher.Start();
            _watcher = watcher;
        }
        catch (Exception error) when (error is COMException or UnauthorizedAccessException or InvalidOperationException)
        {
            // No Bluetooth adapter, or it's switched off. Same-Wi-Fi sharing still works.
        }
    }

    public void StopListening()
    {
        if (_watcher is null) return;
        _watcher.Received -= OnReceived;
        try { _watcher.Stop(); } catch (Exception error) when (error is COMException or InvalidOperationException) { }
        _watcher = null;
    }

    /// <summary>Tells one paired phone that the link is open, for as long as <paramref name="duration"/>.</summary>
    public static async Task AdvertiseAsync(string secret, byte type, TimeSpan duration, CancellationToken cancellationToken)
    {
        var publisher = new BluetoothLEAdvertisementPublisher();
        publisher.Advertisement.ManufacturerData.Add(new BluetoothLEManufacturerData
        {
            CompanyId = CompanyId,
            Data = LinkKeys.Payload(secret, type, DateTimeOffset.UtcNow).AsBuffer(),
        });
        try
        {
            publisher.Start();
            await Task.Delay(duration, cancellationToken).ConfigureAwait(false);
        }
        catch (OperationCanceledException) { }
        finally
        {
            try { publisher.Stop(); } catch (Exception error) when (error is COMException or InvalidOperationException) { }
        }
    }

    private void OnReceived(BluetoothLEAdvertisementWatcher sender, BluetoothLEAdvertisementReceivedEventArgs args)
    {
        foreach (var data in args.Advertisement.ManufacturerData)
        {
            if (data.CompanyId != CompanyId) continue;
            var device = LinkKeys.Match(data.Data.ToArray(), LinkKeys.RequestLink, _trust.All, DateTimeOffset.UtcNow);
            if (device is null) continue;
            // The phone repeats its request many times a second; act on it once.
            lock (_recent)
            {
                if (_recent.TryGetValue(device.Fingerprint, out var last) && DateTime.UtcNow - last < TimeSpan.FromSeconds(60)) return;
                _recent[device.Fingerprint] = DateTime.UtcNow;
            }
            LinkRequested?.Invoke(device);
            return;
        }
    }

    public void Dispose() => StopListening();
}
