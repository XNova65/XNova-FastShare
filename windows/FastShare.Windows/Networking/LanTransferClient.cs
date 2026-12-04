using System.Buffers;
using System.IO;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using FastShare.Protocol;

namespace FastShare.Windows.Networking;

public sealed record TransferResult(int FileCount, long TotalBytes, string ComparisonCode);

/// <summary>Streams selected files to a pinned receiver using bounded memory.</summary>
public sealed class LanTransferClient
{
    private const int IoBufferSize = 1024 * 1024;
    private readonly DeviceIdentity? _identity;

    public LanTransferClient(DeviceIdentity? identity = null) => _identity = identity;

    private volatile bool _handOff;

    /// <summary>Bytes the receiver has confirmed or been sent so far, for deciding whether a switch pays off.</summary>
    public long RemainingBytes { get; private set; } = long.MaxValue;

    /// <summary>
    /// Moves the rest of this transfer to a faster link: after the current chunk the receiver is told to keep
    /// what arrived, and <see cref="SendAsync"/> ends with <see cref="TransferMovedException"/>.
    /// </summary>
    public void RequestHandOff() => _handOff = true;

    /// <summary>
    /// For a device that isn't paired: asks over the shared Wi-Fi whether these files are wanted, so the direct link
    /// is only set up after a yes. Waits as long as their prompt stays up. An older FastShare reads as Unavailable.
    /// </summary>
    public async Task<LinkAnswer> AskFirstAsync(string host, int port, string sessionId, string expectedFingerprint,
        string senderName, IReadOnlyList<string> filePaths, IReadOnlyList<string> fileIds,
        CancellationToken cancellationToken = default, IReadOnlyDictionary<string, string>? folders = null)
    {
        var pinnedFingerprint = NormalizeFingerprint(expectedFingerprint);
        var manifest = Manifest(filePaths, fileIds, folders);
        var previews = OfferPreviewMaker.Start(filePaths, pinnedFingerprint);
        using var wait = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        wait.CancelAfter(TimeSpan.FromSeconds(135));
        try
        {
            using var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
            await client.ConnectAsync(host, port, wait.Token).ConfigureAwait(false);
            await using var tls = new SslStream(client.GetStream(), leaveInnerStreamOpen: false,
                (_, certificate, _, _) => IsPinnedCertificate(certificate, pinnedFingerprint));
            await tls.AuthenticateAsClientAsync(Pairing.ClientOptions(_identity), wait.Token).ConfigureAwait(false);
            var pictures = OfferPreviewMaker.Field(await previews.ReadyAsync().ConfigureAwait(false),
                field => new LinkAskMessage("linkAsk", sessionId, senderName, manifest, field));
            await WriteMessageAsync(tls, new LinkAskMessage("linkAsk", sessionId, senderName, manifest, pictures), wait.Token)
                .ConfigureAwait(false);
            var reply = await ReadMessageAsync<LinkAnswerMessage>(tls, wait.Token).ConfigureAwait(false);
            return reply.Type != "linkAnswer" ? LinkAnswer.Unavailable : reply.Answer switch
            {
                "accepted" => LinkAnswer.Accepted,
                "declined" => LinkAnswer.Declined,
                _ => LinkAnswer.Unavailable,
            };
        }
        catch (Exception error) when (!cancellationToken.IsCancellationRequested &&
            error is IOException or SocketException or OperationCanceledException or ArgumentException
                or InvalidDataException or System.Security.Authentication.AuthenticationException)
        {
            Background.AppLog.Info($"Phase: asking first didn't work ({error.GetType().Name}); offering over Wi-Fi");
            return LinkAnswer.Unavailable;
        }
    }

