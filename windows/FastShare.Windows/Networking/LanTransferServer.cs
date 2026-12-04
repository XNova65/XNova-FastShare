using System.Buffers;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Security.Authentication;
using FastShare.Protocol;
using FastShare.Windows.Storage;

namespace FastShare.Windows.Networking;

public sealed record ReceiverSession(string DeviceId, string DisplayName, string SessionId,
    string CertificateFingerprint, string Address, int Port, string ComparisonCode);

/// <summary><paramref name="Previews"/>: the sender's checked pictures of up to three photos or videos (OfferPreviews.Accept).</summary>
public sealed record IncomingOffer(string SenderName, IReadOnlyList<TransferFile> Files,
    string? PeerFingerprint = null, IReadOnlyList<OfferPreview>? Previews = null);

/// <param name="Seconds">First byte to last byte of the files' bodies, measured where they arrived (null when no bytes moved).</param>
/// <param name="MovedBytes">The bytes that came over the link in that time (resumed parts and files already here excluded).</param>
public sealed record ReceivedSummary(string SenderName, int FileCount, long TotalBytes, bool FromMyDevice,
    string? FirstSavedPath = null, IReadOnlyList<string>? SavedPaths = null, double? Seconds = null, long MovedBytes = 0);

/// <param name="SavedPath">Set on the report right after a received file is saved: where it was saved.</param>
public sealed record TransferProgress(string Direction, string CurrentFile, long CompletedBytes,
    long TotalBytes, long BytesPerSecond, string? SavedPath = null);

/// <summary>TLS receiver bound only to a selected local IPv4 address. Both ends prove their identity.</summary>
public sealed class LanTransferServer : IAsyncDisposable
{
    public const int DefaultPort = 39771;
    private const int IoBufferSize = 1024 * 1024;
    private readonly PartialFileStore _store;
    private volatile string _destinationDirectory;
    // Whether photos and videos go to the Pictures and Videos folders; read per file, so a changed setting applies at once.
    private readonly Func<bool>? _mediaToLibraries;

    /// <summary>Where finished files are saved. Can change while running: the next file goes to the new folder.</summary>
    public string DestinationDirectory
    {
        get => _destinationDirectory;
        set => _destinationDirectory = Path.GetFullPath(value);
    }
    private readonly Func<IncomingOffer, CancellationToken, Task<bool>> _approve;
    private readonly IProgress<TransferProgress>? _progress;
    private readonly Action<string>? _status;
    private readonly IPAddress? _bindAddressOverride;
    private int _port;
    private readonly Func<TrustedDevice?, TurboRequestMessage, CancellationToken, Task<string?>>? _turboRequested;
    private readonly CancellationTokenSource _stop = new();
    private readonly DeviceIdentity _identity;
    private readonly bool _ownsIdentity;
    private readonly TrustStore _trust;
    private readonly ReceivePolicy _policy;
    private readonly Func<PairingRequest, CancellationToken, Task<bool>>? _confirmPairing;
    private readonly Action<ReceivedSummary>? _received;
    private readonly Action<IncomingOffer>? _started;
    private readonly PullShare? _pull;
    private readonly Func<byte[]?>? _ownAvatar;
    private readonly Func<bool>? _photoPublic;
    // Lock the PC from a paired phone. Null (tests, code receivers): every request is refused ("failed", not "off", so the
    // phone doesn't point at a switch that is on) and Windows is never asked.
    private readonly PcLockGate? _pcLock;
    // The direct link's receiver: the only one that takes up a transfer moved over from Wi-Fi half way.
    private readonly bool _directLink;
    private static readonly TimeSpan IdleLimit = TimeSpan.FromSeconds(60);
    // Connections run side by side, so a waiting prompt or a slow device never blocks the rest.
    private readonly OfferGate _gate;
    private readonly SemaphoreSlim _connections = new(8, 8);
    // Files arrive one transfer at a time; a second sender waits its turn.
    private readonly SemaphoreSlim _transferSlot = new(1, 1);
    private readonly System.Collections.Concurrent.ConcurrentDictionary<Task, byte> _running = new();
    private readonly System.Collections.Concurrent.ConcurrentDictionary<TcpClient, byte> _receiving = new();
    private volatile bool _cancelRequested;

    /// <summary>Files are arriving through this receiver right now.</summary>
    public bool IsReceiving => !_receiving.IsEmpty;

    /// <summary>Stops the files arriving right now. Incomplete copies are removed.</summary>
    public void CancelActive()
    {
        _cancelRequested = true;
        foreach (var client in _receiving.Keys) { try { client.Close(); } catch (ObjectDisposedException) { } }
    }
    private TcpListener? _listener;
    private X509Certificate2? _certificate;
    private Task? _acceptTask;
    private string _sessionId = "";
    private string _deviceId = "";
    private string _displayName = Environment.MachineName;

    public LanTransferServer(string privateRoot, string destinationDirectory,
        Func<IncomingOffer, CancellationToken, Task<bool>> approve,
        IProgress<TransferProgress>? progress = null, Action<string>? status = null,
        IPAddress? bindAddressOverride = null, int port = DefaultPort,
        Func<TrustedDevice?, TurboRequestMessage, CancellationToken, Task<string?>>? turboRequested = null,
        DeviceIdentity? identity = null, TrustStore? trust = null, ReceivePolicy? policy = null,
        Func<PairingRequest, CancellationToken, Task<bool>>? confirmPairing = null,
        Action<ReceivedSummary>? received = null,
        Action<IncomingOffer>? started = null,
        PullShare? pull = null,
        string? displayName = null,
        Func<byte[]?>? ownAvatar = null,
        Func<bool>? photoPublic = null,
        OfferGate? offerGate = null,
        Func<bool>? mediaToLibraries = null,
        PcLockGate? pcLock = null,
        bool directLink = false)
    {
        _pcLock = pcLock;
        _directLink = directLink;
        _mediaToLibraries = mediaToLibraries;
        _gate = offerGate ?? new OfferGate();
        _photoPublic = photoPublic;
        if (!string.IsNullOrWhiteSpace(displayName)) _displayName = displayName;
        _ownAvatar = ownAvatar;
        _started = started;
        _pull = pull;
        _ownsIdentity = identity is null;
        _identity = identity ?? DeviceIdentity.CreateEphemeral();
        _trust = trust ?? new TrustStore();
        _policy = policy ?? new ReceivePolicy();
        _confirmPairing = confirmPairing;
        _received = received;
        _port = port;
        _turboRequested = turboRequested;
        _store = new PartialFileStore(privateRoot);
        _destinationDirectory = Path.GetFullPath(destinationDirectory);
        _approve = approve;
        _progress = progress;
        _status = status;
        _bindAddressOverride = bindAddressOverride;
    }

