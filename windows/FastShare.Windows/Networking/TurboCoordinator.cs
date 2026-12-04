using System.IO;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json.Serialization;
using FastShare.Protocol;

namespace FastShare.Windows.Networking;

/// <summary>Phone asks the PC to open a Turbo link, over the pinned same-Wi-Fi connection.</summary>
public sealed record TurboRequestMessage(
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("sessionId")] string SessionId,
    // The phone's Wi-Fi Direct name and address, when it can take a link without leaving its Wi-Fi.
    [property: JsonPropertyName("p2pName")] string? P2pName = null,
    [property: JsonPropertyName("p2pAddress")] string? P2pAddress = null,
    // Keep the link up after the first transfer, while the phone has FastShare open.
    [property: JsonPropertyName("hold")] bool? Hold = null)
{
    /// <summary>Set by this PC, never read from the network: the certificate of a device that isn't paired but was
    /// just accepted. Its link is temporary.</summary>
    [JsonIgnore]
    public string? AcceptedStranger { get; init; }
}

/// <summary>
/// Direct links held open with phones that have FastShare on screen, so a send starts at full speed at
/// once instead of waiting 5-40 seconds for Windows to find the phone and form a new link.
/// </summary>
public static class HeldLinks
{
    private static readonly System.Collections.Concurrent.ConcurrentDictionary<string, WifiDirectLink> Links =
        new(StringComparer.OrdinalIgnoreCase);

    public static void Add(string fingerprint, WifiDirectLink link)
    {
        Links[fingerprint] = link;
        link.Disconnected += () => Remove(fingerprint, link);
    }

    public static void Remove(string fingerprint, WifiDirectLink link) =>
        ((ICollection<KeyValuePair<string, WifiDirectLink>>)Links).Remove(new(fingerprint, link));

    /// <summary>Forgets a link that is being closed, whichever phone it was for.</summary>
    public static void Forget(WifiDirectLink link)
    {
        foreach (var entry in Links) if (ReferenceEquals(entry.Value, link)) Remove(entry.Key, link);
    }

    public static WifiDirectLink? Get(string fingerprint) => Links.TryGetValue(fingerprint, out var link) ? link : null;
}

/// <summary>Carries the same details as a Turbo QR code, over a pinned TLS connection.</summary>
public sealed record TurboOfferMessage(
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("uri")] string? Uri);

/// <summary>
/// Tap-to-send without a QR code. Devices that already see each other swap Turbo details over
/// their encrypted connection, move the files over the direct link, and fall back to the
/// same-Wi-Fi path when the direct link cannot start.
/// </summary>
public static class TurboCoordinator
{
    // Longer than the phone's own 45-second join, so the PC never gives up while the phone is still joining.
    private static readonly TimeSpan PhoneJoinTimeout = TimeSpan.FromSeconds(55);
    /// <summary>
    /// Below this, Wi-Fi finishes before a direct link could even start. Measured here: a direct link takes 8-40 s to
    /// form and slows the Wi-Fi send while it forms, so it only wins above roughly 220 MB.
    /// </summary>
    public const long DirectLinkThreshold = 250L * 1024 * 1024;

    /// <summary>
    /// How long it is worth waiting for a direct link: no longer than the time it would save (about 0.04 s per MB,
    /// Wi-Fi ~20 MB/s versus a direct link ~75 MB/s), between 2 and 40 seconds.
    /// </summary>
    internal static TimeSpan LinkPatience(long totalBytes) =>
        TimeSpan.FromSeconds(Math.Clamp(totalBytes / (1024.0 * 1024.0) * 0.04, 2, 40));
    /// <summary>How long the direct link gets to form before files start over Wi-Fi instead.</summary>
    private static readonly TimeSpan HeadStart = TimeSpan.FromSeconds(14);

