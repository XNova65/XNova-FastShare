using System.IO;
using System.Text.Json;

namespace FastShare.Windows.Networking;

public sealed record TrustedDevice(string Fingerprint, string Name, DateTimeOffset PairedAt,
    string? Address = null, int Port = LanTransferServer.DefaultPort, string? LinkSecret = null)
{
    public string DeviceId => Fingerprint[..32];

    /// <summary>
    /// Just the name. Lists and screen readers turn a device into text, and a record's default text lists every field,
    /// including the link secret and the address.
    /// </summary>
    public override string ToString() => Name;
}

/// <summary>The devices the user has paired. Files from these are accepted without asking.</summary>
public sealed class TrustStore
{
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };
    private readonly object _gate = new();
    private readonly string? _path;
    private readonly Dictionary<string, TrustedDevice> _devices = new(StringComparer.Ordinal);

    public TrustStore(string? path = null)
    {
        _path = path;
        if (path is null || !File.Exists(path)) return;
        try
        {
            var saved = JsonSerializer.Deserialize<List<TrustedDevice>>(File.ReadAllText(path), JsonOptions) ?? [];
            foreach (var device in saved.Where(item => IsFingerprint(item.Fingerprint)))
                _devices[device.Fingerprint] = device with { LinkSecret = Reveal(device.LinkSecret) };
        }
        catch (JsonException error)
        {
            // Keep the damaged file instead of saving an empty list over it.
            Background.AppLog.Error("Paired devices file is damaged; keeping a copy", error);
            try { File.Copy(path, path + $".damaged-{DateTime.Now:yyyyMMddHHmmss}", overwrite: false); } catch (IOException) { }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            // Locked or unreadable right now (for example by antivirus): start without crashing, leaving the file alone.
            Background.AppLog.Error("Couldn't read paired devices; they are unavailable until restart", error);
        }
    }

    public event Action? Changed;

    public IReadOnlyList<TrustedDevice> All
    {
        get { lock (_gate) return _devices.Values.OrderBy(item => item.Name, StringComparer.CurrentCultureIgnoreCase).ToArray(); }
    }

    public bool IsTrusted(string? fingerprint)
    {
        if (fingerprint is null) return false;
        lock (_gate) return _devices.ContainsKey(fingerprint);
    }

    public TrustedDevice? Get(string? fingerprint)
    {
        if (fingerprint is null) return null;
        lock (_gate) return _devices.GetValueOrDefault(fingerprint);
    }

    public void Add(string fingerprint, string name, string? address, int port, string? linkSecret = null)
    {
        if (!IsFingerprint(fingerprint)) throw new ArgumentException("Invalid device fingerprint", nameof(fingerprint));
        Update(() => _devices[fingerprint] = new TrustedDevice(fingerprint, name, DateTimeOffset.UtcNow, address, port, linkSecret));
    }

    public bool Remove(string fingerprint)
    {
        var removed = false;
        Update(() => removed = _devices.Remove(fingerprint));
        return removed;
    }

    /// <summary>Keeps a paired device's saved name current when the person renames it on that device.</summary>
    public void Rename(string fingerprint, string name)
    {
        lock (_gate)
        {
            if (!_devices.TryGetValue(fingerprint, out var device) || device.Name == name) return;
        }
        Update(() =>
        {
            if (_devices.TryGetValue(fingerprint, out var device)) _devices[fingerprint] = device with { Name = name };
        });
    }

    /// <summary>Remembers where a paired device was last seen, so it can be reached while asleep.</summary>
    public void UpdateAddress(string fingerprint, string address, int port)
    {
        lock (_gate)
        {
            if (!_devices.TryGetValue(fingerprint, out var device) || (device.Address == address && device.Port == port)) return;
        }
        Update(() =>
        {
            if (_devices.TryGetValue(fingerprint, out var device)) _devices[fingerprint] = device with { Address = address, Port = port };
        });
    }

    private void Update(Action change)
    {
        lock (_gate)
        {
            var before = new Dictionary<string, TrustedDevice>(_devices, StringComparer.Ordinal);
            change();
            if (_path is not null)
            {
                try
                {
                    Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
                    var temporary = _path + ".tmp";
                    // Link secrets are encrypted for this Windows user, like the device identity.
                    File.WriteAllText(temporary, JsonSerializer.Serialize(
                        _devices.Values.Select(device => device with { LinkSecret = Hide(device.LinkSecret) }).ToList(), JsonOptions));
                    File.Move(temporary, _path, overwrite: true);
                }
                catch
                {
                    // Not saved, so not kept: memory must never say something the disk will forget on restart.
                    _devices.Clear();
                    foreach (var pair in before) _devices[pair.Key] = pair.Value;
                    throw;
                }
            }
        }
        Changed?.Invoke();
    }

    private static bool IsFingerprint(string? value) => value is { Length: 64 } && value.All(Uri.IsHexDigit);

    private const string Protected = "dpapi:";

    private static string? Hide(string? secret) => secret is null ? null :
        Protected + Convert.ToBase64String(System.Security.Cryptography.ProtectedData.Protect(
            System.Text.Encoding.UTF8.GetBytes(secret), null, System.Security.Cryptography.DataProtectionScope.CurrentUser));

    private static string? Reveal(string? stored)
    {
        if (stored is null || !stored.StartsWith(Protected, StringComparison.Ordinal)) return stored;
        try
        {
            return System.Text.Encoding.UTF8.GetString(System.Security.Cryptography.ProtectedData.Unprotect(
                Convert.FromBase64String(stored[Protected.Length..]), null, System.Security.Cryptography.DataProtectionScope.CurrentUser));
        }
        catch (Exception error) when (error is System.Security.Cryptography.CryptographicException or FormatException)
        {
            Background.AppLog.Warn("A pairing's link secret couldn't be read; pair again for Bluetooth", error);
            return null;
        }
    }
}