    public Task<ReceiverSession> StartAsync(CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (_listener is not null)
            throw new InvalidOperationException("Receiver is already running");

        var address = _bindAddressOverride ?? GetLocalIpv4Address();
        _certificate = _identity.Certificate;
        _deviceId = _identity.DeviceId;
        // Stable, so a paired device can reach this one without waiting to hear a beacon.
        _sessionId = _identity.DeviceId;
        // Listen on every interface (unless a test pins one): beacons go out on each Wi-Fi and cable network,
        // so a phone on any of them must be able to connect, not just one on the preferred interface.
        _listener = new TcpListener(_bindAddressOverride ?? IPAddress.Any, _port);
        _listener.Start(8);
        if (_port == 0) _port = ((IPEndPoint)_listener.LocalEndpoint).Port; // any free port (tests)
        _acceptTask = AcceptLoopAsync(_stop.Token);

        var fingerprint = _identity.Fingerprint;
        var session = new ReceiverSession(_deviceId, _displayName, _sessionId, fingerprint,
            address.ToString(), _port, PairingCode(_sessionId, fingerprint));
        _status?.Invoke($"Receiving on {session.Address}:{session.Port}");
        return Task.FromResult(session);
    }

    public async ValueTask DisposeAsync()
    {
        _stop.Cancel();
        _listener?.Stop();
        if (_acceptTask is not null)
        {
            try { await _acceptTask.ConfigureAwait(false); }
            catch (OperationCanceledException) { }
            catch (SocketException) { }
        }
        try { await Task.WhenAll(_running.Keys).WaitAsync(TimeSpan.FromSeconds(5)).ConfigureAwait(false); }
        catch (Exception error) when (error is TimeoutException or OperationCanceledException or IOException or SocketException) { }
        if (_ownsIdentity) _identity.Dispose();
        _listener = null;
        _certificate = null;
        _stop.Dispose();
    }

    private async Task AcceptLoopAsync(CancellationToken cancellationToken)
    {
        var listener = _listener ?? throw new InvalidOperationException("Receiver listener is missing");
        while (!cancellationToken.IsCancellationRequested)
        {
            TcpClient client;
            try { client = await listener.AcceptTcpClientAsync(cancellationToken).ConfigureAwait(false); }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            if (!await _connections.WaitAsync(0, CancellationToken.None).ConfigureAwait(false))
            {
                client.Dispose();
                continue;
            }
            var task = ServeAsync(client, cancellationToken);
            _running.TryAdd(task, 0);
            _ = task.ContinueWith(done => _running.TryRemove(done, out _), TaskScheduler.Default);
        }
    }

    /// <summary>What a connection reached, so its failure is only reported when it matters.</summary>
    private sealed class Phase
    {
        public volatile bool Accepted;
        public volatile bool HoldsSlot;
        public string? GrantFingerprint;
        public IReadOnlyList<TransferFile>? GrantFiles;
        public volatile bool GrantSpent;
    }