    private static TransferFile[] Manifest(IReadOnlyList<string> filePaths, IReadOnlyList<string> fileIds,
        IReadOnlyDictionary<string, string>? folders) => filePaths.Select((path, index) =>
    {
        var file = new FileInfo(path);
        if (!file.Exists) throw new FileNotFoundException("Selected source file no longer exists", path);
        return new TransferFile(fileIds[index], file.Name, MimeFromExtension(file.Extension), file.Length,
            Folder: folders is not null && folders.TryGetValue(path, out var folder) ? folder : null);
    }).ToArray();

    public async Task<TransferResult> SendAsync(
        string host,
        int port,
        string sessionId,
        string expectedFingerprint,
        string senderName,
        IReadOnlyList<string> filePaths,
        IReadOnlyList<string> fileIds,
        Func<string, CancellationToken, Task<bool>> verifyComparisonCode,
        IProgress<TransferProgress>? progress = null,
        CancellationToken cancellationToken = default,
        IReadOnlyDictionary<string, string>? folders = null)
    {
        if (!Guid.TryParseExact(sessionId, "N", out _)) throw new ArgumentException("Invalid receiver session ID", nameof(sessionId));
        if (filePaths.Count is < 1 or > 10_000) throw new ArgumentException("Choose between 1 and 10,000 files", nameof(filePaths));
        if (fileIds.Count != filePaths.Count || fileIds.Any(value => !Guid.TryParseExact(value, "N", out _)))
            throw new ArgumentException("Each selected file needs a stable file ID", nameof(fileIds));
        var pinnedFingerprint = NormalizeFingerprint(expectedFingerprint);
        var manifest = Manifest(filePaths, fileIds, folders);
        var previews = OfferPreviewMaker.Start(filePaths, pinnedFingerprint);

        using var busy = Background.PowerProfile.Busy();
        using var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true, ReceiveBufferSize = 4 * 1024 * 1024, SendBufferSize = 4 * 1024 * 1024 };
        await client.ConnectAsync(host, port, cancellationToken).ConfigureAwait(false);
        DetectDeadPeer(client.Client);
        await using var tls = new SslStream(client.GetStream(), leaveInnerStreamOpen: false,
            (_, certificate, _, _) => IsPinnedCertificate(certificate, pinnedFingerprint));
        await tls.AuthenticateAsClientAsync(Pairing.ClientOptions(_identity), cancellationToken).ConfigureAwait(false);

        var comparisonCode = LanTransferServer.PairingCode(sessionId, pinnedFingerprint);
        if (!await verifyComparisonCode(comparisonCode, cancellationToken).ConfigureAwait(false))
            throw new OperationCanceledException("Pairing code was not confirmed", cancellationToken);

        await WriteMessageAsync(tls, new HelloMessage("hello", ProtocolVersion.Current, sessionId,
            Guid.NewGuid().ToString("N"), senderName), cancellationToken).ConfigureAwait(false);
        var helloAck = await ReadMessageAsync<HelloAckMessage>(tls, cancellationToken).ConfigureAwait(false);
        if (helloAck.Type != "helloAck" || helloAck.ProtocolVersion != ProtocolVersion.Current || helloAck.SessionId != sessionId)
            throw new InvalidDataException("Receiver did not accept this session");

        var offer = new OfferMessage("offer", sessionId, manifest, OfferPreviewMaker.Field(
            await previews.ReadyAsync().ConfigureAwait(false), field => new OfferMessage("offer", sessionId, manifest, field)));
        await WriteMessageAsync(tls, offer, cancellationToken).ConfigureAwait(false);
        var decision = await ReadMessageAsync<DecisionMessage>(tls, cancellationToken).ConfigureAwait(false);
        if (decision.Type != "decision" || decision.SessionId != sessionId)
            throw new InvalidDataException("Invalid receiver decision");
        if (!decision.Accepted) throw new InvalidOperationException(decision.Reason ?? "Receiver declined the transfer");

