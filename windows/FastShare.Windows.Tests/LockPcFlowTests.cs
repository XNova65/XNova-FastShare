using System.IO;
using System.Net;
using System.Net.Sockets;
using FastShare.Protocol;
using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>Lock the PC from a phone, over real TLS connections to a real receiver, with a fake LockWorkStation.</summary>
public sealed class LockPcFlowTests : IDisposable
{
    private sealed class FakeLocker : IWorkstationLocker
    {
        public int Calls;
        public bool Lock() { Interlocked.Increment(ref Calls); return true; }
    }

    private readonly string _root = Path.Combine(Path.GetTempPath(), "fs-lock-" + Guid.NewGuid().ToString("N"));
    private readonly FakeLocker _locker = new();
    private readonly TrustStore _trust = new();

    public LockPcFlowTests() => Directory.CreateDirectory(_root);

    public void Dispose()
    {
        try { Directory.Delete(_root, true); } catch (IOException) { }
    }

    private LanTransferServer Receiver(PcLockGate? gate) => new(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
        (_, _) => Task.FromResult(false), bindAddressOverride: IPAddress.Loopback, port: 0, trust: _trust, pcLock: gate);

    private static async Task<LockPcResultMessage> AskAsync(ReceiverSession session, DeviceIdentity identity)
    {
        using var window = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        using var client = new TcpClient(AddressFamily.InterNetwork);
        await client.ConnectAsync(IPAddress.Loopback, session.Port, window.Token);
        await using var tls = await Pairing.AuthenticateAsync(client, session.CertificateFingerprint, identity, window.Token);
        await ProtocolFrameCodec.WriteAsync(tls, ProtocolMessageCodec.Serialize(new LockPcRequestMessage("lockPc")), window.Token);
        return ProtocolMessageCodec.Deserialize<LockPcResultMessage>(await ProtocolFrameCodec.ReadAsync(tls, window.Token));
    }

    [Fact]
    public async Task APairedPhoneLocksThePc()
    {
        await using var server = Receiver(new PcLockGate(_locker, () => true));
        var session = await server.StartAsync();
        using var phone = DeviceIdentity.CreateEphemeral();
        _trust.Add(phone.Fingerprint, "Redmi", null, 0);

        var answer = await AskAsync(session, phone);

        Assert.True(answer.Locked);
        Assert.Equal(1, _locker.Calls);
    }

    [Fact]
    public async Task AStrangerIsRefusedAndNothingLocks()
    {
        await using var server = Receiver(new PcLockGate(_locker, () => true));
        var session = await server.StartAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();

        var answer = await AskAsync(session, stranger);

        Assert.False(answer.Locked);
        Assert.Equal(LockPcReason.NotPaired, answer.Reason);
        Assert.Equal(0, _locker.Calls);
    }

    [Fact]
    public async Task WithTheSwitchOffAPairedPhoneIsRefused()
    {
        await using var server = Receiver(new PcLockGate(_locker, () => false));
        var session = await server.StartAsync();
        using var phone = DeviceIdentity.CreateEphemeral();
        _trust.Add(phone.Fingerprint, "Redmi", null, 0);

        var answer = await AskAsync(session, phone);

        Assert.Equal(LockPcReason.Off, answer.Reason);
        Assert.Equal(0, _locker.Calls);
    }

    [Fact]
    public async Task AReceiverWithoutTheGateNeverLocks()
    {
        await using var server = Receiver(null);
        var session = await server.StartAsync();
        using var phone = DeviceIdentity.CreateEphemeral();
        _trust.Add(phone.Fingerprint, "Redmi", null, 0);

        var answer = await AskAsync(session, phone);

        Assert.False(answer.Locked);
        Assert.Equal(LockPcReason.Failed, answer.Reason);
    }

    [Fact]
    public async Task APhoneThatWasRemovedIsRefused()
    {
        await using var server = Receiver(new PcLockGate(_locker, () => true));
        var session = await server.StartAsync();
        using var phone = DeviceIdentity.CreateEphemeral();
        _trust.Add(phone.Fingerprint, "Redmi", null, 0);
        _trust.Remove(phone.Fingerprint);

        var answer = await AskAsync(session, phone);

        Assert.Equal(LockPcReason.NotPaired, answer.Reason);
        Assert.Equal(0, _locker.Calls);
    }

    [Fact]
    public async Task ABadRequestClosesTheConnectionAndNeverLocks()
    {
        await using var server = Receiver(new PcLockGate(_locker, () => true));
        var session = await server.StartAsync();
        using var phone = DeviceIdentity.CreateEphemeral();
        _trust.Add(phone.Fingerprint, "Redmi", null, 0);
        using var window = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        using var client = new TcpClient(AddressFamily.InterNetwork);
        await client.ConnectAsync(IPAddress.Loopback, session.Port, window.Token);
        await using var tls = await Pairing.AuthenticateAsync(client, session.CertificateFingerprint, phone, window.Token);

        await ProtocolFrameCodec.WriteAsync(tls, "{\"type\":\"lockPc\""u8.ToArray(), window.Token);

        await Assert.ThrowsAnyAsync<Exception>(() => ProtocolFrameCodec.ReadAsync(tls, window.Token));
        Assert.Equal(0, _locker.Calls);
    }
}
