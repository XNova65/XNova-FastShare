using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text.Json;

namespace FastShare.Windows.Networking;

public sealed record NearbyPeer(string DeviceId, string DisplayName, string Address, int Port,
    string SessionId, string CertificateFingerprint, string? Platform = null, string? AvatarTag = null)
{
    /// <summary>A phone (Android says so in its announcement); anything else is shown as a computer.</summary>
    public bool IsPhone => Platform is null or "android";

    /// <summary>Just the name: lists and screen readers turn a device into text, and a record lists every field.</summary>
    public override string ToString() => DisplayName;
}

/// <summary>
/// Finds nearby devices with almost no background traffic. A device announces itself rarely, and
/// answers at once when another device asks. Beacons carry no secret: every connection still
/// checks the device's certificate.
/// </summary>
public sealed class LanDiscoveryService : IAsyncDisposable
{
    public const int DiscoveryPort = 39772;
    private static readonly JsonSerializerOptions JsonOptions = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };
    private readonly SemaphoreSlim _announceNow = new(0);
    private CancellationTokenSource? _advertising;
    private Task? _advertiseTask;
    private CancellationTokenSource? _listening;
    private Task? _listenTask;
    private string _localDeviceId = "";
    private long _lastAnswerTick;
    private TimeSpan _interval = TimeSpan.FromMilliseconds(900);

    /// <summary>Raised for each beacon from another device, on a background thread.</summary>
    public event Action<NearbyPeer>? PeerSeen;

    /// <summary>How often to announce with nobody asking. Longer uses less power.</summary>
    public TimeSpan AdvertiseInterval
    {
        get => _interval;
        set
        {
            var sooner = value < _interval;
            _interval = value;
            if (sooner) AnnounceNow();
        }
    }

    public void AnnounceNow()
    {
        if (_announceNow.CurrentCount == 0) _announceNow.Release();
    }

    public void StartAdvertising(ReceiverSession session, string? avatarTag = null)
    {
        if (_advertising is not null) throw new InvalidOperationException("Discovery is already advertising");
        _localDeviceId = session.DeviceId;
        _advertisedFingerprint = session.CertificateFingerprint;
        _advertising = new CancellationTokenSource();
        var token = _advertising.Token;
        _advertiseTask = Task.Run(async () =>
        {
            using var udp = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
            while (!token.IsCancellationRequested)
            {
                foreach (var endpoint in BroadcastEndpoints())
                {
                    var beacon = new BeaconMessage("advertise", 1, session.DeviceId, session.DisplayName,
                        endpoint.LocalAddress.ToString(), session.SessionId, session.Port, session.CertificateFingerprint, "windows", avatarTag);
                    var payload = JsonSerializer.SerializeToUtf8Bytes(beacon, JsonOptions);
                    try { await udp.SendAsync(payload, new IPEndPoint(endpoint.BroadcastAddress, DiscoveryPort), token).ConfigureAwait(false); }
                    catch (OperationCanceledException) when (token.IsCancellationRequested) { return; }
                    catch (SocketException) { }
                }
                try { await _announceNow.WaitAsync(_interval, token).ConfigureAwait(false); }
                catch (OperationCanceledException) { break; }
            }
        }, token);
    }

    /// <summary>Keeps one idle socket open. It uses no CPU until a packet arrives.</summary>
    public void StartListening()
    {
        if (_listening is not null) return;
        _listening = new CancellationTokenSource();
        var token = _listening.Token;
        _listenTask = Task.Run(async () =>
        {
            using var udp = OpenSharedSocket();
            while (!token.IsCancellationRequested)
            {
                UdpReceiveResult result;
                try { result = await udp.ReceiveAsync(token).ConfigureAwait(false); }
                catch (OperationCanceledException) { break; }
                catch (SocketException) { continue; }
                if (IsQuery(result.Buffer))
                {
                    // At most one answer a second, however many queries arrive.
                    var now = Environment.TickCount64;
                    if (now - Interlocked.Read(ref _lastAnswerTick) >= 1000)
                    {
                        Interlocked.Exchange(ref _lastAnswerTick, now);
                        AnnounceNow();
                    }
                    continue;
                }
                var peer = Parse(result.Buffer, _localDeviceId);
                if (peer is not null) PeerSeen?.Invoke(peer);
            }
        }, token);
    }

    /// <summary>Asks every device on the network to announce itself now.</summary>
    public static async Task SendQueryAsync(CancellationToken cancellationToken = default)
    {
        using var udp = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
        var payload = JsonSerializer.SerializeToUtf8Bytes(new { type = "query", protocolVersion = 1 });
        foreach (var endpoint in BroadcastEndpoints())
        {
            try { await udp.SendAsync(payload, new IPEndPoint(endpoint.BroadcastAddress, DiscoveryPort), cancellationToken).ConfigureAwait(false); }
            catch (SocketException) { }
        }
    }

    public async Task<IReadOnlyList<NearbyPeer>> FindReceiversAsync(TimeSpan duration, string localDeviceId,
        CancellationToken cancellationToken = default)
    {
        using var udp = OpenSharedSocket();
        await SendQueryAsync(cancellationToken).ConfigureAwait(false);
        var peers = new Dictionary<string, NearbyPeer>(StringComparer.OrdinalIgnoreCase);
        var end = DateTimeOffset.UtcNow + duration;
        while (DateTimeOffset.UtcNow < end)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var remaining = end - DateTimeOffset.UtcNow;
            using var wait = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            wait.CancelAfter(remaining);
            UdpReceiveResult result;
            try { result = await udp.ReceiveAsync(wait.Token).ConfigureAwait(false); }
            catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { break; }
            var peer = Parse(result.Buffer, localDeviceId);
            if (peer is not null) peers[peer.DeviceId] = peer;
        }
        return peers.Values.OrderBy(peer => peer.DisplayName, StringComparer.CurrentCultureIgnoreCase).ToArray();
    }

    private string? _advertisedFingerprint;

    /// <summary>
    /// Tells nearby phones this PC is leaving (the app is quitting or stops receiving), so they take it off
    /// their list at once instead of after it stops answering.
    /// </summary>
    private async Task SayGoodbyeAsync()
    {
        if (_advertisedFingerprint is not { } fingerprint || _localDeviceId is not { } deviceId) return;
        var payload = JsonSerializer.SerializeToUtf8Bytes(new GoodbyeMessage("goodbye", 1, deviceId, fingerprint), JsonOptions);
        try
        {
            using var udp = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
            for (var round = 0; round < 2; round++)
            {
                foreach (var endpoint in BroadcastEndpoints())
                {
                    try { await udp.SendAsync(payload, new IPEndPoint(endpoint.BroadcastAddress, DiscoveryPort)).ConfigureAwait(false); }
                    catch (SocketException) { }
                }
                await Task.Delay(60).ConfigureAwait(false);
            }
        }
        catch (SocketException) { }
    }

    public async ValueTask DisposeAsync()
    {
        if (_advertising is not null) await SayGoodbyeAsync().ConfigureAwait(false);
        foreach (var (source, task) in new[] { (_advertising, _advertiseTask), (_listening, _listenTask) })
        {
            if (source is null) continue;
            await source.CancelAsync().ConfigureAwait(false);
            if (task is not null)
            {
                try { await task.ConfigureAwait(false); }
                catch (OperationCanceledException) { }
            }
            source.Dispose();
        }
        _advertising = null;
        _advertiseTask = null;
        _listening = null;
        _listenTask = null;
    }

    internal static NearbyPeer? Parse(byte[] buffer, string localDeviceId)
    {
        BeaconMessage? beacon;
        try { beacon = JsonSerializer.Deserialize<BeaconMessage>(buffer, JsonOptions); }
        catch (JsonException) { return null; }
        if (beacon is null || beacon.Type != "advertise" || beacon.ProtocolVersion != 1 ||
            beacon.DeviceId == localDeviceId || !Guid.TryParseExact(beacon.DeviceId, "N", out _) ||
            !Guid.TryParseExact(beacon.SessionId, "N", out _) || beacon.Port is < 1 or > 65535 ||
            beacon.CertificateFingerprint is not { Length: 64 } ||
            beacon.CertificateFingerprint.Any(character => !Uri.IsHexDigit(character))) return null;
        if (!IPAddress.TryParse(beacon.Address, out var advertisedAddress) ||
            advertisedAddress.AddressFamily != AddressFamily.InterNetwork || IPAddress.IsLoopback(advertisedAddress)) return null;
        return new NearbyPeer(beacon.DeviceId.ToLowerInvariant(),
            string.IsNullOrWhiteSpace(beacon.DisplayName) ? "Android device" : beacon.DisplayName[..Math.Min(80, beacon.DisplayName.Length)],
            advertisedAddress.ToString(), beacon.Port, beacon.SessionId.ToLowerInvariant(),
            beacon.CertificateFingerprint.ToLowerInvariant(), beacon.Platform is { Length: <= 16 } platform ? platform.ToLowerInvariant() : null,
            beacon.Avatar is { Length: 12 } tag && tag.All(Uri.IsHexDigit) ? tag.ToLowerInvariant() : null);
    }

    private static bool IsQuery(byte[] buffer)
    {
        try
        {
            using var document = JsonDocument.Parse(buffer);
            return document.RootElement.TryGetProperty("type", out var type) && type.ValueKind == JsonValueKind.String &&
                   type.GetString() == "query";
        }
        catch (JsonException) { return false; }
    }

    private static UdpClient OpenSharedSocket()
    {
        var udp = new UdpClient(AddressFamily.InterNetwork);
        udp.Client.ExclusiveAddressUse = false;
        udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        udp.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryPort));
        return udp;
    }

    internal sealed record LanInterfaceCandidate(NetworkInterfaceType Type, IPAddress LocalAddress,
        IPAddress Ipv4Mask, bool HasGateway);

    internal sealed record BroadcastEndpoint(IPAddress BroadcastAddress, IPAddress LocalAddress);

    internal static IReadOnlyList<BroadcastEndpoint> SelectBroadcastEndpoints(IEnumerable<LanInterfaceCandidate> candidates)
    {
        var eligible = candidates
            .Where(item => item.HasGateway &&
                           (item.Type is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet) &&
                           item.LocalAddress.AddressFamily == AddressFamily.InterNetwork &&
                           item.Ipv4Mask.AddressFamily == AddressFamily.InterNetwork &&
                           !IPAddress.IsLoopback(item.LocalAddress) &&
                           !item.LocalAddress.ToString().StartsWith("169.254.", StringComparison.Ordinal))
            .ToArray();
        // Every Wi-Fi and cable network gets its own beacon, so phones on either one find this PC. Two
        // interfaces on the same subnet would show phones this PC at two addresses; keep the Wi-Fi one.
        var endpoints = new List<BroadcastEndpoint>();
        foreach (var item in eligible.OrderBy(item => item.Type == NetworkInterfaceType.Wireless80211 ? 0 : 1))
        {
            var address = item.LocalAddress.GetAddressBytes();
            var mask = item.Ipv4Mask.GetAddressBytes();
            var broadcast = new IPAddress(address.Zip(mask, (ip, subnet) => (byte)(ip | ~subnet)).ToArray());
            if (endpoints.Any(existing => existing.BroadcastAddress.Equals(broadcast))) continue;
            endpoints.Add(new BroadcastEndpoint(broadcast, item.LocalAddress));
        }
        return endpoints;
    }

    private static IReadOnlyList<BroadcastEndpoint> BroadcastEndpoints() => SelectBroadcastEndpoints(
        NetworkInterface.GetAllNetworkInterfaces()
            .Where(network => network.OperationalStatus == OperationalStatus.Up)
            .SelectMany(network => network.GetIPProperties().UnicastAddresses
                .Where(address => address.IPv4Mask is not null)
                .Select(address => new LanInterfaceCandidate(
                    network.NetworkInterfaceType,
                    address.Address,
                    address.IPv4Mask!,
                    network.GetIPProperties().GatewayAddresses.Count > 0))));

    private sealed record GoodbyeMessage(string Type, int ProtocolVersion, string DeviceId, string CertificateFingerprint);

    private sealed record BeaconMessage(string Type, int ProtocolVersion, string DeviceId,
        string DisplayName, string Address, string SessionId, int Port, string CertificateFingerprint, string? Platform = null, string? Avatar = null);
}