        var bodyOpen = false;
        try
        {
        var resume = await ReadMessageAsync<ResumeMessage>(tls, cancellationToken).ConfigureAwait(false);
        if (resume.Type != "resume" || resume.SessionId != sessionId || resume.Files.Count != manifest.Length)
            throw new InvalidDataException("Invalid receiver resume status");

        var offsets = new Dictionary<string, long>(StringComparer.Ordinal);
        foreach (var offset in resume.Files)
        {
            var file = manifest.SingleOrDefault(item => item.FileId == offset.FileId)
                ?? throw new InvalidDataException("Receiver requested an unknown file");
            if (offset.OffsetBytes < 0 || offset.OffsetBytes > file.SizeBytes || !offsets.TryAdd(offset.FileId, offset.OffsetBytes))
                throw new InvalidDataException("Receiver returned an invalid resume offset");
        }

        var total = manifest.Sum(file => file.SizeBytes);
        long completed = offsets.Values.Sum();
        RemainingBytes = total - completed;
        for (var index = 0; index < manifest.Length; index++)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var metadata = manifest[index];
            var sourcePath = filePaths[index];
            var offset = offsets[metadata.FileId];
            var currentInfo = new FileInfo(sourcePath);
            if (!currentInfo.Exists || currentInfo.Length != metadata.SizeBytes)
                throw new IOException($"{metadata.DisplayName} changed after selection");

            await WriteMessageAsync(tls, new FileStartMessage("fileStart", metadata.FileId, offset,
                metadata.SizeBytes - offset), CancellationToken.None).ConfigureAwait(false);
            bodyOpen = true;
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            await using var source = new FileStream(sourcePath, FileMode.Open, FileAccess.Read, FileShare.Read,
                IoBufferSize, FileOptions.Asynchronous | FileOptions.SequentialScan);
            var buffer = ArrayPool<byte>.Shared.Rent(IoBufferSize);
            try
            {
                long hashedPrefix = 0;
                while (hashedPrefix < offset)
                {
                    var wanted = (int)Math.Min(buffer.Length, offset - hashedPrefix);
                    var read = await source.ReadAsync(buffer.AsMemory(0, wanted), cancellationToken).ConfigureAwait(false);
                    if (read == 0) throw new EndOfStreamException("Source ended before the resume offset");
                    hash.AppendData(buffer, 0, read);
                    hashedPrefix += read;
                }

                var remaining = metadata.SizeBytes - offset;
                var lastTick = Environment.TickCount64;
                var lastBytes = completed;
                // The bytes start now: the done screen times the transfer from this report, not from the first 200 ms one.
                progress?.Report(new TransferProgress("Sending", metadata.DisplayName, completed, total, 0));
                while (remaining > 0)
                {
                    cancellationToken.ThrowIfCancellationRequested();
                    var wanted = (int)Math.Min(buffer.Length, remaining);
                    var read = await source.ReadAsync(buffer.AsMemory(0, wanted), cancellationToken).ConfigureAwait(false);
                    if (read == 0) throw new EndOfStreamException("Source changed while sending");
                    hash.AppendData(buffer, 0, read);
                    await FileChunkCodec.WriteAsync(tls, buffer.AsMemory(0, read), CancellationToken.None).ConfigureAwait(false);
                    remaining -= read;
                    completed += read;
                    RemainingBytes = total - completed;
                    if (_handOff)
                    {
                        await FileChunkCodec.WriteTerminatorAsync(tls, CancellationToken.None).ConfigureAwait(false);
                        await WriteMessageAsync(tls, new CancelMessage("handoff", sessionId, "link"), CancellationToken.None).ConfigureAwait(false);
                        await tls.FlushAsync(CancellationToken.None).ConfigureAwait(false);
                        throw new TransferMovedException(completed);
                    }
                    var now = Environment.TickCount64;
                    if (now - lastTick >= 200)
                    {
                        progress?.Report(new TransferProgress("Sending", metadata.DisplayName, completed, total,
                            Rate(completed - lastBytes, now - lastTick)));
                        lastTick = now;
                        lastBytes = completed;
                    }
                }
                await FileChunkCodec.WriteTerminatorAsync(tls, CancellationToken.None).ConfigureAwait(false);
                await tls.FlushAsync(CancellationToken.None).ConfigureAwait(false);
                bodyOpen = false;
            }
            finally { ArrayPool<byte>.Shared.Return(buffer); }

            var digest = Convert.ToHexString(hash.GetHashAndReset()).ToLowerInvariant();
            cancellationToken.ThrowIfCancellationRequested();
            await WriteMessageAsync(tls, new FileCompleteMessage("fileComplete", metadata.FileId, digest), cancellationToken)
                .ConfigureAwait(false);
            var ack = await ReadMessageAsync<AckMessage>(tls, cancellationToken).ConfigureAwait(false);
            if (ack.Type != "ack" || ack.FileId != metadata.FileId || ack.VerifiedBytes != metadata.SizeBytes)
                throw new InvalidDataException("Receiver did not verify the completed file");
            progress?.Report(new TransferProgress("Sending", metadata.DisplayName, completed, total, 0));
        }