public sealed record BlockedDevice(string Fingerprint, string Name, DateTimeOffset BlockedAt)
{
    public override string ToString() => Name;
}

/// <summary>
/// Devices the person chose "Decline and block" for. Keyed by certificate, which (unlike a name) a sender can't fake. Their
/// offers are refused without a prompt. Paired devices are never in here: they are removed from My devices first.
/// </summary>
public sealed class BlockList
{
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };
    private readonly object _gate = new();
    private readonly string? _path;
    private readonly Dictionary<string, BlockedDevice> _devices = new(StringComparer.Ordinal);

    public BlockList(string? path = null)
    {
        _path = path;
        if (path is null || !File.Exists(path)) return;
        try
        {
            var saved = JsonSerializer.Deserialize<List<BlockedDevice>>(File.ReadAllText(path), JsonOptions) ?? [];
            foreach (var device in saved.Where(item => IsFingerprint(item.Fingerprint))) _devices[device.Fingerprint] = device;
        }
        catch (Exception error) when (error is JsonException or IOException or UnauthorizedAccessException)
        {
            Background.AppLog.Error("Couldn't read blocked devices", error);
        }
    }

    public event Action? Changed;

    /// <summary>For Settings → Blocked devices, oldest first.</summary>
    public IReadOnlyList<BlockedDevice> All
    {
        get { lock (_gate) return _devices.Values.OrderBy(item => item.BlockedAt).ToArray(); }
    }

    public bool IsBlocked(string? fingerprint)
    {
        if (fingerprint is null) return false;
        lock (_gate) return _devices.ContainsKey(fingerprint);
    }

    public void Block(string fingerprint, string name)
    {
        if (!IsFingerprint(fingerprint)) return;
        var shown = string.IsNullOrWhiteSpace(name) ? "A device" : name[..Math.Min(80, name.Length)];
        Update(() => _devices[fingerprint] = new BlockedDevice(fingerprint, shown, DateTimeOffset.UtcNow));
    }

    public void Unblock(string fingerprint) => Update(() => _devices.Remove(fingerprint));

    private void Update(Action change)
    {
        lock (_gate)
        {
            change();
            if (_path is not null)
            {
                try
                {
                    Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
                    var temporary = _path + ".tmp";
                    File.WriteAllText(temporary, JsonSerializer.Serialize(_devices.Values.ToList(), JsonOptions));
                    File.Move(temporary, _path, overwrite: true);
                }
                catch (Exception error) when (error is IOException or UnauthorizedAccessException)
                {
                    // Still applies until restart; only the saved copy is behind.
                    Background.AppLog.Error("Couldn't save blocked devices", error);
                }
            }
        }
        Changed?.Invoke();
    }

    private static bool IsFingerprint(string? value) => value is { Length: 64 } && value.All(Uri.IsHexDigit);
}

/// <summary>Who may reach this device. Read on each connection, so a change applies at once.</summary>
public sealed class ReceivePolicy
{
    public volatile bool OnlyMyDevices;

    /// <summary>"Receive from anyone for a while": lets strangers send, with the setting above still on, until it closes by itself.</summary>
    public ReceiveWindow Window { get; } = new();

    /// <summary>True when a sender that is not paired is turned away without being asked.</summary>
    public bool RefusesStrangers => Window.RefusesStrangers(OnlyMyDevices);

    /// <summary>True while the user has the Add a device screen open.</summary>
    public volatile bool PairingOpen;

    public bool AllowsPairing => PairingOpen || !OnlyMyDevices;
}
