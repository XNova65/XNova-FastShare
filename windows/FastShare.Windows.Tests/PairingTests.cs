using System.IO;
using System.Net;
using FastShare.Protocol;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

public class PairingTests
{
    private static readonly string[] OneFileId = [Guid.NewGuid().ToString("N")];

    /// <summary>The Android test checks these same values, so both apps always show the same code.</summary>
    [Fact]
    public void CodeAndCommitMatchSharedVector()
    {
        string a = new('a', 64), b = new('b', 64), c = new('c', 64), d = new('d', 64);
        Assert.Equal("620593", Pairing.Code(a, b, c, d));
        Assert.Equal("e6cfb2648e9055596a86a63227f65ac1355c9ab59ff7f6d20989eea76e6c28a0", Pairing.Commit(c));
    }

    /// <summary>The Android test checks these same values, so both apps derive the same link and Bluetooth codes.</summary>
    [Fact]
    public void LinkKeysMatchSharedVector()
    {
        string a = new('a', 64), b = new('b', 64), c = new('c', 64), d = new('d', 64);
        var secret = LinkKeys.Secret(a, b, c, d);
        Assert.Equal("ed3c5143c2248c10de387c6cad2ea18b167839e7a2cd764b138905381a9cdf78", secret);
        Assert.Equal("DIRECT-1C-FastShare-2E41", LinkKeys.Ssid(secret));
        Assert.Equal("65f0b468c895527999bab4b2", LinkKeys.Passphrase(secret));
        Assert.Equal("fddc1607bceaf4a3e526015ba43d71ea", LinkKeys.SessionId(secret));
        Assert.Equal("00295f73c5ee0377", Convert.ToHexString(LinkKeys.Token(secret, 1, 5_000_000)).ToLowerInvariant());
    }

    [Fact]
    public void BluetoothCodeIdentifiesOnlyItsOwnPairAndRequestType()
    {
        var mine = new TrustedDevice(new string('1', 64), "Phone", DateTimeOffset.UtcNow, LinkSecret: new string('e', 64));
        var other = new TrustedDevice(new string('2', 64), "Other", DateTimeOffset.UtcNow, LinkSecret: new string('f', 64));
        var now = DateTimeOffset.UtcNow;
        var payload = LinkKeys.Payload(mine.LinkSecret!, LinkKeys.RequestLink, now);
        Assert.Equal(mine, LinkKeys.Match(payload, LinkKeys.RequestLink, [other, mine], now));
        Assert.Equal(mine, LinkKeys.Match(payload, LinkKeys.RequestLink, [mine], now.AddMinutes(4)));
        Assert.Null(LinkKeys.Match(payload, LinkKeys.OfferLink, [mine], now));
        Assert.Null(LinkKeys.Match(payload, LinkKeys.RequestLink, [other], now));
        Assert.Null(LinkKeys.Match(payload, LinkKeys.RequestLink, [mine], now.AddMinutes(20)));
    }

