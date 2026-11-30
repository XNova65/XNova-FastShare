using System.IO;
using FastShare.Windows.Background;
using Xunit;

namespace FastShare.Windows.Tests;

public class AppDataTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "fs-appdata-" + Guid.NewGuid().ToString("N"));

    private string Old => Path.Combine(_root, "FastShare");
    private string New => Path.Combine(_root, "FastShare Data");

    private void Make(string folder, string relative, string text = "x")
    {
        var path = Path.Combine(folder, relative);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, text);
    }

    [Fact]
    public void MovesTheAppsDataOutOfTheInstallFolder()
    {
        Make(Old, "identity.bin", "me"); Make(Old, "trusted-devices.json", "[]"); Make(Old, "history.json"); Make(Old, @"Partial\a.part");
        Make(Old, @"current\FastShare.Windows.exe"); Make(Old, @"packages\FastShare-0.3.3-full.nupkg"); Make(Old, "Update.exe"); Make(Old, "FastShare.exe");

        AppData.MoveFromInstallFolder(Old, New);

        Assert.Equal("me", File.ReadAllText(Path.Combine(New, "identity.bin")));
        Assert.True(File.Exists(Path.Combine(New, "trusted-devices.json")));
        Assert.True(File.Exists(Path.Combine(New, @"Partial\a.part")));
        Assert.False(Directory.Exists(Path.Combine(New, "current")));
        Assert.False(Directory.Exists(Path.Combine(New, "packages")));
        Assert.False(File.Exists(Path.Combine(New, "Update.exe")));
        Assert.False(File.Exists(Path.Combine(New, "FastShare.exe")));
    }

    [Fact]
    public void NeverOverwritesTheNewFolder()
    {
        Make(Old, "identity.bin", "old"); Make(New, "identity.bin", "new");

        AppData.MoveFromInstallFolder(Old, New);

        Assert.Equal("new", File.ReadAllText(Path.Combine(New, "identity.bin")));
    }

    [Fact]
    public void NothingToMoveIsFine() => AppData.MoveFromInstallFolder(Old, New);

    [Fact]
    public void RunsOnceSoDeletedDataStaysDeleted()
    {
        Make(Old, "wallpaper.jpg"); Make(Old, "hotspot-original.json", "old hotspot");
        AppData.MoveFromInstallFolder(Old, New);
        File.Delete(Path.Combine(New, "wallpaper.jpg"));          // the user cleared the wallpaper
        File.Delete(Path.Combine(New, "hotspot-original.json"));  // the hotspot was put back

        AppData.MoveFromInstallFolder(Old, New);                  // the next start

        Assert.False(File.Exists(Path.Combine(New, "wallpaper.jpg")));
        Assert.False(File.Exists(Path.Combine(New, "hotspot-original.json")));
    }

    [Fact]
    public void AFolderThatFailedHalfwayIsFinishedNextTime()
    {
        Make(Old, Path.Combine("Partial", "a.part")); Make(Old, Path.Combine("Partial", "b.part"));
        Make(New, Path.Combine("Partial", "a.part"));              // an earlier run stopped after the first file

        AppData.MoveFromInstallFolder(Old, New);

        Assert.True(File.Exists(Path.Combine(New, "Partial", "b.part")));
    }

    public void Dispose()
    {
        try { Directory.Delete(_root, recursive: true); } catch (IOException) { }
    }
}
