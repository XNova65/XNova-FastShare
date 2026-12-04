using System.IO;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json.Serialization;
using FastShare.Protocol;

namespace FastShare.Windows.Networking;

public sealed record PairingRequest(string PeerName, string Code, string PeerFingerprint);

public sealed record PairCommitMessage(
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("commit")] string Commit,
    [property: JsonPropertyName("name")] string Name);
public sealed record PairNonceMessage(
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("nonce")] string Nonce,
    [property: JsonPropertyName("name")] string? Name = null);
public sealed record PairConfirmMessage(
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("accepted")] bool Accepted);
public sealed record UnpairMessage([property: JsonPropertyName("type")] string Type);

/// <summary>
/// Pairs two devices with a code the user compares on both screens. The first device commits to
/// its random value before seeing the other's, so an attacker in the middle cannot search for two
/// connections that happen to show the same code. Both devices must confirm, or neither saves.
/// </summary>
public static class Pairing
{
    private static readonly TimeSpan Limit = TimeSpan.FromMinutes(2);

    public static string NewNonce() => Convert.ToHexString(RandomNumberGenerator.GetBytes(32)).ToLowerInvariant();

    public static string Commit(string nonce) =>
        Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes("fastshare-commit-v1|" + nonce))).ToLowerInvariant();

    public static string Code(string initiatorFingerprint, string responderFingerprint, string initiatorNonce, string responderNonce)
    {
        var bytes = SHA256.HashData(Encoding.UTF8.GetBytes(
            $"fastshare-pair-v1|{initiatorFingerprint}|{responderFingerprint}|{initiatorNonce}|{responderNonce}"));
        var number = System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(bytes) % 1_000_000;
        return number.ToString("D6", System.Globalization.CultureInfo.InvariantCulture);
    }

    public static async Task<bool> InitiateAsync(NearbyPeer peer, DeviceIdentity identity, TrustStore trust, string name,
        Func<PairingRequest, CancellationToken, Task<bool>> confirm, CancellationToken cancellationToken)
    {
        using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        window.CancelAfter(Limit);
        using var client = await ConnectAsync(peer.Address, peer.Port, window.Token).ConfigureAwait(false);
        await using var tls = await AuthenticateAsync(client, peer.CertificateFingerprint, identity, window.Token).ConfigureAwait(false);
        var nonce = NewNonce();
        await WriteAsync(tls, new PairCommitMessage("pairCommit", Commit(nonce), name), window.Token).ConfigureAwait(false);
        var reply = await ReadAsync<PairNonceMessage>(tls, window.Token).ConfigureAwait(false);
        if (reply.Type != "pairNonce" || !IsNonce(reply.Nonce)) throw new InvalidDataException("That device did not accept pairing");
        await WriteAsync(tls, new PairNonceMessage("pairReveal", nonce), window.Token).ConfigureAwait(false);
        var peerName = CleanName(reply.Name, peer.DisplayName);
        var code = Code(identity.Fingerprint, peer.CertificateFingerprint, nonce, reply.Nonce);
        if (!await ExchangeDecisionAsync(tls, () => confirm(new PairingRequest(peerName, code, peer.CertificateFingerprint), window.Token), window.Token).ConfigureAwait(false))
            return false;
        trust.Add(peer.CertificateFingerprint, peerName, peer.Address, peer.Port,
            LinkKeys.Secret(identity.Fingerprint, peer.CertificateFingerprint, nonce, reply.Nonce));
        return true;
    }

    internal static async Task<bool> RespondAsync(Stream tls, PairCommitMessage commit, string peerFingerprint, string? peerAddress,
        DeviceIdentity identity, TrustStore trust, string name,
        Func<PairingRequest, CancellationToken, Task<bool>> confirm, CancellationToken cancellationToken)
    {
        using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        window.CancelAfter(Limit);
        var nonce = NewNonce();
        await WriteAsync(tls, new PairNonceMessage("pairNonce", nonce, name), window.Token).ConfigureAwait(false);
        var reveal = await ReadAsync<PairNonceMessage>(tls, window.Token).ConfigureAwait(false);
        if (reveal.Type != "pairReveal" || !IsNonce(reveal.Nonce) ||
            !CryptographicOperations.FixedTimeEquals(Encoding.ASCII.GetBytes(Commit(reveal.Nonce)), Encoding.ASCII.GetBytes(commit.Commit)))
            throw new InvalidDataException("Pairing check failed");
        var peerName = CleanName(commit.Name, "Device");
        var code = Code(peerFingerprint, identity.Fingerprint, reveal.Nonce, nonce);
        if (!await ExchangeDecisionAsync(tls, () => confirm(new PairingRequest(peerName, code, peerFingerprint), window.Token), window.Token).ConfigureAwait(false))
            return false;
        trust.Add(peerFingerprint, peerName, peerAddress, LanTransferServer.DefaultPort,
            LinkKeys.Secret(peerFingerprint, identity.Fingerprint, reveal.Nonce, nonce));
        return true;
    }

    /// <summary>Removes this device from the other device too, if it can be reached. The local removal always happens.</summary>
    public static async Task UnpairAsync(TrustedDevice device, DeviceIdentity identity, TrustStore trust, CancellationToken cancellationToken)
    {
        trust.Remove(device.Fingerprint);
        if (device.Address is null) return;
        try
        {
            using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            window.CancelAfter(TimeSpan.FromSeconds(6));
            using var client = await ConnectAsync(device.Address, device.Port, window.Token).ConfigureAwait(false);
            await using var tls = await AuthenticateAsync(client, device.Fingerprint, identity, window.Token).ConfigureAwait(false);
            await WriteAsync(tls, new UnpairMessage("unpair"), window.Token).ConfigureAwait(false);
            await ProtocolFrameCodec.ReadAsync(tls, window.Token).ConfigureAwait(false);
        }
        catch (Exception error) when (error is IOException or SocketException or OperationCanceledException or AuthenticationException or InvalidDataException) { }
    }

    /// <summary>Connects and proves this device's identity while checking the other device's.</summary>
    internal static async Task<SslStream> AuthenticateAsync(TcpClient client, string fingerprint, DeviceIdentity? identity, CancellationToken cancellationToken)
    {
        var pin = LanTransferClient.NormalizeFingerprint(fingerprint);
        var tls = new SslStream(client.GetStream(), leaveInnerStreamOpen: false,
            (_, certificate, _, _) => LanTransferClient.IsPinnedCertificate(certificate, pin));
        await tls.AuthenticateAsClientAsync(ClientOptions(identity), cancellationToken).ConfigureAwait(false);
        return tls;
    }

    internal static SslClientAuthenticationOptions ClientOptions(DeviceIdentity? identity) => new()
    {
        TargetHost = "FastShare Device",
        EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
        CertificateRevocationCheckMode = X509RevocationMode.NoCheck,
        ClientCertificates = identity is null ? null : new X509CertificateCollection { identity.Certificate },
        LocalCertificateSelectionCallback = identity is null ? null : (_, _, _, _, _) => identity.Certificate,
    };

    private static async Task<TcpClient> ConnectAsync(string address, int port, CancellationToken cancellationToken)
    {
        var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
        try
        {
            await client.ConnectAsync(IPAddress.Parse(address), port, cancellationToken).ConfigureAwait(false);
            return client;
        }
        catch
        {
            client.Dispose();
            throw;
        }
    }

    private static async Task<bool> ExchangeDecisionAsync(Stream tls, Func<Task<bool>> confirm, CancellationToken cancellationToken)
    {
        var accepted = await confirm().ConfigureAwait(false);
        await WriteAsync(tls, new PairConfirmMessage("pairConfirm", accepted), cancellationToken).ConfigureAwait(false);
        if (!accepted) return false;
        try
        {
            var other = await ReadAsync<PairConfirmMessage>(tls, cancellationToken).ConfigureAwait(false);
            return other.Type == "pairConfirm" && other.Accepted;
        }
        catch (IOException)
        {
            // A side that declines sends its "no" and hangs up at once; our own "yes" landing after that can reset the
            // connection before the "no" is read. Either way the other side didn't confirm, so nothing is saved.
            return false;
        }
    }

    private static bool IsNonce(string? value) => value is { Length: 64 } && value.All(Uri.IsHexDigit);

    private static string CleanName(string? value, string fallback)
    {
        var clean = new string((value ?? "").Where(character => !char.IsControl(character)).Take(80).ToArray()).Trim();
        return clean.Length == 0 ? fallback : clean;
    }

    private static Task WriteAsync<T>(Stream stream, T message, CancellationToken cancellationToken) =>
        ProtocolFrameCodec.WriteAsync(stream, ProtocolMessageCodec.Serialize(message), cancellationToken);

    private static async Task<T> ReadAsync<T>(Stream stream, CancellationToken cancellationToken) =>
        ProtocolMessageCodec.Deserialize<T>(await ProtocolFrameCodec.ReadAsync(stream, cancellationToken).ConfigureAwait(false));
}
