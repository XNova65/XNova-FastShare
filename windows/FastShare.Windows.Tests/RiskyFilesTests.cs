using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

public class RiskyFilesTests
{
    [Theory]
    [InlineData("FastPlayer.apk")]
    [InlineData("setup.exe")]
    [InlineData("a.msi")]
    [InlineData("b.bat")]
    [InlineData("c.cmd")]
    [InlineData("d.ps1")]
    [InlineData("e.js")]
    [InlineData("f.vbs")]
    [InlineData("g.scr")]
    [InlineData("h.jar")]
    [InlineData("SETUP.EXE")]
    [InlineData("Game.Apk")]
    [InlineData("x.tar.exe")]
    [InlineData("photo.jpg.exe")]
    [InlineData("setup.exe.")]
    [InlineData("setup.exe . ")]
    public void AppsProgramsAndScriptsAreRisky(string name) => Assert.True(RiskyFiles.IsRisky(name));

    [Theory]
    [InlineData("IMG_1.jpg")]
    [InlineData("clip.mp4")]
    [InlineData("setup.exe.txt")]
    [InlineData("exe")]
    [InlineData("")]
    [InlineData("archive.zip")]
    public void EverydayFilesAreNotRisky(string name) => Assert.False(RiskyFiles.IsRisky(name));

    [Fact]
    public void AnAppIsCalledAnAppAndAnythingElseAProgram()
    {
        Assert.Equal("App", RiskyFiles.Label("FastPlayer.apk"));
        Assert.Equal("Program", RiskyFiles.Label("setup.exe"));
    }

    [Fact]
    public void TheNoteNamesTheFirstRiskyFile()
    {
        Assert.Equal("Includes a program (setup.exe). Only run programs from people you trust.",
            RiskyFiles.Note(["IMG_1.jpg", "setup.exe", "FastPlayer.apk"]));
        Assert.Equal("Includes an app (FastPlayer.apk). Only install apps from people you trust.",
            RiskyFiles.Note(["FastPlayer.apk"]));
        Assert.Null(RiskyFiles.Note(["IMG_1.jpg"]));
    }
}