        cancellationToken.ThrowIfCancellationRequested();
        await WriteMessageAsync(tls, new CompleteMessage("complete", sessionId, manifest.Length), cancellationToken)
            .ConfigureAwait(false);
        return new TransferResult(manifest.Length, total, comparisonCode);
        }
        catch (OperationCanceledException)
        {
            try
            {
                if (bodyOpen) await FileChunkCodec.WriteTerminatorAsync(tls, CancellationToken.None).ConfigureAwait(false);
                await WriteMessageAsync(tls, new CancelMessage("cancel", sessionId, "user"), CancellationToken.None).ConfigureAwait(false);
                await tls.FlushAsync(CancellationToken.None).ConfigureAwait(false);
            }
            catch (Exception) { }
            throw;
        }
    }

    /// <summary>
    /// Expands dropped or chosen paths into files. Files inside a folder keep their place in it,
    /// so the receiver recreates the same folder structure.
    /// </summary>
    public static (List<string> Files, Dictionary<string, string> Folders) ExpandSelection(IEnumerable<string> paths)
    {
        var files = new List<string>();
        var folders = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var raw in paths)
        {
            var path = Path.GetFullPath(raw);
            if (File.Exists(path))
            {
                files.Add(path);
                continue;
            }
            if (!Directory.Exists(path)) continue;
            var root = Path.GetDirectoryName(path.TrimEnd(Path.DirectorySeparatorChar)) ?? path;
            foreach (var file in Directory.EnumerateFiles(path, "*", new EnumerationOptions
                     { RecurseSubdirectories = true, IgnoreInaccessible = true, AttributesToSkip = FileAttributes.System }))
            {
                files.Add(file);
                var relative = Path.GetRelativePath(root, Path.GetDirectoryName(file)!).Replace('\\', '/');
                folders[file] = relative;
            }
        }
        return (files, folders);
    }

    internal static bool IsPinnedCertificate(X509Certificate? certificate, string expectedFingerprint)
    {
        if (certificate is null) return false;
        using var cert = certificate as X509Certificate2 ?? new X509Certificate2(certificate);
        var actual = Convert.ToHexString(SHA256.HashData(cert.RawData)).ToLowerInvariant();
        return CryptographicOperations.FixedTimeEquals(Encoding.ASCII.GetBytes(actual), Encoding.ASCII.GetBytes(expectedFingerprint));
    }

    internal static string NormalizeFingerprint(string fingerprint)
    {
        var normalized = fingerprint.Replace(":", "", StringComparison.Ordinal).Trim().ToLowerInvariant();
        if (normalized.Length != 64 || normalized.Any(character => !Uri.IsHexDigit(character)))
            throw new ArgumentException("Enter the receiver certificate SHA-256 fingerprint", nameof(fingerprint));
        return normalized;
    }

    private static string MimeFromExtension(string extension)
    {
        var known = extension.ToLowerInvariant() switch
        {
            ".jpg" or ".jpeg" => "image/jpeg",
            ".png" => "image/png",
            ".gif" => "image/gif",
            ".webp" => "image/webp",
            ".heic" => "image/heic",
            ".heif" => "image/heif",
            ".bmp" => "image/bmp",
            ".svg" => "image/svg+xml",
            ".mp4" or ".m4v" => "video/mp4",
            ".mov" => "video/quicktime",
            ".mkv" => "video/x-matroska",
            ".webm" => "video/webm",
            ".avi" => "video/x-msvideo",
            ".mp3" => "audio/mpeg",
            ".m4a" => "audio/mp4",
            ".wav" => "audio/x-wav",
            ".flac" => "audio/flac",
            ".ogg" or ".opus" => "audio/ogg",
            ".pdf" => "application/pdf",
            ".zip" => "application/zip",
            ".txt" or ".log" => "text/plain",
            ".csv" => "text/csv",
            ".json" => "application/json",
            ".apk" => "application/vnd.android.package-archive",
            ".docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ".xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            ".pptx" => "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            _ => null,
        };
        if (known is not null) return known;
        // Anything else: ask Windows what it calls this type.
        try
        {
            if (OperatingSystem.IsWindows() && extension.Length > 1)
            {
                using var key = Microsoft.Win32.Registry.ClassesRoot.OpenSubKey(extension);
                if (key?.GetValue("Content Type") is string type && type.Contains('/') && type.Length <= 100) return type;
            }
        }
        catch (Exception error) when (error is System.Security.SecurityException or IOException or UnauthorizedAccessException) { }
        return "application/octet-stream";
    }

    /// <summary>
    /// A receiver that vanishes without closing the connection (its Wi-Fi moved, it was killed) would leave
    /// reads and writes waiting forever. Keepalives end a silent connection in ~16 s, and unacknowledged data
    /// gives up after 20 s, so the send fails and can be retried instead of hanging. A live receiver answers
    /// keepalives on its own, so waiting for someone to tap Accept is unaffected.
    /// </summary>
    internal static void DetectDeadPeer(Socket socket)
    {
        try
        {
            socket.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.KeepAlive, true);
            socket.SetSocketOption(SocketOptionLevel.Tcp, SocketOptionName.TcpKeepAliveTime, 10);
            socket.SetSocketOption(SocketOptionLevel.Tcp, SocketOptionName.TcpKeepAliveInterval, 2);
            socket.SetSocketOption(SocketOptionLevel.Tcp, SocketOptionName.TcpKeepAliveRetryCount, 3);
            if (OperatingSystem.IsWindows()) socket.SetSocketOption(SocketOptionLevel.Tcp, (SocketOptionName)5 /* TCP_MAXRT */, 20);
        }
        catch (SocketException) { }
    }

    private static long Rate(long bytes, long elapsedMilliseconds) => elapsedMilliseconds <= 0 ? 0 : bytes * 1000 / elapsedMilliseconds;

    private static Task WriteMessageAsync<T>(Stream stream, T message, CancellationToken cancellationToken) =>
        ProtocolFrameCodec.WriteAsync(stream, ProtocolMessageCodec.Serialize(message), CancellationToken.None);

    private static async Task<T> ReadMessageAsync<T>(Stream stream, CancellationToken cancellationToken)
    {
        var pendingRead = ProtocolFrameCodec.ReadAsync(stream, CancellationToken.None);
        var payload = await pendingRead.WaitAsync(cancellationToken).ConfigureAwait(false);
        return ProtocolMessageCodec.Deserialize<T>(payload);
    }
}

/// <summary>The send moved to a faster link part-way; the receiver kept what arrived.</summary>
public sealed class TransferMovedException(long sentBytes) : IOException("Moved to the direct link")
{
    public long SentBytes { get; } = sentBytes;
}
