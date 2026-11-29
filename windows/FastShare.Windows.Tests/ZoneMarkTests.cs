using FastShare.Windows.Storage;

namespace FastShare.Windows.Tests;

/// <summary>
/// Windows marks files that came from elsewhere with a hidden "Zone.Identifier" stream. SmartScreen and Office read it, and warn before running
/// or opening such a file. A file from a device that is not paired with this PC must carry it; a file from your own paired device must not.
/// </summary>
public class ZoneMarkTests
{
    private static string StreamOf(string path)
    {
        var stream = path + ":Zone.Identifier";
        return File.Exists(stream) || OperatingSystem.IsWindows() ? File.ReadAllText(stream) : "";
    }

    private sealed class TempFolder : IDisposable
    {
        public string Path { get; } = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "fastshare-zone-" + Guid.NewGuid().ToString("N"));
        public TempFolder() => Directory.CreateDirectory(Path);
        public void Dispose() { try { Directory.Delete(Path, recursive: true); } catch (IOException) { } }
    }

    [Fact]
    public void AMarkedFileCarriesTheInternetZone()
    {
        using var folder = new TempFolder();
        var path = Path.Combine(folder.Path, "invoice.exe");
        File.WriteAllText(path, "x");

        ZoneMark.Apply(path);

        var text = StreamOf(path);
        Assert.Contains("[ZoneTransfer]", text);
        Assert.Contains("ZoneId=3", text);
    }

    [Fact]
    public void MarkingTwiceStillLeavesOneInternetZone()
    {
        using var folder = new TempFolder();
        var path = Path.Combine(folder.Path, "a.docx");
        File.WriteAllText(path, "x");
        ZoneMark.Apply(path);
        ZoneMark.Apply(path);
        Assert.Equal(1, StreamOf(path).Split("ZoneId=3").Length - 1);
    }

    [Fact]
    public void AFileThatIsGoneOrCannotHoldTheMarkNeverStopsTheTransfer()
    {
        // FAT32 and exFAT cards have no hidden streams, and a file can vanish: neither may throw into the receive code.
        ZoneMark.Apply(Path.Combine(Path.GetTempPath(), Guid.NewGuid().ToString("N"), "missing.txt"));
        ZoneMark.Apply("");
    }
}