    /// <summary>Sends to a nearby phone over Turbo, or same-Wi-Fi if Turbo cannot start.</summary>
    public static async Task<TransferResult> SendToPhoneAsync(
        NearbyPeer peer,
        string senderName,
        IReadOnlyList<string> filePaths,
        IReadOnlyList<string> fileIds,
        IProgress<TransferProgress>? progress,
        Action<string>? status,
        CancellationToken cancellationToken,
        IReadOnlyDictionary<string, string>? folders = null,
        DeviceIdentity? identity = null,
        TrustedDevice? paired = null,
        bool useBluetooth = true,
        string linkMode = "auto")
    {
        Task<bool> Confirm(string _, CancellationToken __) => Task.FromResult(true);
        TurboReceiver? phone = null;
        string? turboProblem = null;
        var phaseClock = System.Diagnostics.Stopwatch.StartNew();
        // Set when a held link broke during this send: don't wait for another one, finish over Wi-Fi.
        var linkBroke = false;
        // The phone already holds a direct link with this PC: send over it at once, whatever the size.
        if (linkMode != "wifi" && HeldLinks.Get(peer.CertificateFingerprint) is { } stale &&
            !await ReachableOverAsync(stale, peer.Port, cancellationToken).ConfigureAwait(false))
        {
            // The phone let the link go (its app was closed a while) without Windows noticing: forget it now
            // rather than wait ~20 s for a send over it to fail.
            Background.AppLog.Info("Phase: held link is gone; asking for a fresh one");
            HeldLinks.Remove(peer.CertificateFingerprint, stale);
            await stale.DisposeAsync().ConfigureAwait(false);
        }
        if (linkMode != "wifi" && HeldLinks.Get(peer.CertificateFingerprint) is { } held)
        {
            try
            {
                status?.Invoke($"Sending to {peer.DisplayName} over the direct link…");
                var fast = await new LanTransferClient(identity).SendAsync(held.RemoteAddress.ToString(), peer.Port, peer.SessionId,
                    peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                    .ConfigureAwait(false);
                Background.AppLog.Info($"Phase: sent {fast.TotalBytes / 1_000_000} MB over the held link at {phaseClock.ElapsedMilliseconds} ms");
                return fast;
            }
            catch (Exception error) when (!cancellationToken.IsCancellationRequested && error is IOException or SocketException)
            {
                // The phone still answers over the link: the person stopped the transfer there. Respect it.
                if (await ReachableOverAsync(held, peer.Port, cancellationToken).ConfigureAwait(false))
                {
                    Background.AppLog.Info("Phase: the phone stopped the transfer");
                    throw new IOException($"{peer.DisplayName} stopped the transfer", error);
                }
                // The link broke: forget it and carry on over Wi-Fi; the phone keeps what already arrived,
                // so the send resumes where it stopped instead of starting again.
                Background.AppLog.Warn("Held link failed; finishing over Wi-Fi", error);
                HeldLinks.Remove(peer.CertificateFingerprint, held);
                linkBroke = true;
            }
        }
        if (linkBroke)
        {
            status?.Invoke($"Sending to {peer.DisplayName} over Wi-Fi…");
            return await new LanTransferClient(identity).SendAsync(peer.Address, peer.Port, peer.SessionId,
                peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                .ConfigureAwait(false);
        }
        try
        {
            await EnsureReachableAsync(peer, cancellationToken).ConfigureAwait(false);
            Background.AppLog.Info($"Phase: phone reachable at {phaseClock.ElapsedMilliseconds} ms");
        }
        catch (IOException) when (useBluetooth && identity is not null && paired?.LinkSecret is { Length: 64 })
        {
            // No shared network: a paired phone is woken over Bluetooth and joins this PC's direct link.
            return await SendOverBluetoothAsync(paired, senderName, filePaths, fileIds, progress, status, cancellationToken, folders, identity)
                .ConfigureAwait(false);
        }
        var totalBytes = filePaths.Sum(path => new FileInfo(path).Length);
        // "wifi": always the router. "direct": always the link. "auto": the link only when it pays off.
        if (linkMode == "wifi" || (linkMode != "direct" && totalBytes < DirectLinkThreshold))
        {
            status?.Invoke($"Sending to {peer.DisplayName}…");
            return await new LanTransferClient(identity).SendAsync(peer.Address, peer.Port, peer.SessionId,
                peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                .ConfigureAwait(false);
        }
        // Not paired: they say yes first, and only then is the same direct link set up as for your own devices.
        var acceptedFirst = false;
        if (paired is null && identity is not null)
        {
            status?.Invoke($"Waiting for {peer.DisplayName} to accept…");
            switch (await new LanTransferClient(identity).AskFirstAsync(peer.Address, peer.Port, peer.SessionId,
                peer.CertificateFingerprint, senderName, filePaths, fileIds, cancellationToken, folders).ConfigureAwait(false))
            {
                case LinkAnswer.Declined:
                    throw new IOException($"{peer.DisplayName} didn't accept the files.");
                case LinkAnswer.Accepted:
                    acceptedFirst = true;
                    // Lets that phone set up its link to this PC; it doesn't let it send anything unasked.
                    LinkGrants.Shared.Grant(peer.CertificateFingerprint, []);
                    break;
            }
        }
        if (paired is null && !acceptedFirst)
        {
            // A phone that can't say yes first refuses a link too: don't spend time opening one.
            status?.Invoke($"Sending to {peer.DisplayName} over Wi-Fi…");
            return await new LanTransferClient(identity).SendAsync(peer.Address, peer.Port, peer.SessionId,
                peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                .ConfigureAwait(false);
        }
        // Best: your phone holds the direct link (it may already be forming, asked for when the files were
        // picked). Wait for it rather than start a second link that would fight it.
        if (!linkBroke && (paired is not null || acceptedFirst) && identity is not null && await RequestHoldAsync(peer, identity, cancellationToken).ConfigureAwait(false))
        {
            status?.Invoke($"Linking to {peer.DisplayName}…");
            // The first link after this PC starts can take Windows ~30 s; later ones 2-8 s.
            if (await WaitForHeldLinkAsync(peer.CertificateFingerprint, LinkPatience(totalBytes), cancellationToken).ConfigureAwait(false) is { } link)
            {
                try
                {
                    status?.Invoke($"Sending to {peer.DisplayName} over the direct link…");
                    var fast = await new LanTransferClient(identity).SendAsync(link.RemoteAddress.ToString(), peer.Port, peer.SessionId,
                        peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                        .ConfigureAwait(false);
                    Background.AppLog.Info($"Phase: sent {fast.TotalBytes / 1_000_000} MB over the held link at {phaseClock.ElapsedMilliseconds} ms");
                    return fast;
                }
                catch (Exception error) when (!cancellationToken.IsCancellationRequested && error is IOException or SocketException)
                {
                    Background.AppLog.Warn("Held link failed; sending over Wi-Fi", error);
                    HeldLinks.Remove(peer.CertificateFingerprint, link);
                }
            }
            // The link didn't form: Wi-Fi, rather than yet another link attempt.
            status?.Invoke($"Sending to {peer.DisplayName} over Wi-Fi…");
            return await new LanTransferClient(identity).SendAsync(peer.Address, peer.Port, peer.SessionId,
                peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                .ConfigureAwait(false);
        }
        // Older phone app without held links: Wi-Fi Direct per transfer. Only for your own phone.
        if (paired is not null && identity is not null)
        {
            var (result, offered) = await TrySendOverWifiDirectAsync(peer, senderName, filePaths, fileIds, progress, status,
                cancellationToken, folders, identity).ConfigureAwait(false);
            if (result is not null) return result;
            if (offered)
            {
                // The phone tried and couldn't: Wi-Fi now, rather than another link attempt it would refuse.
                status?.Invoke($"Sending to {peer.DisplayName} over Wi-Fi…");
                return await new LanTransferClient(identity).SendAsync(peer.Address, peer.Port, peer.SessionId,
                    peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                    .ConfigureAwait(false);
            }
        }
        var hotspot = new TurboHotspot();
        var rendezvous = new TurboRendezvous();
        try
        {
            status?.Invoke("Opening a direct link…");
            var link = paired?.LinkSecret is { } secret
                ? await hotspot.StartAsync(cancellationToken, LinkKeys.Ssid(secret), LinkKeys.Passphrase(secret)).ConfigureAwait(false)
                : await hotspot.StartAsync(cancellationToken).ConfigureAwait(false);
            rendezvous.Start();
            var uri = TurboOffer.BuildUri(TurboOffer.ModeSend, link, TurboRendezvous.Port,
                rendezvous.SessionId, rendezvous.Fingerprint, senderName);
            await OfferToPhoneAsync(peer, uri, identity, cancellationToken).ConfigureAwait(false);
            status?.Invoke($"Linking to {peer.DisplayName}…");
            using var joinWindow = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            joinWindow.CancelAfter(PhoneJoinTimeout);
            phone = await rendezvous.WaitForPhoneAsync(joinWindow.Token).ConfigureAwait(false);
            // Only the phone this PC is talking to may receive: a stranger on the link is ignored.
            if (!string.Equals(phone.Fingerprint, peer.CertificateFingerprint, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("A different device answered on the direct link");
        }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested &&
            error is OperationCanceledException or IOException or SocketException or AuthenticationException
                or InvalidOperationException or InvalidDataException or ArgumentException
                or System.Runtime.InteropServices.COMException or UnauthorizedAccessException)
        {
            phone = null;
            turboProblem = error.Message;
            Background.AppLog.Warn("Direct link to phone unavailable", error);
        }

        try
        {
            if (phone is not null)
            {
                status?.Invoke($"Sending to {peer.DisplayName} over the direct link…");
                return await new LanTransferClient(identity).SendAsync(phone.Address, phone.Port, phone.ReceiverSessionId,
                    phone.Fingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
                    .ConfigureAwait(false);
            }
        }
        finally
        {
            if (phone is not null)
            {
                await rendezvous.DisposeAsync().ConfigureAwait(false);
                await hotspot.DisposeAsync().ConfigureAwait(false);
            }
        }

        // Close the link before the Wi-Fi send, so both don't share the radio and slow each other down.
        await rendezvous.DisposeAsync().ConfigureAwait(false);
        await hotspot.DisposeAsync().ConfigureAwait(false);
        status?.Invoke($"Sending to {peer.DisplayName} over Wi-Fi…");
        return await new LanTransferClient(identity).SendAsync(peer.Address, peer.Port, peer.SessionId,
            peer.CertificateFingerprint, senderName, filePaths, fileIds, Confirm, progress, cancellationToken, folders)
            .ConfigureAwait(false);
    }

    /// <summary>
    /// Sends to your own phone without waiting for a link: the files start over Wi-Fi straight away while a
    /// Wi-Fi Direct link forms alongside, and the rest moves onto the link (resuming where Wi-Fi stopped) as
    /// soon as it is up. Returns no result only when the phone couldn't take Wi-Fi Direct at all.
    /// </summary>
    private static async Task<(TransferResult? Result, bool Offered)> TrySendOverWifiDirectAsync(
        NearbyPeer peer, string senderName, IReadOnlyList<string> filePaths, IReadOnlyList<string> fileIds,
        IProgress<TransferProgress>? progress, Action<string>? status, CancellationToken cancellationToken,
        IReadOnlyDictionary<string, string>? folders, DeviceIdentity identity)
    {
        var phaseClock = System.Diagnostics.Stopwatch.StartNew();
        TurboRequestMessage ack;
        try
        {
            status?.Invoke("Opening a direct link…");
            var marker = new TurboLink(WifiDirectLink.Marker, WifiDirectLink.MarkerPassphrase, "0.0.0.0", "Wi-Fi Direct");
            var uri = TurboOffer.BuildUri(TurboOffer.ModeSend, marker, peer.Port, peer.SessionId, peer.CertificateFingerprint, senderName);
            ack = await OfferToPhoneAsync(peer, uri, identity, cancellationToken).ConfigureAwait(false);
            Background.AppLog.Info($"Phase: phone agreed to Wi-Fi Direct in {phaseClock.ElapsedMilliseconds} ms");
            if (ack.P2pName is null && ack.P2pAddress is null) throw new InvalidDataException("The phone can't use Wi-Fi Direct");
        }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested &&
            error is OperationCanceledException or IOException or SocketException or AuthenticationException
                or InvalidOperationException or InvalidDataException or ArgumentException)
        {
            Background.AppLog.Warn("Wi-Fi Direct offer to phone failed", error);
            return (null, false);
        }

        // The link usually forms in 2-8 seconds and is about four times faster than Wi-Fi, so it gets a head
        // start. Only if it's slower than that do files start over Wi-Fi, moving onto the link once it's up.
        // (Starting both at once doesn't work: with Wi-Fi busy, Windows often can't find the phone at all.)
        status?.Invoke($"Linking to {peer.DisplayName}…");
        var linking = LinkToPhoneAsync(ack, peer, phaseClock, cancellationToken);
        if (await Task.WhenAny(linking, Task.Delay(HeadStart, cancellationToken)).ConfigureAwait(false) == linking &&
            await linking.ConfigureAwait(false) is { } early)
        {
            await using (early)
            {
                status?.Invoke($"Sending to {peer.DisplayName} over the direct link…");
                var direct = await SendWithRetryAsync(() => new LanTransferClient(identity).SendAsync(early.RemoteAddress.ToString(), peer.Port,
                    peer.SessionId, peer.CertificateFingerprint, senderName, filePaths, fileIds, (_, _) => Task.FromResult(true), progress,
                    cancellationToken, folders), cancellationToken).ConfigureAwait(false);
                Background.AppLog.Info($"Phase: sent {direct.TotalBytes / 1_000_000} MB over the link at {phaseClock.ElapsedMilliseconds} ms");
                return (direct, true);
            }
        }
        status?.Invoke($"Sending to {peer.DisplayName}…");
        var wifi = new LanTransferClient(identity);
        // A small remainder finishes faster over Wi-Fi than a switch would take.
        _ = linking.ContinueWith(task =>
        {
            if (task.IsCompletedSuccessfully && task.Result is not null && wifi.RemainingBytes > 64L * 1024 * 1024) wifi.RequestHandOff();
        }, TaskScheduler.Default);
        try
        {
            var overWifi = await wifi.SendAsync(peer.Address, peer.Port, peer.SessionId, peer.CertificateFingerprint, senderName,
                filePaths, fileIds, (_, _) => Task.FromResult(true), progress, cancellationToken, folders).ConfigureAwait(false);
            Background.AppLog.Info($"Phase: finished over Wi-Fi at {phaseClock.ElapsedMilliseconds} ms");
            // The link isn't needed any more; close it whenever it forms, so the phone stops waiting.
            _ = linking.ContinueWith(async task => { if (task.IsCompletedSuccessfully && task.Result is { } unused) await unused.DisposeAsync(); },
                TaskScheduler.Default);
            return (overWifi, true);
        }
        catch (TransferMovedException moved)
        {
            Background.AppLog.Info($"Phase: moved to the direct link after {moved.SentBytes / 1_000_000} MB at {phaseClock.ElapsedMilliseconds} ms");
            await using var link = (await linking.ConfigureAwait(false))!;
            status?.Invoke($"Sending to {peer.DisplayName} over the direct link…");
            var result = await SendWithRetryAsync(() => new LanTransferClient(identity).SendAsync(link.RemoteAddress.ToString(), peer.Port,
                peer.SessionId, peer.CertificateFingerprint, senderName, filePaths, fileIds, (_, _) => Task.FromResult(true), progress,
                cancellationToken, folders), cancellationToken).ConfigureAwait(false);
            Background.AppLog.Info($"Phase: sent {result.TotalBytes / 1_000_000} MB at {phaseClock.ElapsedMilliseconds} ms");
            return (result, true);
        }
    }

    /// <summary>The phone may still be closing the Wi-Fi side for a moment; one quick retry covers it.</summary>
    private static async Task<TransferResult> SendWithRetryAsync(Func<Task<TransferResult>> send, CancellationToken cancellationToken)
    {
        try { return await send().ConfigureAwait(false); }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested && error is IOException or SocketException or InvalidDataException)
        {
            Background.AppLog.Warn("Direct-link send failed once; retrying", error);
            await Task.Delay(500, cancellationToken).ConfigureAwait(false);
            return await send().ConfigureAwait(false);
        }
    }

    /// <summary>Forms the Wi-Fi Direct link and waits for the phone to listen on it; null if it can't.</summary>
    private static async Task<WifiDirectLink?> LinkToPhoneAsync(TurboRequestMessage ack, NearbyPeer peer,
        System.Diagnostics.Stopwatch phaseClock, CancellationToken cancellationToken)
    {
        WifiDirectLink? link = null;
        try
        {
            link = await WifiDirectLink.ConnectAsync(ack.P2pName, ack.P2pAddress, peer.DisplayName, cancellationToken).ConfigureAwait(false);
            await link.WaitForListenerAsync(peer.Port, cancellationToken).ConfigureAwait(false);
            Background.AppLog.Info($"Phase: phone listening on the link at {phaseClock.ElapsedMilliseconds} ms");
            return link;
        }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested &&
            error is OperationCanceledException or IOException or SocketException or InvalidOperationException
                or ArgumentException or System.Runtime.InteropServices.COMException or UnauthorizedAccessException)
        {
            Background.AppLog.Warn("Wi-Fi Direct link to phone unavailable; staying on Wi-Fi", error);
            if (link is not null) await link.DisposeAsync().ConfigureAwait(false);
            return null;
        }
    }

    /// <summary>
    /// Sends to a paired phone with no shared Wi-Fi. This PC opens the direct link with the pair's own
    /// network name and password, then tells the phone over Bluetooth. The phone joins, reports where
    /// it's listening, and the files go over the encrypted link.
    /// </summary>
    public static async Task<TransferResult> SendOverBluetoothAsync(
        TrustedDevice paired, string senderName, IReadOnlyList<string> filePaths, IReadOnlyList<string> fileIds,
        IProgress<TransferProgress>? progress, Action<string>? status, CancellationToken cancellationToken,
        IReadOnlyDictionary<string, string>? folders, DeviceIdentity identity)
    {
        var secret = paired.LinkSecret!;
        await using var hotspot = new TurboHotspot();
        await using var rendezvous = new TurboRendezvous(identity, LinkKeys.SessionId(secret));
        status?.Invoke($"No shared Wi-Fi. Reaching {paired.Name} over Bluetooth…");
        await hotspot.StartAsync(cancellationToken, LinkKeys.Ssid(secret), LinkKeys.Passphrase(secret)).ConfigureAwait(false);
        rendezvous.Start();
        using var calling = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        var advertising = BleLinkService.AdvertiseAsync(secret, LinkKeys.OfferLink, TimeSpan.FromSeconds(60), calling.Token);
        TurboReceiver phone;
        try
        {
            using var joinWindow = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            // A phone that hears the call joins within about 15 seconds; don't keep the user waiting much longer.
            joinWindow.CancelAfter(TimeSpan.FromSeconds(35));
            phone = await rendezvous.WaitForPhoneAsync(joinWindow.Token).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            throw new IOException($"Couldn't reach {paired.Name}. Open FastShare on it, or turn on Receive in the background, and check Wi-Fi or Bluetooth is on.");
        }
        finally
        {
            await calling.CancelAsync().ConfigureAwait(false);
            await advertising.ConfigureAwait(false);
        }
        status?.Invoke($"Sending to {phone.Name} over the direct link…");
        return await new LanTransferClient(identity).SendAsync(phone.Address, phone.Port, phone.ReceiverSessionId,
            phone.Fingerprint, senderName, filePaths, fileIds, (_, _) => Task.FromResult(true), progress, cancellationToken, folders)
            .ConfigureAwait(false);
    }

    /// <summary>A sleeping phone wakes for this connection. If nothing answers, no hotspot is started for nothing.</summary>
    private static async Task EnsureReachableAsync(NearbyPeer peer, CancellationToken cancellationToken)
    {
        using var client = new TcpClient(AddressFamily.InterNetwork);
        using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        window.CancelAfter(TimeSpan.FromSeconds(8));
        try { await client.ConnectAsync(peer.Address, peer.Port, window.Token).ConfigureAwait(false); }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested && error is OperationCanceledException or SocketException)
        {
            throw new IOException($"{peer.DisplayName} isn't reachable. Check that it's on the same Wi-Fi.", error);
        }
    }

    /// <summary>
    /// Asks your phone to set up the direct link now (files were picked here). The phone then links and
    /// holds it, so by the time Send is tapped the files can start at full speed. False if it can't.
    /// </summary>
    public static async Task<bool> RequestHoldAsync(NearbyPeer peer, DeviceIdentity? identity, CancellationToken cancellationToken)
    {
        if (HeldLinks.Get(peer.CertificateFingerprint) is { } existing)
        {
            if (await ReachableOverAsync(existing, peer.Port, cancellationToken).ConfigureAwait(false)) return true;
            HeldLinks.Remove(peer.CertificateFingerprint, existing);
            await existing.DisposeAsync().ConfigureAwait(false);
        }
        try
        {
            using var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
            using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            window.CancelAfter(TimeSpan.FromSeconds(6));
            await client.ConnectAsync(peer.Address, peer.Port, window.Token).ConfigureAwait(false);
            await using var tls = await Pairing.AuthenticateAsync(client, peer.CertificateFingerprint, identity, window.Token).ConfigureAwait(false);
            await ProtocolFrameCodec.WriteAsync(tls, ProtocolMessageCodec.Serialize(new TurboRequestMessage("holdRequest", peer.SessionId)),
                window.Token).ConfigureAwait(false);
            var reply = ProtocolMessageCodec.Deserialize<TurboRequestMessage>(await ProtocolFrameCodec.ReadAsync(tls, window.Token).ConfigureAwait(false));
            Background.AppLog.Info($"Phase: asked {peer.DisplayName} to hold the direct link: {reply.Type}");
            return reply.Type == "holdAck";
        }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested &&
            error is OperationCanceledException or IOException or SocketException or AuthenticationException or InvalidDataException
                or System.Text.Json.JsonException)
        {
            Background.AppLog.Warn("Couldn't ask the phone to hold the direct link", error);
            return false;
        }
    }

    /// <summary>Whether the phone answers over the link within 1.5 s.</summary>
    private static async Task<bool> ReachableOverAsync(WifiDirectLink link, int port, CancellationToken cancellationToken)
    {
        using var probe = new TcpClient(AddressFamily.InterNetwork);
        using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        window.CancelAfter(TimeSpan.FromMilliseconds(1500));
        try
        {
            await probe.ConnectAsync(link.RemoteAddress, port, window.Token).ConfigureAwait(false);
            return true;
        }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested && error is OperationCanceledException or SocketException)
        {
            return false;
        }
    }

    /// <summary>Waits for the phone's held link to come up; null if it doesn't in time.</summary>
    private static async Task<WifiDirectLink?> WaitForHeldLinkAsync(string fingerprint, TimeSpan limit, CancellationToken cancellationToken)
    {
        var deadline = DateTime.UtcNow + limit;
        while (DateTime.UtcNow < deadline)
        {
            if (HeldLinks.Get(fingerprint) is { } link) return link;
            await Task.Delay(100, cancellationToken).ConfigureAwait(false);
        }
        return HeldLinks.Get(fingerprint);
    }

    private static async Task<TurboRequestMessage> OfferToPhoneAsync(NearbyPeer peer, string uri, DeviceIdentity? identity, CancellationToken cancellationToken)
    {
        using var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
        using var connectWindow = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        connectWindow.CancelAfter(TimeSpan.FromSeconds(10));
        await client.ConnectAsync(peer.Address, peer.Port, connectWindow.Token).ConfigureAwait(false);
        await using var tls = await Pairing.AuthenticateAsync(client, peer.CertificateFingerprint, identity, connectWindow.Token).ConfigureAwait(false);
        await ProtocolFrameCodec.WriteAsync(tls, ProtocolMessageCodec.Serialize(new TurboOfferMessage("turboOffer", uri)),
            connectWindow.Token).ConfigureAwait(false);
        var reply = await ProtocolFrameCodec.ReadAsync(tls, connectWindow.Token).ConfigureAwait(false);
        var ack = ProtocolMessageCodec.Deserialize<TurboRequestMessage>(reply);
        if (ack.Type != "turboOfferAck") throw new InvalidDataException("The phone declined Turbo");
        return ack;
    }
}

/// <summary>
/// Answers a phone's Turbo request while this PC is receiving: starts the link and a dedicated
/// receiver, returns the details for the phone, then tears everything down when the transfer ends.
/// </summary>
public sealed class TurboReceiveHost
{
    public const int Port = 39773;
    private static readonly TimeSpan IdleLimit = TimeSpan.FromMinutes(5);
    private TaskCompletionSource? _finished;
    private readonly string _privateRoot;
    private volatile string _destination;

    /// <summary>Where finished files are saved, including on a link that is already up.</summary>
    public string Destination
    {
        get => _destination;
        set
        {
            _destination = value;
            if (_current is { } server) server.DestinationDirectory = value;
        }
    }
    private readonly Func<IncomingOffer, CancellationToken, Task<bool>> _approve;
    private readonly IProgress<TransferProgress>? _progress;
    private readonly Action<string>? _status;
    private readonly DeviceIdentity? _identity;
    private readonly TrustStore? _trust;
    private readonly ReceivePolicy? _policy;
    private readonly Action<ReceivedSummary>? _received;
    private readonly Action<IncomingOffer>? _started;
    private readonly Func<bool>? _mediaToLibraries;
    private int _active;
    private volatile bool _holding;
    private volatile string? _holdingFingerprint;
    private volatile LanTransferServer? _current;

    /// <summary>Stops files arriving over the direct link right now.</summary>
    public void CancelActive() => _current?.CancelActive();

    /// <summary>
    /// Whether a link one phone holds "just in case" (nothing moving over it) should end so another phone's real
    /// transfer can use the direct link. Windows runs one such session at a time; the held phone simply asks again later.
    /// </summary>
    public static bool YieldsHeldLink(bool requestHolds, bool active, bool holding, bool receiving,
        string? holdingFingerprint, string? requesterFingerprint) =>
        !requestHolds && active && holding && !receiving &&
        !string.Equals(holdingFingerprint, requesterFingerprint, StringComparison.OrdinalIgnoreCase);

    /// <summary>
    /// The same phone asks again for the link this PC already holds for it, and that link is still up: give it back.
    /// Tearing a live link down to build a new one once cost a whole send (Windows then failed to reconnect 3 times).
    /// </summary>
    public static bool ReusesHeldLink(bool requestHolds, bool active, bool holding, bool linkAlive,
        string? holdingFingerprint, string? requesterFingerprint) =>
        requestHolds && active && holding && linkAlive && holdingFingerprint is not null &&
        string.Equals(holdingFingerprint, requesterFingerprint, StringComparison.OrdinalIgnoreCase);

    // The offer handed to the phone for the link held now, to give back when the same phone asks again.
    private string? _heldOffer;

    public TurboReceiveHost(string privateRoot, string destination,
        Func<IncomingOffer, CancellationToken, Task<bool>> approve,
        IProgress<TransferProgress>? progress = null, Action<string>? status = null,
        DeviceIdentity? identity = null, TrustStore? trust = null, ReceivePolicy? policy = null,
        Action<ReceivedSummary>? received = null, Action<IncomingOffer>? started = null,
        Func<bool>? mediaToLibraries = null)
    {
        _mediaToLibraries = mediaToLibraries;
        _started = started;
        _identity = identity;
        _trust = trust;
        _policy = policy;
        _received = received;
        _privateRoot = privateRoot;
        _destination = destination;
        _approve = approve;
        _progress = progress;
        _status = status;
    }

    /// <summary>Completes when the most recent Turbo session has fully shut down.</summary>
    public Task Completion { get; private set; } = Task.CompletedTask;

    /// <summary>Returns the Turbo details, or null if a session is running or the link cannot start.</summary>
    public async Task<string?> StartAsync(string pcName, CancellationToken cancellationToken, string? ssid = null, string? passphrase = null,
        TurboRequestMessage? request = null, string peerName = "your phone", string? peerFingerprint = null)
    {
        var temporary = request?.AcceptedStranger is not null;
        peerFingerprint ??= request?.AcceptedStranger;
        var hold = request?.Hold == true && peerFingerprint is not null;
        if (ReusesHeldLink(hold, Volatile.Read(ref _active) != 0, _holding, _finished?.Task.IsCompleted == false,
                _holdingFingerprint, peerFingerprint) && _heldOffer is { } held)
        {
            Background.AppLog.Info("Phase: the held link is still up: giving it back");
            return held;
        }
        // The phone asks to hold a fresh link, so whatever this PC still holds is stale (the app restarted or
        // the old link died unnoticed): end it first instead of turning the phone away.
        // Only the same phone's request means its old link is stale; another phone must not end it.
        if (hold && Volatile.Read(ref _active) != 0 && _holding &&
            string.Equals(_holdingFingerprint, peerFingerprint, StringComparison.OrdinalIgnoreCase))
        {
            Background.AppLog.Info("Phase: replacing a held link that went down");
            _finished?.TrySetResult();
            await Task.WhenAny(Completion, Task.Delay(TimeSpan.FromSeconds(5), cancellationToken)).ConfigureAwait(false);
        }
        if (YieldsHeldLink(hold, Volatile.Read(ref _active) != 0, _holding, _current?.IsReceiving == true,
                _holdingFingerprint, peerFingerprint))
        {
            Background.AppLog.Info("Phase: letting an idle held link go for another phone's transfer");
            _finished?.TrySetResult();
            await Task.WhenAny(Completion, Task.Delay(TimeSpan.FromSeconds(5), cancellationToken)).ConfigureAwait(false);
        }
        if (Interlocked.CompareExchange(ref _active, 1, 0) != 0) return null;
        _holding = hold;
        _holdingFingerprint = hold ? peerFingerprint : null;
        IAsyncDisposable hotspot = new TurboHotspot();
        var finished = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        _finished = finished;
        var activity = new ActivityProgress(this, _progress);
        var started = false;
        LanTransferServer? server = null;
        try
        {
            TurboLink? link = null;
            if (request?.P2pName is not null || request?.P2pAddress is not null)
            {
                // The phone is reachable over Wi-Fi Direct: link without either side leaving its Wi-Fi.
                try
                {
                    var direct = await WifiDirectLink.ConnectAsync(request.P2pName, request.P2pAddress, peerName, cancellationToken,
                        temporary).ConfigureAwait(false);
                    await hotspot.DisposeAsync().ConfigureAwait(false);
                    hotspot = direct;
                    // The phone closes the link when it is done (or finished over Wi-Fi first): stop waiting.
                    direct.Disconnected += () => finished.TrySetResult();
                    if (hold)
                    {
                        HeldLinks.Add(peerFingerprint!, direct);
                        Background.AppLog.Info($"Phase: holding the direct link with {peerName}");
                    }
                    link = new TurboLink(WifiDirectLink.Marker, WifiDirectLink.MarkerPassphrase, direct.LocalAddress.ToString(), "Wi-Fi Direct");
                }
                catch (Exception error) when (!cancellationToken.IsCancellationRequested && error is IOException or
                    System.Runtime.InteropServices.COMException or InvalidOperationException or UnauthorizedAccessException or OperationCanceledException)
                {
                    Background.AppLog.Warn("Wi-Fi Direct link unavailable; using the hotspot", error);
                }
            }
            // A phone that asked for Wi-Fi Direct is already sending over Wi-Fi meanwhile; a hotspot would only
            // take it off its Wi-Fi for nothing, so it simply carries on there.
            if (link is null && (request?.P2pName is not null || request?.P2pAddress is not null)) return null;
            link ??= await ((TurboHotspot)hotspot).StartAsync(cancellationToken, ssid, passphrase).ConfigureAwait(false);
            var bind = IPAddress.TryParse(link.HostAddress, out var linkAddress) ? linkAddress : IPAddress.Any;
            server = new LanTransferServer(_privateRoot, _destination, _approve, activity, status =>
            {
                _status?.Invoke(status);
                // A held link stays up across transfers; it ends when the phone lets go or after idle minutes.
                if (!hold && (status.StartsWith("Received ", StringComparison.Ordinal) ||
                    status.StartsWith("Transfer stopped:", StringComparison.Ordinal) ||
                    status.StartsWith("Sender cancelled", StringComparison.Ordinal)))
                    finished.TrySetResult();
            }, bind, Port, identity: _identity, trust: _trust, policy: _policy, received: _received, started: _started, offerGate: OfferGate.Shared,
                mediaToLibraries: _mediaToLibraries, directLink: true);
            var session = await server.StartAsync(cancellationToken).ConfigureAwait(false);
            _current = server;
            started = true;
            Completion = ShutDownWhenDoneAsync(hotspot, server, finished.Task);
            var offer = TurboOffer.BuildUri(TurboOffer.ModeReceive, link, session.Port, session.SessionId,
                session.CertificateFingerprint, pcName);
            _heldOffer = hold ? offer : null;
            return offer;
        }
        catch (Exception error) when (error is InvalidOperationException or IOException or SocketException or OperationCanceledException
            or System.Runtime.InteropServices.COMException or UnauthorizedAccessException)
        {
            Background.AppLog.Warn("Direct link could not start", error);
            return null;
        }
        finally
        {
            if (!started)
            {
                if (server is not null) await server.DisposeAsync().ConfigureAwait(false);
                await hotspot.DisposeAsync().ConfigureAwait(false);
                Volatile.Write(ref _active, 0);
            }
        }
    }

    private async Task ShutDownWhenDoneAsync(IAsyncDisposable hotspot, LanTransferServer server, Task finished)
    {
        // The phone may never join, so the link closes itself instead of staying open.
        // A running transfer keeps it open: progress restarts this idle timer.
        try
        {
            while (!finished.IsCompleted)
            {
                var before = _lastActivityTicks;
                await Task.WhenAny(finished, Task.Delay(IdleLimit)).ConfigureAwait(false);
                if (!finished.IsCompleted && before == _lastActivityTicks) break;
            }
        }
        finally
        {
            if (hotspot is WifiDirectLink held) HeldLinks.Forget(held);
            await server.DisposeAsync().ConfigureAwait(false);
            await hotspot.DisposeAsync().ConfigureAwait(false);
            Volatile.Write(ref _active, 0);
        }
    }

    private long _lastActivityTicks;

    /// <summary>Ends a running Turbo session and restores the hotspot settings.</summary>
    public Task StopAsync()
    {
        _finished?.TrySetResult();
        return Completion;
    }

    private sealed class ActivityProgress(TurboReceiveHost host, IProgress<TransferProgress>? inner) : IProgress<TransferProgress>
    {
        public void Report(TransferProgress value)
        {
            Interlocked.Exchange(ref host._lastActivityTicks, DateTime.UtcNow.Ticks);
            inner?.Report(value);
        }
    }
}