    private async Task ServeAsync(TcpClient client, CancellationToken cancellationToken)
    {
        var phase = new Phase();
        try
        {
            await Task.Yield();
            using (client) await HandleClientAsync(client, cancellationToken, phase).ConfigureAwait(false);
        }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested)
        {
            // Probes, refused pairings and timeouts before any file was accepted aren't worth a banner.
            if (phase.Accepted && _cancelRequested)
            {
                try { _store.CancelSession(Guid.ParseExact(_sessionId, "N")); } catch (IOException) { }
                _status?.Invoke("Transfer cancelled");
            }
            else if (phase.Accepted) _status?.Invoke($"Transfer stopped: {Friendly(error)}");
            Background.AppLog.Warn($"Connection ended: {SafeMessage(error)}");
        }
        catch (Exception) { }
        finally
        {
            if (phase.GrantFiles is { } granted)
            {
                // Spent once the files are in, or someone stopped them; a broken link may be retried without asking again.
                if (phase.GrantSpent || _cancelRequested) LinkGrants.Shared.End(phase.GrantFingerprint);
                else LinkGrants.Shared.RetryLater(phase.GrantFingerprint, granted);
            }
            if (phase.Accepted)
            {
                _receiving.TryRemove(client, out _);
                if (_receiving.IsEmpty) _cancelRequested = false;
            }
            if (phase.HoldsSlot) _transferSlot.Release();
            _connections.Release();
        }
    }

    private static string Friendly(Exception error) => error switch
    {
        OperationCanceledException => "the sender stopped responding",
        IOException or SocketException or AuthenticationException => "the connection was lost",
        InvalidDataException data when data.Message.Contains("SHA-256", StringComparison.Ordinal) => "a file was damaged on the way; send it again",
        _ => SafeMessage(error),
    };

    private async Task HandleClientAsync(TcpClient client, CancellationToken outer, Phase phase)
    {
        // Every read must make progress within a minute, or the connection is closed.
        using var idle = CancellationTokenSource.CreateLinkedTokenSource(outer);
        idle.CancelAfter(IdleLimit);
        var cancellationToken = idle.Token;
        client.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.KeepAlive, true);
        client.NoDelay = true;
        client.ReceiveBufferSize = 4 * 1024 * 1024;
        client.SendBufferSize = 4 * 1024 * 1024;
        using var busy = Background.PowerProfile.Busy();
        // A silent connection must not hold up the receiver.
        using var handshake = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        handshake.CancelAfter(TimeSpan.FromSeconds(15));
        await using var tls = new System.Net.Security.SslStream(client.GetStream(), leaveInnerStreamOpen: false);
        await tls.AuthenticateAsServerAsync(new System.Net.Security.SslServerAuthenticationOptions
        {
            ServerCertificate = _certificate,
            EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
            // Asks the other device for its identity. Who it is decides what happens next, not whether TLS works.
            ClientCertificateRequired = true,
            RemoteCertificateValidationCallback = (_, _, _, _) => true,
            CertificateRevocationCheckMode = X509RevocationMode.NoCheck,
        }, handshake.Token).ConfigureAwait(false);
        _status?.Invoke("Secure connection established");

        var peerFingerprint = tls.RemoteCertificate is { } remote ? DeviceIdentity.FingerprintOf(remote) : null;
        var peerAddress = (client.Client.RemoteEndPoint as IPEndPoint)?.Address.ToString();
        var trusted = _trust.IsTrusted(peerFingerprint);
        // Only the main receiver records where a paired device lives; direct-link addresses don't last.
        if (trusted && peerAddress is not null && _bindAddressOverride is null && _port == DefaultPort)
            _trust.UpdateAddress(peerFingerprint!, peerAddress, DefaultPort);

        var firstPayload = await ProtocolFrameCodec.ReadAsync(tls, handshake.Token).ConfigureAwait(false);
        var firstType = ReadType(firstPayload);
        if (firstType == "unpair")
        {
            // Only the paired device itself can remove the pairing, because it proved its identity above.
            if (trusted) _trust.Remove(peerFingerprint!);
            await WriteMessageAsync(tls, new UnpairMessage("unpaired"), cancellationToken).ConfigureAwait(false);
            return;
        }
        if (firstType == "pairCommit")
        {
            if (peerFingerprint is null || _confirmPairing is null || !_policy.AllowsPairing)
                throw new InvalidDataException("This device is not accepting new pairings");
            var commit = ProtocolMessageCodec.Deserialize<PairCommitMessage>(firstPayload);
            await Pairing.RespondAsync(tls, commit, peerFingerprint, peerAddress, _identity, _trust, _displayName,
                _confirmPairing, cancellationToken).ConfigureAwait(false);
            return;
        }
        if (firstType == "turboRequest")
        {
            var request = ProtocolMessageCodec.Deserialize<TurboRequestMessage>(firstPayload);
            Background.AppLog.Info($"Phase: phone asked for a direct link (Wi-Fi Direct: {request.P2pName is not null})");
            var mayLink = trusted || (!_policy.RefusesStrangers && LinkGrants.Shared.AllowsLink(peerFingerprint));
            var turboUri = request.SessionId == _sessionId && _turboRequested is not null && mayLink
                ? await _turboRequested(trusted ? _trust.Get(peerFingerprint) : null,
                    trusted ? request : request with { AcceptedStranger = peerFingerprint }, cancellationToken).ConfigureAwait(false)
                : null;
            await WriteMessageAsync(tls, new TurboOfferMessage(turboUri is null ? "turboUnavailable" : "turboOffer", turboUri),
                cancellationToken).ConfigureAwait(false);
            return;
        }
        if (firstType == "avatarRequest")
        {
            // Paired devices always get the photo; anyone else only if the person made it public.
            var photo = trusted || _photoPublic?.Invoke() == true ? _ownAvatar?.Invoke() : null;
            await WriteMessageAsync(tls, photo is null
                ? new AvatarResponseMessage("avatarDeclined", _sessionId, Name: trusted ? _displayName : null)
                : new AvatarResponseMessage("avatarResponse", _sessionId, DeviceProfile.TagOf(photo), Convert.ToBase64String(photo), trusted ? _displayName : null),
                cancellationToken).ConfigureAwait(false);
            return;
        }
        if (firstType == "lockPc")
        {
            ProtocolMessageCodec.Deserialize<LockPcRequestMessage>(firstPayload);
            var device = trusted ? _trust.Get(peerFingerprint) : null;
            var answer = _pcLock?.Request(device) ?? new LockPcResultMessage("lockPcResult", false, device is null ? LockPcReason.NotPaired : LockPcReason.Failed);
            // The device's name and the outcome only: never a fingerprint or anything else about a stranger.
            Background.AppLog.Info(answer.Locked
                ? $"{device!.Name} locked this PC{(answer.Reason == LockPcReason.AlreadyLocked ? " (it was already locked)" : "")}"
                : $"Refused a request to lock this PC: {answer.Reason}");
            await WriteMessageAsync(tls, answer, cancellationToken).ConfigureAwait(false);
            return;
        }
        if (firstType is "browse" or "pull" or "thumb" or "change" or "text" or "read" or "put")
        {
            // Pull from PC: only a paired phone, and only folders the person chose to share.
            var device = trusted ? _trust.Get(peerFingerprint) : null;
            if (device is null || _pull is null)
            {
                await WriteMessageAsync(tls, new ErrorMessage("error", "denied", "This PC isn't sharing folders with this device"),
                    cancellationToken).ConfigureAwait(false);
                return;
            }
            if (firstType == "change")
            {
                var request = ProtocolMessageCodec.Deserialize<ChangeRequestMessage>(firstPayload);
                var (ok, why) = _pull.Change(request.Action ?? "", request.Path ?? "", request.NewName, request.Text);
                Background.AppLog.Info($"{device.Name}: {request.Action} {request.Path} -> {(ok ? "done" : why)}");
                await WriteMessageAsync(tls, new ChangeResultMessage("changeResult", ok, why), cancellationToken).ConfigureAwait(false);
                return;
            }
            if (firstType == "read")
            {
                var request = ProtocolMessageCodec.Deserialize<ReadRequestMessage>(firstPayload);
                var chunk = _pull.ReadChunk(request.Path ?? "", request.Offset, request.Length);
                if (chunk is null)
                {
                    await WriteMessageAsync(tls, new ErrorMessage("error", "notFound", "That isn't a shared picture"), cancellationToken).ConfigureAwait(false);
                    return;
                }
                await WriteMessageAsync(tls, new ReadResponseMessage("readResult", chunk.Value.Total, Convert.ToBase64String(chunk.Value.Data)),
                    cancellationToken).ConfigureAwait(false);
                return;
            }
            if (firstType == "put")
            {
                var request = ProtocolMessageCodec.Deserialize<PutRequestMessage>(firstPayload);
                byte[] bytes;
                try { bytes = Convert.FromBase64String(request.Data ?? ""); }
                catch (FormatException)
                {
                    await WriteMessageAsync(tls, new PutResultMessage("putResult", false, "Bad data.", null), cancellationToken).ConfigureAwait(false);
                    return;
                }
                var (ok, why, savedAs) = _pull.Put(request.Path ?? "", request.Name ?? "", request.UploadId ?? "", request.Offset, bytes, request.Final, request.Replace);
                if (request.Final || !ok) Background.AppLog.Info($"{device.Name}: save picture {request.Name} in {request.Path} -> {(ok ? savedAs : why)}");
                await WriteMessageAsync(tls, new PutResultMessage("putResult", ok, why, savedAs), cancellationToken).ConfigureAwait(false);
                return;
            }
            if (firstType == "text")
            {
                var request = ProtocolMessageCodec.Deserialize<TextRequestMessage>(firstPayload);
                var content = _pull.ReadText(request.Path ?? "");
                if (content is null)
                {
                    await WriteMessageAsync(tls, new ErrorMessage("error", "notFound", "That isn't a small shared text file"), cancellationToken).ConfigureAwait(false);
                    return;
                }
                await WriteMessageAsync(tls, new TextResponseMessage("textResult", content), cancellationToken).ConfigureAwait(false);
                return;
            }
            if (firstType == "thumb")
            {
                var request = ProtocolMessageCodec.Deserialize<ThumbRequestMessage>(firstPayload);
                var file = _pull.ResolveFile(request.Path ?? "");
                if (file is null || _pull.Thumbnail is not { } makeThumbnail)
                {
                    await WriteMessageAsync(tls, new ErrorMessage("error", "notFound", "That file isn't shared"), cancellationToken).ConfigureAwait(false);
                    return;
                }
                var jpeg = await makeThumbnail(file, request.Size).ConfigureAwait(false);
                await WriteMessageAsync(tls, new ThumbResponseMessage("thumbResult", jpeg is null ? null : Convert.ToBase64String(jpeg)),
                    cancellationToken).ConfigureAwait(false);
                return;
            }
            if (firstType == "browse")
            {
                var request = ProtocolMessageCodec.Deserialize<BrowseRequestMessage>(firstPayload);
                if (_pull.List(request.Path ?? "") is not { } listing)
                {
                    await WriteMessageAsync(tls, new ErrorMessage("error", "notFound", "That folder isn't shared"), cancellationToken).ConfigureAwait(false);
                    return;
                }
                await WriteMessageAsync(tls, new BrowseResultMessage("browseResult", request.Path ?? "", listing.Entries, listing.Truncated, _pull.CanChange(request.Path ?? "")),
                    cancellationToken).ConfigureAwait(false);
                return;
            }
            var pullRequest = ProtocolMessageCodec.Deserialize<PullRequestMessage>(firstPayload);
            if (_pull.Resolve(pullRequest.Path ?? "") is not { } resolved || _pull.Send is not { } send)
            {
                await WriteMessageAsync(tls, new ErrorMessage("error", "notFound", "That file or folder isn't shared"), cancellationToken).ConfigureAwait(false);
                return;
            }
            var pullBytes = resolved.Files.Sum(path => new FileInfo(path).Length);
            // The files are sent the usual way (fast link, resume, verified). This answer only says they are on their way.
            _ = Task.Run(async () =>
            {
                try { await send(device, resolved.Files, resolved.Folders).ConfigureAwait(false); }
                catch (Exception error) { Background.AppLog.Warn($"Sending a pulled file to {device.Name} failed", error); }
            });
            await WriteMessageAsync(tls, new PullResultMessage("pullResult", true, resolved.Files.Count, pullBytes), cancellationToken).ConfigureAwait(false);
            return;
        }
        if (firstType == "linkAsk")
        {
            var ask = ProtocolMessageCodec.Deserialize<LinkAskMessage>(firstPayload);
            if (ask.SessionId != _sessionId) throw new InvalidDataException("Expired receiver session");
            var reply = await AnswerLinkAskAsync(client, ask, peerFingerprint, peerAddress, trusted, idle, outer, phase)
                .ConfigureAwait(false);
            await WriteMessageAsync(tls, new LinkAnswerMessage("linkAnswer", _sessionId, reply), cancellationToken)
                .ConfigureAwait(false);
            return;
        }
        var hello = ProtocolMessageCodec.Deserialize<HelloMessage>(firstPayload);
        if (hello.Type != "hello" || hello.ProtocolVersion != ProtocolVersion.Current || hello.SessionId != _sessionId)
            throw new InvalidDataException("Unsupported protocol or expired receiver session");
        await WriteMessageAsync(tls, new HelloAckMessage("helloAck", ProtocolVersion.Current,
            _sessionId, _deviceId, _displayName), cancellationToken).ConfigureAwait(false);

        // Someone who would be refused anyway never takes the slot, and gets only a short time to send the offer.
        // A device the person blocked is refused the same way, and silently: no prompt, no status, no file names.
        var blocked = !trusted && _gate.IsBlocked(peerFingerprint);
        if (blocked) Background.AppLog.Info("Refused an offer from a blocked device");
        var refusedUpFront = !trusted && (blocked || _policy.RefusesStrangers);
        if (refusedUpFront)
        {
            idle.CancelAfter(TimeSpan.FromSeconds(15));
        }
        else
        {
            if (!await _transferSlot.WaitAsync(TimeSpan.FromMinutes(2), cancellationToken).ConfigureAwait(false))
                throw new IOException("Receiver is busy");
            phase.HoldsSlot = true;
            idle.CancelAfter(IdleLimit);
        }
        var offer = await ReadMessageAsync<OfferMessage>(tls, cancellationToken).ConfigureAwait(false);
        ValidateOffer(offer);
        if (offer.SessionId != _sessionId) throw new InvalidDataException("Offer is for another session");
        // A paired device is known by its key, so its saved name is shown rather than the one it sent.
        var senderName = trusted ? _trust.Get(peerFingerprint)?.Name ?? hello.SenderName : hello.SenderName;
        bool accepted;
        var roomForAll = offer.Files.Sum(file => file.SizeBytes) <= FreeSpaceBytes();
        if (refusedUpFront) accepted = false;
        // Said no before the user is even asked, so a transfer never starts that can't finish.
        else if (!roomForAll)
        {
            _status?.Invoke($"Not enough space for {offer.Files.Count} file(s) from {senderName}");
            accepted = false;
        }
        else if (trusted) accepted = true;
        // Accepted a moment ago, when the sender asked before setting up the direct link: these files, this device.
        else if (LinkGrants.Shared.Accepts(peerFingerprint, offer.Files))
        {
            accepted = true;
            phase.GrantFingerprint = peerFingerprint;
            phase.GrantFiles = offer.Files;
            LinkGrants.Shared.RetryLater(peerFingerprint, offer.Files);
        }
        // A stranger gets one prompt at a time, and a cool-down after being declined, so nobody can flood this PC
        // with prompts or hold its single transfer slot with one nobody answers.
        else if (!_gate.TryOpen(peerAddress ?? "unknown", peerFingerprint))
        {
            _status?.Invoke($"Turned away a request from {senderName}: too many requests");
            accepted = false;
        }
        else
        {
            _status?.Invoke($"Reviewing {offer.Files.Count} file(s) from {senderName}");
            // The person may take a while to answer; the prompt closes by itself if the sender goes away.
            idle.CancelAfter(Timeout.InfiniteTimeSpan);
            using var answer = CancellationTokenSource.CreateLinkedTokenSource(outer);
            var watch = WatchForDisconnectAsync(client, answer);
            accepted = false;
            try { accepted = await _approve(new IncomingOffer(senderName, offer.Files, peerFingerprint, AcceptPreviews(offer.Previews, offer.Files)), answer.Token).ConfigureAwait(false); }
            catch (OperationCanceledException) when (!outer.IsCancellationRequested) { accepted = false; }
            finally { _gate.Close(peerAddress ?? "unknown", accepted); }
            await answer.CancelAsync().ConfigureAwait(false);
            await watch.ConfigureAwait(false);
            idle.CancelAfter(IdleLimit);
        }
        await WriteMessageAsync(tls, new DecisionMessage("decision", _sessionId, accepted,
            accepted ? null : !refusedUpFront && !roomForAll ? "Not enough space on the receiver" : "Receiver declined"),
            cancellationToken).ConfigureAwait(false);
        if (!accepted) return;
        phase.Accepted = true;
        _receiving.TryAdd(client, 0);
        _status?.Invoke("Transfer approved");
        _started?.Invoke(new IncomingOffer(senderName, offer.Files, peerFingerprint, AcceptPreviews(offer.Previews, offer.Files)));
        string? firstSaved = null;
        var savedPaths = new List<string>();

        var offsets = new List<ResumeOffset>(offer.Files.Count);
        // Files of this same batch that already arrived whole (an earlier try got that far): not sent again.
        var alreadyReceived = new Dictionary<string, (string Sha256, string Path)>(StringComparer.Ordinal);
        foreach (var file in offer.Files)
        {
            var id = Guid.ParseExact(file.FileId, "N");
            if (_store.GetCompleted(Guid.ParseExact(_sessionId, "N"), id, file.SizeBytes) is { } done)
            {
                alreadyReceived[file.FileId] = done;
                offsets.Add(new ResumeOffset(file.FileId, file.SizeBytes));
                continue;
            }
            var offset = await _store.GetPartialLengthAsync(Guid.ParseExact(_sessionId, "N"), id, cancellationToken)
                .ConfigureAwait(false);
            if (offset > file.SizeBytes)
                throw new InvalidDataException("Partial file is longer than the offered source");
            offsets.Add(new ResumeOffset(file.FileId, offset));
        }
        await WriteMessageAsync(tls, new ResumeMessage("resume", _sessionId, offsets), cancellationToken)
            .ConfigureAwait(false);
        _status?.Invoke("Resume status sent");

        var totalBytes = offer.Files.Sum(file => file.SizeBytes);
        long completedBytes = offsets.Sum(item => item.OffsetBytes);
        // First byte to last byte of the bodies, as this end saw them: the done screen's and History's time.
        long? firstByteAt = null;
        long lastByteAt = 0, movedBytes = 0;
        // Moved here from Wi-Fi half way: the transfer started there, so it is timed from its first byte there. Only on
        // the direct link, and only while the bytes it says it moved are still here (none of a cancelled try counts).
        var fileIds = offer.Files.Select(file => file.FileId).ToArray();
        if (_directLink && HandoffClocks.Shared.Take(_sessionId, peerFingerprint, fileIds) is { } carried &&
            carried.MovedBytes <= completedBytes && carried.MovedBytes <= totalBytes)
        {
            firstByteAt = carried.FirstByteAt;
            movedBytes = carried.MovedBytes;
        }
        foreach (var file in offer.Files)
        {
            var fileId = Guid.ParseExact(file.FileId, "N");
            var expectedOffset = offsets.Single(item => item.FileId == file.FileId).OffsetBytes;
            var startPayload = await ProtocolFrameCodec.ReadAsync(tls, cancellationToken).ConfigureAwait(false);
            var startType = ReadType(startPayload);
            if (startType == "cancel")
            {
                var cancel = ProtocolMessageCodec.Deserialize<CancelMessage>(startPayload);
                if (cancel.SessionId != _sessionId) throw new InvalidDataException("Cancel is for another session");
                phase.GrantSpent = true;
                _store.CancelSession(Guid.ParseExact(_sessionId, "N"));
                await AcknowledgeCancelAsync(tls, cancellationToken).ConfigureAwait(false);
                return;
            }
            var start = ProtocolMessageCodec.Deserialize<FileStartMessage>(startPayload);
            if (start.Type != "fileStart" || start.FileId != file.FileId || start.OffsetBytes != expectedOffset ||
                start.LengthBytes != file.SizeBytes - expectedOffset)
                throw new InvalidDataException("File range does not match the accepted offer");
            if (alreadyReceived.TryGetValue(file.FileId, out var known))
            {
                // Nothing to receive: the sender reports the file's end and its hash, which must still match what we saved.
                _status?.Invoke($"{file.DisplayName} was already received");
                var buffer = ArrayPool<byte>.Shared.Rent(FileChunkCodec.MaxChunkBytes);
                try
                {
                    if (await FileChunkCodec.ReadIntoAsync(tls, buffer, cancellationToken).ConfigureAwait(false) != 0)
                        throw new InvalidDataException("Expected no file body for a file that was already received");
                }
                finally { ArrayPool<byte>.Shared.Return(buffer); }
                var doneMessage = await ProtocolFrameCodec.ReadAsync(tls, cancellationToken).ConfigureAwait(false);
                if (ReadType(doneMessage) == "cancel")
                {
                    phase.GrantSpent = true;
                    _store.CancelSession(Guid.ParseExact(_sessionId, "N"));
                    await AcknowledgeCancelAsync(tls, cancellationToken).ConfigureAwait(false);
                    return;
                }
                var doneComplete = ProtocolMessageCodec.Deserialize<FileCompleteMessage>(doneMessage);
                if (doneComplete.Type != "fileComplete" || doneComplete.FileId != file.FileId)
                    throw new InvalidDataException("Missing file completion marker");
                if (!string.Equals(doneComplete.Sha256, known.Sha256, StringComparison.OrdinalIgnoreCase))
                {
                    // The file changed since it was received: forget the old one so the next try sends it again.
                    _store.ForgetCompleted(Guid.ParseExact(_sessionId, "N"), fileId);
                    throw new InvalidDataException($"{file.DisplayName} changed since it was received. Send it again.");
                }
                firstSaved ??= known.Path;
                savedPaths.Add(known.Path);
                await WriteMessageAsync(tls, new AckMessage("ack", file.FileId, file.SizeBytes), cancellationToken).ConfigureAwait(false);
                _progress?.Report(new TransferProgress("Receiving", file.DisplayName, completedBytes, totalBytes, 0, known.Path));
                continue;
            }
            _status?.Invoke($"Receiving {file.DisplayName}");

            var senderCancelled = false;
            var movedToLink = false;
            await using (var output = await _store.OpenForAppendAsync(Guid.ParseExact(_sessionId, "N"), fileId,
                             expectedOffset, cancellationToken).ConfigureAwait(false))
            {
                var chunkBuffer = ArrayPool<byte>.Shared.Rent(FileChunkCodec.MaxChunkBytes);
                var remaining = start.LengthBytes;
                var lastTick = Environment.TickCount64;
                var lastBytes = completedBytes;
                // The bytes start now: the done screen times the transfer from this report, not from the first 200 ms one.
                _progress?.Report(new TransferProgress("Receiving", file.DisplayName, completedBytes, totalBytes, 0));
                // An empty file has no first byte: a batch of them is not timed by its round trips.
                if (start.LengthBytes > 0) firstByteAt ??= System.Diagnostics.Stopwatch.GetTimestamp();
                var bodyStartBytes = completedBytes;
                try
                {
                    while (remaining > 0)
                    {
                        idle.CancelAfter(IdleLimit);
                        var chunkLength = await FileChunkCodec.ReadIntoAsync(tls, chunkBuffer, cancellationToken).ConfigureAwait(false);
                        if (chunkLength == 0)
                        {
                            var cancelPayload = await ProtocolFrameCodec.ReadAsync(tls, cancellationToken).ConfigureAwait(false);
                            // The sender moves the rest to the faster direct link: keep what arrived, so it resumes there.
                            if (ReadType(cancelPayload) == "handoff")
                            {
                                movedToLink = true;
                                // Left at once: the link's receiver may already be asking for it.
                                if (firstByteAt is { } startedAt)
                                    HandoffClocks.Shared.Leave(_sessionId, peerFingerprint, fileIds, startedAt,
                                        movedBytes + completedBytes - bodyStartBytes);
                                break;
                            }
                            if (ReadType(cancelPayload) != "cancel")
                                throw new EndOfStreamException("Sender ended the file before the offered length");
                            var cancel = ProtocolMessageCodec.Deserialize<CancelMessage>(cancelPayload);
                            if (cancel.SessionId != _sessionId) throw new InvalidDataException("Cancel is for another session");
                            senderCancelled = true;
                            break;
                        }
                        if (chunkLength > remaining) throw new InvalidDataException("File chunk exceeds the accepted length");
                        await output.WriteAsync(chunkBuffer.AsMemory(0, chunkLength), cancellationToken).ConfigureAwait(false);
                        remaining -= chunkLength;
                        completedBytes += chunkLength;
                        var now = Environment.TickCount64;
                        if (now - lastTick >= 200)
                        {
                            _progress?.Report(new TransferProgress("Receiving", file.DisplayName, completedBytes,
                                totalBytes, Rate(completedBytes - lastBytes, now - lastTick)));
                            lastTick = now;
                            lastBytes = completedBytes;
                        }
                    }
                    lastByteAt = System.Diagnostics.Stopwatch.GetTimestamp();
                    movedBytes += completedBytes - bodyStartBytes;
                    if (!senderCancelled && !movedToLink && await FileChunkCodec.ReadIntoAsync(tls, chunkBuffer, cancellationToken).ConfigureAwait(false) != 0)
                        throw new InvalidDataException("Expected end of file body");
                }
                finally { ArrayPool<byte>.Shared.Return(chunkBuffer); }
            }
            if (movedToLink)
            {
                _status?.Invoke("Switching to the direct link…");
                Background.AppLog.Info($"Phase: sender moved to the direct link at {completedBytes / 1_000_000} MB");
                return;
            }
            if (senderCancelled)
            {
                phase.GrantSpent = true;
                _store.CancelSession(Guid.ParseExact(_sessionId, "N"));
                await AcknowledgeCancelAsync(tls, cancellationToken).ConfigureAwait(false);
                return;
            }

            var completionPayload = await ProtocolFrameCodec.ReadAsync(tls, cancellationToken).ConfigureAwait(false);
            var completionType = ReadType(completionPayload);
            if (completionType == "cancel")
            {
                var cancel = ProtocolMessageCodec.Deserialize<CancelMessage>(completionPayload);
                if (cancel.SessionId != _sessionId) throw new InvalidDataException("Cancel is for another session");
                phase.GrantSpent = true;
                _store.CancelSession(Guid.ParseExact(_sessionId, "N"));
                await WriteMessageAsync(tls, new CancelledMessage("cancelled", _sessionId), cancellationToken).ConfigureAwait(false);
                _status?.Invoke("Sender cancelled; incomplete files removed");
                return;
            }
            var fileComplete = ProtocolMessageCodec.Deserialize<FileCompleteMessage>(completionPayload);
            if (fileComplete.Type != "fileComplete" || fileComplete.FileId != file.FileId)
                throw new InvalidDataException("Missing file completion marker");
            var savedPath = await _store.FinalizeAsync(Guid.ParseExact(_sessionId, "N"), fileId, file.SizeBytes,
                fileComplete.Sha256, file.DisplayName,
                SaveFolder.For(file.DisplayName, _mediaToLibraries?.Invoke() ?? false, _destinationDirectory, file.Folder),
                cancellationToken, file.Folder).ConfigureAwait(false);
            firstSaved ??= savedPath;
            savedPaths.Add(savedPath);
            // Something from a device that is not paired with this PC is marked as coming from elsewhere, so SmartScreen and
            // Office warn before it runs or opens. Your own paired devices are not marked.
            if (!trusted) ZoneMark.Apply(savedPath);
            await WriteMessageAsync(tls, new AckMessage("ack", file.FileId, file.SizeBytes), cancellationToken)
                .ConfigureAwait(false);
            _progress?.Report(new TransferProgress("Receiving", file.DisplayName, completedBytes, totalBytes, 0, savedPath));
        }

        var finalPayload = await ProtocolFrameCodec.ReadAsync(tls, cancellationToken).ConfigureAwait(false);
        if (ReadType(finalPayload) == "cancel")
        {
            var cancel = ProtocolMessageCodec.Deserialize<CancelMessage>(finalPayload);
            if (cancel.SessionId != _sessionId) throw new InvalidDataException("Cancel is for another session");
            phase.GrantSpent = true;
            _store.CancelSession(Guid.ParseExact(_sessionId, "N"));
            await AcknowledgeCancelAsync(tls, cancellationToken).ConfigureAwait(false);
            return;
        }
        var complete = ProtocolMessageCodec.Deserialize<CompleteMessage>(finalPayload);
        if (complete.Type != "complete" || complete.SessionId != _sessionId || complete.CompletedFileCount != offer.Files.Count)
            throw new InvalidDataException("Transfer completion did not match the offer");
        phase.GrantSpent = true;
        _status?.Invoke($"Received {offer.Files.Count} verified file(s)");
        // Nothing to move (every file empty): no time, rather than the round trips' or the wait for Accept's.
        double? seconds = totalBytes == 0 ? 0
            : firstByteAt is { } first && lastByteAt >= first ? (lastByteAt - first) / (double)System.Diagnostics.Stopwatch.Frequency : null;
        _received?.Invoke(new ReceivedSummary(senderName, offer.Files.Count, totalBytes, trusted, firstSaved, savedPaths, seconds, movedBytes));
    }

    /// <summary>Cancels <paramref name="answer"/> when the other device closes the connection.</summary>
    /// <summary>
    /// A device that isn't paired asks first, so the direct link is only ever set up after a person said yes. The one
    /// transfer slot is held only while the question is up and given back before the link is set up.
    /// </summary>
    private async Task<string> AnswerLinkAskAsync(TcpClient client, LinkAskMessage ask, string? peerFingerprint,
        string? peerAddress, bool trusted, CancellationTokenSource idle, CancellationToken outer, Phase phase)
    {
        if (peerFingerprint is null || _turboRequested is null) return "unavailable";
        if (!trusted && _policy.RefusesStrangers) return "unavailable";
        if (!trusted && _gate.IsBlocked(peerFingerprint))
        {
            Background.AppLog.Info("Refused a link ask from a blocked device");
            return "declined";
        }
        var offer = new OfferMessage("offer", ask.SessionId, ask.Files, ask.Previews);
        ValidateOffer(offer);
        if (offer.Files.Sum(file => file.SizeBytes) > FreeSpaceBytes()) return "unavailable";
        if (trusted)
        {
            LinkGrants.Shared.Grant(peerFingerprint, offer.Files);
            return "accepted";
        }
        if (!await _transferSlot.WaitAsync(TimeSpan.Zero, outer).ConfigureAwait(false)) return "unavailable";
        phase.HoldsSlot = true;
        try
        {
            var senderName = string.IsNullOrWhiteSpace(ask.SenderName) ? "Nearby device"
                : ask.SenderName[..Math.Min(80, ask.SenderName.Length)];
            if (!_gate.TryOpen(peerAddress ?? "unknown", peerFingerprint))
            {
                _status?.Invoke($"Turned away a request from {senderName}: too many requests");
                return "declined";
            }
            _status?.Invoke($"Reviewing {offer.Files.Count} file(s) from {senderName}");
            idle.CancelAfter(Timeout.InfiniteTimeSpan);
            using var answer = CancellationTokenSource.CreateLinkedTokenSource(outer);
            var watch = WatchForDisconnectAsync(client, answer);
            var yes = false;
            try { yes = await _approve(new IncomingOffer(senderName, offer.Files, peerFingerprint, AcceptPreviews(offer.Previews, offer.Files)), answer.Token).ConfigureAwait(false); }
            catch (OperationCanceledException) when (!outer.IsCancellationRequested) { yes = false; }
            finally { _gate.Close(peerAddress ?? "unknown", yes); }
            await answer.CancelAsync().ConfigureAwait(false);
            await watch.ConfigureAwait(false);
            idle.CancelAfter(IdleLimit);
            if (!yes)
            {
                LinkGrants.Shared.End(peerFingerprint);
                return "declined";
            }
            LinkGrants.Shared.Grant(peerFingerprint, offer.Files);
            return "accepted";
        }
        finally
        {
            phase.HoldsSlot = false;
            _transferSlot.Release();
        }
    }

    private static async Task WatchForDisconnectAsync(TcpClient client, CancellationTokenSource answer)
    {
        try
        {
            while (!answer.IsCancellationRequested)
            {
                await Task.Delay(500, answer.Token).ConfigureAwait(false);
                // Readable with nothing to read means the other end has gone.
                if (client.Client.Poll(0, SelectMode.SelectRead) && client.Client.Available == 0)
                {
                    await answer.CancelAsync().ConfigureAwait(false);
                    return;
                }
            }
        }
        catch (Exception error) when (error is OperationCanceledException or ObjectDisposedException or SocketException) { }
    }

    /// <summary>Room left where received files are saved, with a small margin. Unknown space counts as enough.</summary>
    private long FreeSpaceBytes()
    {
        try
        {
            var root = Path.GetPathRoot(_destinationDirectory);
            return string.IsNullOrEmpty(root) ? long.MaxValue : Math.Max(0, new DriveInfo(root).AvailableFreeSpace - 64L * 1024 * 1024);
        }
        catch (Exception error) when (error is IOException or ArgumentException or UnauthorizedAccessException)
        {
            return long.MaxValue;
        }
    }

    internal static string PairingCode(string sessionId, string fingerprint)
    {
        var bytes = SHA256.HashData(Encoding.UTF8.GetBytes($"{sessionId}:{fingerprint}"));
        var number = System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(bytes.AsSpan(0, sizeof(uint))) % 1_000_000;
        return number.ToString("D6", System.Globalization.CultureInfo.InvariantCulture);
    }

    /// <summary>The offer's previews that are safe to show. Never fails the offer.</summary>
    private static IReadOnlyList<OfferPreview> AcceptPreviews(System.Text.Json.JsonElement? previews, IReadOnlyList<TransferFile> files)
    {
        try { return OfferPreviews.Accept(OfferPreviews.Read(previews), files.Select(file => file.DisplayName)); }
        catch (Exception error) when (error is InvalidOperationException or ArgumentException) { return []; }
    }

    private static void ValidateOffer(OfferMessage offer)
    {
        if (offer.Type != "offer" || offer.Files is null || offer.Files.Count is < 1 or > 10_000)
            throw new InvalidDataException("Invalid file offer");
        var ids = new HashSet<string>(StringComparer.Ordinal);
        foreach (var file in offer.Files)
        {
            if (!Guid.TryParseExact(file.FileId, "N", out _) || !ids.Add(file.FileId) || file.SizeBytes < 0 ||
                string.IsNullOrWhiteSpace(file.DisplayName) || file.DisplayName.Length > 240 ||
                file.DisplayName.Any(char.IsControl))
                throw new InvalidDataException("Invalid file metadata");
        }
    }

    private static async Task<T> ReadMessageAsync<T>(Stream stream, CancellationToken cancellationToken)
    {
        var payload = await ProtocolFrameCodec.ReadAsync(stream, cancellationToken).ConfigureAwait(false);
        return ProtocolMessageCodec.Deserialize<T>(payload);
    }

    private static Task WriteMessageAsync<T>(Stream stream, T message, CancellationToken cancellationToken) =>
        ProtocolFrameCodec.WriteAsync(stream, ProtocolMessageCodec.Serialize(message), cancellationToken);

    private static string ReadType(byte[] payload)
    {
        using var document = JsonDocument.Parse(payload);
        return document.RootElement.TryGetProperty("type", out var property) && property.ValueKind == JsonValueKind.String
            ? property.GetString() ?? "" : "";
    }

    private async Task AcknowledgeCancelAsync(Stream tls, CancellationToken cancellationToken)
    {
        _status?.Invoke("Sender cancelled; incomplete files removed");
        try
        {
            await WriteMessageAsync(tls, new CancelledMessage("cancelled", _sessionId), cancellationToken)
                .ConfigureAwait(false);
        }
        catch (IOException) { }
    }

    private static long Rate(long bytes, long elapsedMilliseconds) =>
        elapsedMilliseconds <= 0 ? 0 : bytes * 1000 / elapsedMilliseconds;

    private static string SafeMessage(Exception error) =>
        string.IsNullOrWhiteSpace(error.Message) ? error.GetType().Name :
            error.InnerException is null ? error.Message : $"{error.Message} ({error.InnerException.Message})";

    internal sealed record Ipv4InterfaceCandidate(NetworkInterfaceType Type, IPAddress Address, bool HasGateway);

    internal static IPAddress SelectLocalIpv4Address(IEnumerable<Ipv4InterfaceCandidate> candidates)
    {
        var address = candidates
            .Where(candidate => candidate.HasGateway &&
                                (candidate.Type is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet) &&
                                candidate.Address.AddressFamily == AddressFamily.InterNetwork &&
                                !IPAddress.IsLoopback(candidate.Address) &&
                                !candidate.Address.ToString().StartsWith("169.254.", StringComparison.Ordinal))
            .OrderByDescending(candidate => candidate.Type == NetworkInterfaceType.Wireless80211)
            .Select(candidate => candidate.Address)
            .FirstOrDefault();
        return address ?? throw new InvalidOperationException("Connect this PC to Wi-Fi before starting Receive mode");
    }

    internal static IPAddress GetLocalIpv4Address() => SelectLocalIpv4Address(
        NetworkInterface.GetAllNetworkInterfaces()
            .Where(network => network.OperationalStatus == OperationalStatus.Up)
            .SelectMany(network => network.GetIPProperties().UnicastAddresses
                .Select(address => new Ipv4InterfaceCandidate(
                    network.NetworkInterfaceType,
                    address.Address,
                    network.GetIPProperties().GatewayAddresses.Count > 0))));
}
