using System.IO;
using System.Net;
using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>A device that isn't paired asks first, over real TLS connections to a real receiver.</summary>
public sealed class LinkAskFlowTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "fs-ask-" + Guid.NewGuid().ToString("N"));
    private int _prompts;
    private bool _answer = true;
    private int _links;
    private string? _linkFor;

    public LinkAskFlowTests() => Directory.CreateDirectory(_root);

    public void Dispose()
    {
        try { Directory.Delete(_root, true); } catch (IOException) { }
    }

    private LanTransferServer Receiver(ReceivePolicy? policy = null) => new(Path.Combine(_root, "partial"),
        Path.Combine(_root, "out"),
        (_, _) => { Interlocked.Increment(ref _prompts); return Task.FromResult(_answer); },
        bindAddressOverride: IPAddress.Loopback, port: 0, trust: new TrustStore(), policy: policy,
        turboRequested: (_, request, _) =>
        {
            Interlocked.Increment(ref _links);
            _linkFor = request.AcceptedStranger;
            return Task.FromResult<string?>("fastshare://link");
        });

    private string[] Source(string name, int bytes)
    {
        var path = Path.Combine(_root, name);
        File.WriteAllBytes(path, new byte[bytes]);
        return [path];
    }

    private static Task<bool> Yes(string _, CancellationToken __) => Task.FromResult(true);

    [Fact]
    public async Task OneAcceptCoversTheFilesThatWereShownAndOnlyOnce()
    {
        await using var server = Receiver();
        var session = await server.StartAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();
        var files = Source("photo.jpg", 3_000_000);
        string[] ids = [Guid.NewGuid().ToString("N")];

        var answer = await new LanTransferClient(stranger).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Redmi", files, ids);
        Assert.Equal(LinkAnswer.Accepted, answer);
        Assert.Equal(1, _prompts);

        var sent = await new LanTransferClient(stranger).SendAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Redmi", files, ids, Yes);
        Assert.Equal(3_000_000, sent.TotalBytes);
        Assert.Equal(1, _prompts);          // not asked a second time

        // The permission is spent: the next transfer asks again.
        await new LanTransferClient(stranger).SendAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Redmi", files, [Guid.NewGuid().ToString("N")], Yes);
        Assert.Equal(2, _prompts);
    }

    [Fact]
    public async Task OtherFilesThanTheAcceptedOnesAreAskedAbout()
    {
        await using var server = Receiver();
        var session = await server.StartAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();
        string[] ids = [Guid.NewGuid().ToString("N")];
        await new LanTransferClient(stranger).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Redmi", Source("photo.jpg", 1_000), ids);
        _answer = false;

        await Assert.ThrowsAnyAsync<Exception>(() => new LanTransferClient(stranger).SendAsync("127.0.0.1", session.Port,
            session.SessionId, session.CertificateFingerprint, "Redmi", Source("setup.exe", 1_000), ids, Yes));
        Assert.Equal(2, _prompts);
        Assert.False(File.Exists(Path.Combine(_root, "out", "setup.exe")));
    }

    [Fact]
    public async Task ANoMeansDeclinedAndNoLink()
    {
        await using var server = Receiver();
        var session = await server.StartAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();
        _answer = false;

        var answer = await new LanTransferClient(stranger).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Redmi", Source("photo.jpg", 1_000), [Guid.NewGuid().ToString("N")]);
        Assert.Equal(LinkAnswer.Declined, answer);
        Assert.False(LinkGrants.Shared.AllowsLink(stranger.Fingerprint));
    }

    [Fact]
    public async Task TheDirectLinkIsGivenOnlyAfterAccept()
    {
        await using var server = Receiver();
        var session = await server.StartAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();
        var peer = new NearbyPeer(session.DeviceId, "PC", "127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint);

        Assert.Equal("turboUnavailable", await AskForLinkAsync(peer, stranger));
        Assert.Equal(0, _links);

        await new LanTransferClient(stranger).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Redmi", Source("photo.jpg", 1_000), [Guid.NewGuid().ToString("N")]);
        Assert.Equal("turboOffer", await AskForLinkAsync(peer, stranger));
        Assert.Equal(1, _links);
        // The PC is told whose temporary link this is, from the certificate it checked itself: what a phone writes in
        // that field is never read.
        Assert.Equal(stranger.Fingerprint, _linkFor, ignoreCase: true);
        var forged = System.Text.Encoding.UTF8.GetBytes("""{"type":"turboRequest","sessionId":"x","AcceptedStranger":"forged","acceptedStranger":"forged"}""");
        Assert.Null(FastShare.Protocol.ProtocolMessageCodec.Deserialize<TurboRequestMessage>(forged).AcceptedStranger);
    }

    [Fact]
    public async Task OnlyMyDevicesStillShutsStrangersOut()
    {
        await using var server = Receiver(new ReceivePolicy { OnlyMyDevices = true });
        var session = await server.StartAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();

        var answer = await new LanTransferClient(stranger).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Redmi", Source("photo.jpg", 1_000), [Guid.NewGuid().ToString("N")]);
        Assert.Equal(LinkAnswer.Unavailable, answer);
        Assert.Equal(0, _prompts);
    }

    /// <summary>What a phone sends to ask this PC for a direct link; returns the type of the PC's reply.</summary>
    private static async Task<string> AskForLinkAsync(NearbyPeer peer, DeviceIdentity identity)
    {
        using var client = new System.Net.Sockets.TcpClient(System.Net.Sockets.AddressFamily.InterNetwork);
        await client.ConnectAsync(peer.Address, peer.Port);
        await using var tls = await Pairing.AuthenticateAsync(client, peer.CertificateFingerprint, identity, CancellationToken.None);
        await FastShare.Protocol.ProtocolFrameCodec.WriteAsync(tls, FastShare.Protocol.ProtocolMessageCodec.Serialize(
            new TurboRequestMessage("turboRequest", peer.SessionId)), CancellationToken.None);
        var reply = await FastShare.Protocol.ProtocolFrameCodec.ReadAsync(tls, CancellationToken.None);
        return FastShare.Protocol.ProtocolMessageCodec.Deserialize<TurboOfferMessage>(reply).Type;
    }
}
