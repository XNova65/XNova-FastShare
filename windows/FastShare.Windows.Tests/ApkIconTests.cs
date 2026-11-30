using FastShare.Windows.Ui;
using Xunit;

namespace FastShare.Windows.Tests;

public class ApkIconTests
{
    [Fact]
    public void PicksTheSharpestLauncherIcon()
    {
        string[] entries =
        [
            "AndroidManifest.xml",
            "res/mipmap-mdpi-v4/ic_launcher.png",
            "res/mipmap-xxxhdpi-v4/ic_launcher.png",
            "res/mipmap-xxhdpi-v4/ic_launcher.png",
            "res/mipmap-xxxhdpi-v4/ic_launcher_foreground.png",
        ];
        Assert.Equal("res/mipmap-xxxhdpi-v4/ic_launcher.png", ApkIcon.Pick(entries));
    }

    [Fact]
    public void TakesTheRoundOrWebpIconWhenThatIsAllThereIs()
    {
        Assert.Equal("res/mipmap-xhdpi/ic_launcher_round.webp", ApkIcon.Pick(["res/mipmap-xhdpi/ic_launcher_round.webp", "classes.dex"]));
    }

    [Fact]
    public void LayersOfAnAdaptiveIconAreNotTheIcon()
    {
        Assert.Null(ApkIcon.Pick(["res/mipmap-xxxhdpi/ic_launcher_background.png", "res/mipmap-xxxhdpi/ic_launcher_foreground.png"]));
    }

    [Fact]
    public void AManifestThatLiesAboutItsSizeIsRefusedNotACrash()
    {
        // Binary XML header, then a string pool that claims 2 billion strings in a 64-byte file.
        var manifest = new byte[64];
        BitConverter.GetBytes((ushort)0x0003).CopyTo(manifest, 0); BitConverter.GetBytes((ushort)8).CopyTo(manifest, 2);
        BitConverter.GetBytes(64).CopyTo(manifest, 4);
        BitConverter.GetBytes((ushort)0x0001).CopyTo(manifest, 8); BitConverter.GetBytes((ushort)28).CopyTo(manifest, 10);
        BitConverter.GetBytes(56).CopyTo(manifest, 12);
        BitConverter.GetBytes(0x7FFFFFFF).CopyTo(manifest, 16);    // string count
        BitConverter.GetBytes(28).CopyTo(manifest, 28);            // strings start

        Assert.Null(ApkIcon.IconResource(manifest));
    }

    [Fact]
    public void NoLauncherIconMeansNone() => Assert.Null(ApkIcon.Pick(["res/a1.png", "classes.dex"]));
}
