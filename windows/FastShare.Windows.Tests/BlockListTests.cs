using System.IO;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

public class BlockListTests
{
    private static readonly string Key = new('a', 64);

    [Fact]
    public void ABlockedDeviceIsKnownByItsKeyAndListedByName()
    {
        var list = new BlockList();
        list.Block(Key, "Stranger's phone");
        Assert.True(list.IsBlocked(Key));
        Assert.Equal(["Stranger's phone"], list.All.Select(device => device.Name));
    }

    [Fact]
    public void BlockingTwiceKeepsOneEntry()
    {
        var list = new BlockList();
        list.Block(Key, "Phone");
        list.Block(Key, "Phone again");
        Assert.Single(list.All);
    }

    [Fact]
    public void RemovingABlockForgetsIt()
    {
        var list = new BlockList();
        list.Block(Key, "Phone");
        list.Unblock(Key);
        Assert.False(list.IsBlocked(Key));
        Assert.Empty(list.All);
    }

    [Fact]
    public void SomethingThatIsNotAKeyIsNeitherBlockedNorKept()
    {
        var list = new BlockList();
        list.Block("not-a-key", "Phone");
        Assert.False(list.IsBlocked("not-a-key"));
        Assert.False(list.IsBlocked(null));
        Assert.Empty(list.All);
    }

    [Fact]
    public void ABlockIsKeptAfterARestart()
    {
        var folder = Path.Combine(Path.GetTempPath(), "fastshare-block-" + Guid.NewGuid().ToString("N"));
        var path = Path.Combine(folder, "blocked-devices.json");
        try
        {
            new BlockList(path).Block(Key, "Phone");
            var again = new BlockList(path);
            Assert.True(again.IsBlocked(Key));
            Assert.Equal("Phone", Assert.Single(again.All).Name);
        }
        finally
        {
            if (Directory.Exists(folder)) Directory.Delete(folder, recursive: true);
        }
    }
}
