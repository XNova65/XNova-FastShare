using FastShare.Windows.Ui;
using Xunit;

namespace FastShare.Windows.Tests;

public class FileIconsTests
{
    [Theory]
    [InlineData("SpyCatcher-Android16.apk", "app")]
    [InlineData("SENETRY V10.1 (1).ZIP", "archive")]
    [InlineData("report.pdf", "pdf")]
    [InlineData("song.flac", "music")]
    [InlineData("setup.exe", "program")]
    [InlineData("notes", "other")]
    [InlineData("data.weird", "other")]
    public void EachExtensionGetsItsStyle(string name, string style) => Assert.Equal(style, FileIcons.StyleOf(name, folder: false));

    [Fact]
    public void AFolderIsAFolder() => Assert.Equal("folder", FileIcons.StyleOf("Trip", folder: true));
}
