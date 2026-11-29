using FastShare.Protocol;
using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>What one Accept allows a device that isn't paired, and nothing more. The same rules as on Android.</summary>
public sealed class LinkGrantsTests
{
    private static readonly string Sender = new('a', 64);
    private static readonly string Other = new('b', 64);
    private static readonly TransferFile Photo = new(new string('1', 32), "photo.jpg", "image/jpeg", 1_000);
    private static readonly TransferFile Video = new(new string('2', 32), "video.mp4", "video/mp4", 340_000_000);
    private long _now;
    private LinkGrants Grants() => new(TimeSpan.FromMinutes(2), () => _now);

    [Fact]
    public void NothingIsAllowedBeforeAccept()
    {
        var grants = Grants();
        Assert.False(grants.AllowsLink(Sender));
        Assert.False(grants.Accepts(Sender, [Photo]));
    }

    [Fact]
    public void AcceptAllowsThatDeviceItsLinkAndThoseFiles()
    {
        var grants = Grants();
        grants.Grant(Sender, [Photo, Video]);
        Assert.True(grants.AllowsLink(Sender));
        Assert.True(grants.Accepts(Sender.ToUpperInvariant(), [Photo with { }, Video with { }]));
    }

    [Fact]
    public void AnotherDeviceOrOneWithoutACertificateGetsNothing()
    {
        var grants = Grants();
        grants.Grant(Sender, [Photo]);
        grants.Grant(null, [Photo]);
        Assert.False(grants.AllowsLink(Other));
        Assert.False(grants.Accepts(Other, [Photo]));
        Assert.False(grants.AllowsLink(null));
        Assert.False(grants.Accepts(null, [Photo]));
    }

    [Fact]
    public void TheFilesCannotBeSwappedAfterAccept()
    {
        var grants = Grants();
        grants.Grant(Sender, [Photo]);
        Assert.False(grants.Accepts(Sender, [Video]));
        Assert.False(grants.Accepts(Sender, [Photo, Video]));
        Assert.False(grants.Accepts(Sender, [Photo with { SizeBytes = 2_000 }]));
        Assert.False(grants.Accepts(Sender, [Photo with { DisplayName = "setup.exe" }]));
        Assert.False(grants.Accepts(Sender, [Photo with { MimeType = "application/x-msdownload" }]));
        Assert.False(grants.Accepts(Sender, [Photo with { Folder = "x" }]));
        Assert.False(grants.Accepts(Sender, [Photo with { FileId = new string('3', 32) }]));
    }

    [Fact]
    public void ALinkOnlyPermissionNeverAcceptsFiles()
    {
        // The PC asked a phone first: the phone may then set up the link to this PC, but may not send it anything unasked.
        var grants = Grants();
        grants.Grant(Sender, []);
        Assert.True(grants.AllowsLink(Sender));
        Assert.False(grants.Accepts(Sender, [Photo]));
        Assert.False(grants.Accepts(Sender, []));
    }

    [Fact]
    public void ItRunsOutIsSpentAndCanBeRetriedOnlyForTheSameFiles()
    {
        var grants = Grants();
        grants.Grant(Sender, [Photo]);
        _now = 119_999;
        Assert.True(grants.AllowsLink(Sender));
        _now = 300_000;
        Assert.False(grants.AllowsLink(Sender));
        grants.RetryLater(Sender, [Video]);
        Assert.False(grants.AllowsLink(Sender));
        grants.RetryLater(Sender, [Photo]);
        Assert.True(grants.Accepts(Sender, [Photo]));
        grants.End(Sender);
        grants.RetryLater(Sender, [Photo]);
        Assert.False(grants.AllowsLink(Sender));
    }
}
