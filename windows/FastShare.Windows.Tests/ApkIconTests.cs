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
    public void NoLauncherIconMeansNone() => Assert.Null(ApkIcon.Pick(["res/a1.png", "classes.dex"]));
}
