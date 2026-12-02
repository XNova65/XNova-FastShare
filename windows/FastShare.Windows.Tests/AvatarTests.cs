using System.IO;
using System.Net;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FastShare.Protocol;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

[Collection("DeviceProfile")]
public sealed class AvatarTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "fs-avatar-" + Guid.NewGuid().ToString("N"));
    private readonly string _originalRoot = DeviceProfile.Root;

    public AvatarTests()
    {
        Directory.CreateDirectory(_root);
        DeviceProfile.Root = _root;
    }

    public void Dispose()
    {
        DeviceProfile.Root = _originalRoot;
        for (var attempt = 0; attempt < 5; attempt++)
        {
            try { Directory.Delete(_root, recursive: true); return; }
            catch (IOException) { Thread.Sleep(100); }
        }
    }

    private static byte[] Jpeg(int side)
    {
        var pixels = new byte[side * side * 3];
        new Random(7).NextBytes(pixels);
        var encoder = new JpegBitmapEncoder { QualityLevel = 85 };
        encoder.Frames.Add(BitmapFrame.Create(BitmapSource.Create(side, side, 96, 96, PixelFormats.Bgr24, null, pixels, side * 3)));
        using var stream = new MemoryStream();
        encoder.Save(stream);
        return stream.ToArray();
    }

    private const string Fingerprint = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    [Fact]
    public void ARealSmallPictureIsKeptAndItsTagIsStable()
    {
        var bytes = Jpeg(64);
        Assert.True(DeviceProfile.SavePeer(Fingerprint, DeviceProfile.TagOf(bytes), bytes));
        Assert.Equal(DeviceProfile.TagOf(bytes), DeviceProfile.PeerTag(Fingerprint));
        Assert.NotNull(DeviceProfile.PeerImage(Fingerprint));
        // Kept once decoded, so refreshing the device tiles never decodes it again.
        Assert.Same(DeviceProfile.PeerImage(Fingerprint), DeviceProfile.PeerImage(Fingerprint));
        Assert.Equal(12, DeviceProfile.TagOf(bytes).Length);
    }

    [Fact]
    public void NotAPictureTooBigOrTooLargeIsRefused()
    {
        Assert.False(DeviceProfile.SavePeer(Fingerprint, "abcdefabcdef", "this is not an image"u8.ToArray()));
        Assert.False(DeviceProfile.SavePeer(Fingerprint, "abcdefabcdef", new byte[DeviceProfile.MaxBytes + 1]));
        Assert.False(DeviceProfile.SavePeer(Fingerprint, "abcdefabcdef", Jpeg(900)));
        Assert.Null(DeviceProfile.PeerTag(Fingerprint));
    }

    [Fact]
    public void AFingerprintThatIsNotAFingerprintCannotEscapeTheFolder()
    {
        var bytes = Jpeg(32);
        Assert.False(DeviceProfile.SavePeer("../../evil", "abcdefabcdef", bytes));
        Assert.Null(DeviceProfile.PeerImage("..\\..\\evil"));
        Assert.Empty(Directory.GetFiles(_root, "*", SearchOption.AllDirectories));
    }

    [Fact]
    public void ForgettingAPhotoRemovesIt()
    {
        var bytes = Jpeg(32);
        DeviceProfile.SavePeer(Fingerprint, DeviceProfile.TagOf(bytes), bytes);
        DeviceProfile.ForgetPeer(Fingerprint);
        Assert.Null(DeviceProfile.PeerTag(Fingerprint));
        Assert.Null(DeviceProfile.PeerImage(Fingerprint));
    }

    [Fact]
    public async Task OnlyAPairedDeviceLearnsTheCurrentNameAndTheSavedNameFollowsIt()
    {
        var trust = new TrustStore();
        await using var server = new LanTransferServer(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
            (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback, port: 0, trust: trust,
            displayName: "Alex's PC");
        var session = await server.StartAsync();
        using var paired = DeviceIdentity.CreateEphemeral();
        using var stranger = DeviceIdentity.CreateEphemeral();
        trust.Add(paired.Fingerprint, "Old name", "127.0.0.1", session.Port);
        var peer = new NearbyPeer(session.DeviceId, "PC", "127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint);

        Assert.Equal("Alex's PC", await AvatarClient.NameAsync(peer, paired, CancellationToken.None));
        Assert.Null(await AvatarClient.NameAsync(peer, stranger, CancellationToken.None));

        trust.Rename(paired.Fingerprint, "New name");
        Assert.Equal("New name", trust.Get(paired.Fingerprint)!.Name);
        Assert.Null(AvatarClient.CleanName("  \u0007\n  "));
        Assert.Equal("Phone", AvatarClient.CleanName("  Pho\u0000ne "));
        Assert.Equal(60, AvatarClient.CleanName(new string('x', 200))!.Length);
    }

    [Fact]
    public async Task PublicPhotoGoesToEveryoneAndPrivateOnlyToPairedDevices()
    {
        var photo = Jpeg(96);
        var isPublic = false;
        var trust = new TrustStore();
        await using var server = new LanTransferServer(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
            (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback, port: 0, trust: trust,
            ownAvatar: () => photo, photoPublic: () => isPublic);
        var session = await server.StartAsync();
        using var paired = DeviceIdentity.CreateEphemeral();
        using var stranger = DeviceIdentity.CreateEphemeral();
        trust.Add(paired.Fingerprint, "My phone", "127.0.0.1", session.Port);
        var peer = new NearbyPeer(session.DeviceId, "PC", "127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint);

        // Private (the default): a stranger gets nothing, a paired device gets the photo.
        Assert.Null(await AvatarClient.FetchAsync(peer, stranger, CancellationToken.None));
        Assert.NotNull(await AvatarClient.FetchAsync(peer, paired, CancellationToken.None));

        // Public: the person turned it on, so a stranger can see it too. It takes effect at once, with no restart.
        isPublic = true;
        var shown = await AvatarClient.FetchAsync(peer, stranger, CancellationToken.None);
        Assert.NotNull(shown);
        Assert.Equal(photo, shown!.Bytes);

        // And private again.
        isPublic = false;
        Assert.Null(await AvatarClient.FetchAsync(peer, stranger, CancellationToken.None));
    }

    [Fact]
    public void OnlyTheMostRecentPhotosOfOtherDevicesAreKept()
    {
        var bytes = Jpeg(32);
        for (var index = 0; index < 70; index++)
        {
            var fingerprint = index.ToString("x2").PadLeft(2, '0') + new string('a', 62);
            Assert.True(DeviceProfile.SavePeer(fingerprint, DeviceProfile.TagOf(bytes), bytes));
        }
        var kept = Directory.GetFiles(Path.Combine(_root, "peer-avatars"), "*.jpg").Length;
        Assert.InRange(kept, 1, 60);
    }

    [Fact]
    public async Task OnlyAPairedDeviceGetsThePhotoOverTls()
    {
        var photo = Jpeg(96);
        var trust = new TrustStore();
        await using var server = new LanTransferServer(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
            (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback, port: 0, trust: trust,
            displayName: "Studio PC", ownAvatar: () => photo);
        var session = await server.StartAsync();
        Assert.Equal("Studio PC", session.DisplayName);
        using var paired = DeviceIdentity.CreateEphemeral();
        using var stranger = DeviceIdentity.CreateEphemeral();
        trust.Add(paired.Fingerprint, "My phone", "127.0.0.1", session.Port);

        var peer = new NearbyPeer(session.DeviceId, "Studio PC", "127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint);
        var got = await AvatarClient.FetchAsync(peer, paired, CancellationToken.None);
        Assert.NotNull(got);
        Assert.Equal(DeviceProfile.TagOf(photo), got!.Tag);
        Assert.Equal(photo, got.Bytes);

        // A device that was never paired is told no: it only ever sees the plain device icon.
        Assert.Null(await AvatarClient.FetchAsync(peer, stranger, CancellationToken.None));
    }
}
