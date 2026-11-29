using System.IO;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json.Serialization;
using FastShare.Protocol;

namespace FastShare.Windows.Networking;

/// <summary>Receiver details the phone reports after it joins the Turbo link.</summary>
public sealed record TurboReceiver(
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("sessionId")] string SessionId,
    [property: JsonPropertyName("address")] string Address,
    [property: JsonPropertyName("port")] int Port,
    [property: JsonPropertyName("receiverSessionId")] string ReceiverSessionId,
    [property: JsonPropertyName("fingerprint")] string Fingerprint,
    [property: JsonPropertyName("name")] string Name);

internal sealed record TurboAck(
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("sessionId")] string SessionId);

/// <summary>
/// One-shot pinned-TLS listener used when the PC sends to the phone. The phone scans the
/// PC's QR code (which carries this listener's certificate fingerprint), joins the link,
/// starts its receiver, and reports its address here. The PC then connects as the sender.
/// </summary>
public sealed class TurboRendezvous : IAsyncDisposable
{
    public const int Port = 39772;
    private readonly TcpListener _listener = new(IPAddress.Any, Port);
    private readonly DeviceIdentity _identity;
    private readonly bool _ownsIdentity;
    private X509Certificate2 _certificate => _identity.Certificate;

    /// <summary>For a paired phone, the PC's own identity and a session both sides derive, so no code is needed.</summary>
    public TurboRendezvous(DeviceIdentity? identity = null, string? sessionId = null)
    {
        _ownsIdentity = identity is null;
        _identity = identity ?? DeviceIdentity.CreateEphemeral();
        SessionId = sessionId ?? Guid.NewGuid().ToString("N");
    }

    public string SessionId { get; }
    public string Fingerprint => _identity.Fingerprint;

    public void Start() => _listener.Start(4);

    public async Task<TurboReceiver> WaitForPhoneAsync(CancellationToken cancellationToken)
    {
        while (true)
        {
            using var client = await _listener.AcceptTcpClientAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                await using var tls = new SslStream(client.GetStream(), leaveInnerStreamOpen: false);
                await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
                {
                    ServerCertificate = _certificate,
                    EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                    CertificateRevocationCheckMode = X509RevocationMode.NoCheck,
                }, cancellationToken).ConfigureAwait(false);
                var payload = await ProtocolFrameCodec.ReadAsync(tls, cancellationToken).ConfigureAwait(false);
                var receiver = ProtocolMessageCodec.Deserialize<TurboReceiver>(payload);
                if (receiver.Type != "turboReceiver" || receiver.SessionId != SessionId ||
                    !IPAddress.TryParse(receiver.Address, out _) || receiver.Port is < 1 or > 65535 ||
                    !Guid.TryParseExact(receiver.ReceiverSessionId, "N", out _) || receiver.Fingerprint.Length != 64)
                    throw new InvalidDataException("Invalid Turbo receiver message");
                var ack = ProtocolMessageCodec.Serialize(new TurboAck("turboAck", SessionId));
                await ProtocolFrameCodec.WriteAsync(tls, ack, cancellationToken).ConfigureAwait(false);
                await tls.FlushAsync(cancellationToken).ConfigureAwait(false);
                return receiver;
            }
            catch (Exception error) when (error is IOException or AuthenticationException or InvalidDataException or ArgumentException)
            {
                // Ignore a bad or unrelated connection and keep waiting for the phone.
            }
        }
    }

    public ValueTask DisposeAsync()
    {
        _listener.Stop();
        if (_ownsIdentity) _identity.Dispose();
        return ValueTask.CompletedTask;
    }
}