    [Fact]
    public async Task PairingGivesBothSidesTheSameLinkSecret()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        await pair.PairNowAsync();
        var senderView = pair.SenderTrust.Get(pair.Receiver.Fingerprint)!.LinkSecret;
        var receiverView = pair.ReceiverTrust.Get(pair.Sender.Fingerprint)!.LinkSecret;
        Assert.NotNull(senderView);
        Assert.Equal(senderView, receiverView);
    }

    /// <summary>A junk connection used to be able to stop receiving for good.</summary>
    [Fact]
    public async Task ReceiverKeepsWorkingAfterJunkConnections()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        for (var i = 0; i < 3; i++)
        {
            using var junk = new System.Net.Sockets.TcpClient();
            await junk.ConnectAsync(IPAddress.Loopback, pair.Port);
            await junk.GetStream().WriteAsync(new byte[] { 1, 2, 3, 4, 5 });
        }
        await pair.SendAsync("after-junk.bin");
        Assert.True(File.Exists(Path.Combine(pair.Downloads, "after-junk.bin")));
    }

    /// <summary>A waiting Accept prompt must not block other devices, such as one that wants to pair.</summary>
    [Fact]
    public async Task PendingPromptDoesNotBlockPairing()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        pair.ApproveGate = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var waiting = pair.SendAsync("waiting.bin");
        for (var i = 0; i < 50 && pair.Prompts == 0; i++) await Task.Delay(50);
        Assert.Equal(1, pair.Prompts);
        Assert.True(await pair.PairNowAsync().WaitAsync(TimeSpan.FromSeconds(10)));
        pair.ApproveGate.SetResult(true);
        await waiting.WaitAsync(TimeSpan.FromSeconds(10));
        Assert.True(File.Exists(Path.Combine(pair.Downloads, "waiting.bin")));
    }

    /// <summary>A damaged pairing file is kept for diagnosis instead of being silently replaced.</summary>
    [Fact]
    public void DamagedTrustFileIsKept()
    {
        using var folder = new Scratch();
        var path = Path.Combine(folder.Path, "trusted.json");
        File.WriteAllText(path, "{ this is not json");
        var store = new TrustStore(path);
        Assert.Empty(store.All);
        Assert.Contains(Directory.GetFiles(folder.Path), file => file.Contains(".damaged-", StringComparison.Ordinal));
    }

    [Fact]
    public void LinkSecretIsEncryptedOnDisk()
    {
        using var folder = new Scratch();
        var path = Path.Combine(folder.Path, "trusted.json");
        var secret = new string('e', 64);
        new TrustStore(path).Add(new string('a', 64), "Phone", "10.0.0.5", 39771, secret);
        Assert.DoesNotContain(secret, File.ReadAllText(path));
        Assert.Equal(secret, new TrustStore(path).Get(new string('a', 64))?.LinkSecret);
    }

    [Fact]
    public void IdentitySurvivesRestart()
    {
        using var folder = new Scratch();
        string first;
        using (var identity = DeviceIdentity.LoadOrCreate(folder.Path)) first = identity.Fingerprint;
        using var again = DeviceIdentity.LoadOrCreate(folder.Path);
        Assert.Equal(first, again.Fingerprint);
        Assert.True(again.Certificate.HasPrivateKey);
    }

    [Fact]
    public async Task PairedDeviceSendsWithoutAPromptAndSeesTheSameCode()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        Assert.True(await pair.PairNowAsync());
        Assert.NotNull(pair.InitiatorCode);
        Assert.Equal(pair.InitiatorCode, pair.ResponderCode);
        Assert.True(pair.ReceiverTrust.IsTrusted(pair.Sender.Fingerprint));
        Assert.True(pair.SenderTrust.IsTrusted(pair.Receiver.Fingerprint));

        await pair.SendAsync("paired.bin");
        Assert.Equal(0, pair.Prompts);
        Assert.True(File.Exists(Path.Combine(pair.Downloads, "paired.bin")));
    }

    [Fact]
    public async Task UnknownDeviceStillNeedsApproval()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        await pair.SendAsync("asked.bin");
        Assert.Equal(1, pair.Prompts);
    }

    [Fact]
    public async Task OnlyMyDevicesRefusesUnknownDeviceWithoutAPrompt()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        pair.ReceiverPolicy.OnlyMyDevices = true;
        await Assert.ThrowsAsync<InvalidOperationException>(() => pair.SendAsync("refused.bin"));
        Assert.Equal(0, pair.Prompts);
        Assert.False(File.Exists(Path.Combine(pair.Downloads, "refused.bin")));
    }

    [Fact]
    public async Task AttemptToPairIsRefusedUnderOnlyMyDevicesUntilScreenIsOpen()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        pair.ReceiverPolicy.OnlyMyDevices = true;
        await Assert.ThrowsAnyAsync<Exception>(pair.PairNowAsync);
        Assert.False(pair.SenderTrust.IsTrusted(pair.Receiver.Fingerprint));
        Assert.Null(pair.ResponderCode);
    }

    [Fact]
    public async Task EitherSideDecliningMeansNeitherSaves()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        pair.ResponderAccepts = false;
        Assert.False(await pair.PairNowAsync());
        Assert.False(pair.ReceiverTrust.IsTrusted(pair.Sender.Fingerprint));
        Assert.False(pair.SenderTrust.IsTrusted(pair.Receiver.Fingerprint));
    }

    [Fact]
    public async Task UnpairRemovesTheDeviceFromBothSidesAndApprovalReturns()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        await pair.PairNowAsync();
        await Pairing.UnpairAsync(pair.SenderTrust.Get(pair.Receiver.Fingerprint)!, pair.Sender, pair.SenderTrust, CancellationToken.None);
        Assert.False(pair.SenderTrust.IsTrusted(pair.Receiver.Fingerprint));
        Assert.False(pair.ReceiverTrust.IsTrusted(pair.Sender.Fingerprint));

        await pair.SendAsync("after.bin");
        Assert.Equal(1, pair.Prompts);
    }

    [Fact]
    public async Task UnpairFromAStrangerRemovesNothing()
    {
        using var folder = new Scratch();
        await using var pair = await Pair.StartAsync(folder);
        await pair.PairNowAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();
        var strangerTrust = new TrustStore();
        strangerTrust.Add(pair.Receiver.Fingerprint, "receiver", "127.0.0.1", pair.Port);
        await Pairing.UnpairAsync(strangerTrust.Get(pair.Receiver.Fingerprint)!, stranger, strangerTrust, CancellationToken.None);
        Assert.True(pair.ReceiverTrust.IsTrusted(pair.Sender.Fingerprint));
    }

    [Fact]
    public void TrustedDevicesAreRememberedOnDisk()
    {
        using var folder = new Scratch();
        var path = Path.Combine(folder.Path, "trusted.json");
        var fingerprint = new string('a', 64);
        new TrustStore(path).Add(fingerprint, "Phone", "10.0.0.5", 39771);
        var reloaded = new TrustStore(path);
        Assert.Equal("Phone", reloaded.Get(fingerprint)?.Name);
        Assert.Equal("10.0.0.5", reloaded.Get(fingerprint)?.Address);
    }

    private sealed class Pair : IAsyncDisposable
    {
        private readonly Scratch _folder;
        private LanTransferServer _server = null!;
        private ReceiverSession _session = null!;
        private int _prompts;

        private Pair(Scratch folder) => _folder = folder;

        public DeviceIdentity Sender { get; } = DeviceIdentity.CreateEphemeral();
        public DeviceIdentity Receiver { get; } = DeviceIdentity.CreateEphemeral();
        public TrustStore SenderTrust { get; } = new();
        public TrustStore ReceiverTrust { get; } = new();
        public ReceivePolicy ReceiverPolicy { get; } = new();
        public bool ResponderAccepts { get; set; } = true;
        public string? InitiatorCode { get; private set; }
        public string? ResponderCode { get; private set; }
        public int Prompts => _prompts;
        /// <summary>When set, the receiver's Accept prompt waits for this instead of answering at once.</summary>
        public TaskCompletionSource<bool>? ApproveGate { get; set; }
        public int Port => _session.Port;
        public string Downloads => Path.Combine(_folder.Path, "downloads");

        public static async Task<Pair> StartAsync(Scratch folder)
        {
            var pair = new Pair(folder);
            Directory.CreateDirectory(pair.Downloads);
            pair._server = new LanTransferServer(Path.Combine(folder.Path, "partial"), pair.Downloads,
                async (_, token) =>
                {
                    Interlocked.Increment(ref pair._prompts);
                    if (pair.ApproveGate is { } gate) return await gate.Task.WaitAsync(token);
                    return true;
                },
                bindAddressOverride: IPAddress.Loopback, port: FreePort(),
                identity: pair.Receiver, trust: pair.ReceiverTrust, policy: pair.ReceiverPolicy,
                confirmPairing: (request, _) => { pair.ResponderCode = request.Code; return Task.FromResult(pair.ResponderAccepts); });
            pair._session = await pair._server.StartAsync();
            return pair;
        }

        public Task<bool> PairNowAsync()
        {
            var peer = new NearbyPeer(Receiver.DeviceId, "Receiver", "127.0.0.1", _session.Port, _session.SessionId, Receiver.Fingerprint);
            return Pairing.InitiateAsync(peer, Sender, SenderTrust, "Sender",
                (request, _) => { InitiatorCode = request.Code; return Task.FromResult(true); }, CancellationToken.None);
        }

        public async Task SendAsync(string name)
        {
            var source = Path.Combine(_folder.Path, name);
            await File.WriteAllBytesAsync(source, new byte[2048]);
            await new LanTransferClient(Sender).SendAsync("127.0.0.1", _session.Port, _session.SessionId, Receiver.Fingerprint,
                "Sender", [source], OneFileId.Select(_ => Guid.NewGuid().ToString("N")).ToArray(), (_, _) => Task.FromResult(true));
            // The receiver finalizes just after the sender finishes.
            for (var i = 0; i < 50 && !File.Exists(Path.Combine(Downloads, name)) && _prompts >= 0; i++) await Task.Delay(50);
        }

        public async ValueTask DisposeAsync()
        {
            await _server.DisposeAsync();
            Sender.Dispose();
            Receiver.Dispose();
        }

        private static int FreePort()
        {
            var listener = new System.Net.Sockets.TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            var port = ((IPEndPoint)listener.LocalEndpoint).Port;
            listener.Stop();
            return port;
        }
    }

    private sealed class Scratch : IDisposable
    {
        public string Path { get; } = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "fastshare-tests-" + Guid.NewGuid().ToString("N"));
        public Scratch() => Directory.CreateDirectory(Path);
        public void Dispose() { try { Directory.Delete(Path, true); } catch (IOException) { } catch (UnauthorizedAccessException) { } }
    }
}
