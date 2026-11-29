using System.IO;
using FastShare.Windows.Networking;
using FastShare.Windows.Storage;

namespace FastShare.Windows.Tests;

public class FolderTransferTests
{
    [Theory]
    [InlineData("../../Windows/System32", "Windows\\System32")]
    [InlineData("Holiday/2024", "Holiday\\2024")]
    [InlineData("..\\..", null)]
    [InlineData("  ", null)]
    [InlineData("a/CON/b", "a\\_CON\\b")]
    public void FolderNamesCannotEscapeTheDownloadsFolder(string input, string? expected)
    {
        Assert.Equal(expected, PartialFileStore.SanitizeFolder(input));
    }

    [Fact]
    public void ChosenFolderKeepsItsStructure()
    {
        var root = Path.Combine(Path.GetTempPath(), "fs-folder-" + Guid.NewGuid().ToString("N"));
        var trip = Path.Combine(root, "Trip");
        Directory.CreateDirectory(Path.Combine(trip, "Day 2"));
        File.WriteAllText(Path.Combine(trip, "notes.txt"), "a");
        File.WriteAllText(Path.Combine(trip, "Day 2", "photo.heic"), "b");
        var single = Path.Combine(root, "single.apk");
        File.WriteAllText(single, "c");
        try
        {
            var (files, folders) = LanTransferClient.ExpandSelection([trip, single]);

            Assert.Equal(3, files.Count);
            Assert.Equal("Trip", folders[Path.Combine(trip, "notes.txt")]);
            Assert.Equal("Trip/Day 2", folders[Path.Combine(trip, "Day 2", "photo.heic")]);
            Assert.False(folders.ContainsKey(single));
        }
        finally
        {
            Directory.Delete(root, recursive: true);
        }
    }

    [Fact]
    public async Task ReceivedFileIsPlacedInsideItsFolder()
    {
        var root = Path.Combine(Path.GetTempPath(), "fs-store-" + Guid.NewGuid().ToString("N"));
        var store = new PartialFileStore(Path.Combine(root, "partial"));
        var session = Guid.NewGuid();
        var file = Guid.NewGuid();
        var bytes = "hello"u8.ToArray();
        try
        {
            await using (var output = await store.OpenForAppendAsync(session, file, 0, CancellationToken.None))
                await output.WriteAsync(bytes);
            var hash = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(bytes)).ToLowerInvariant();

            var path = await store.FinalizeAsync(session, file, bytes.Length, hash, "greeting.txt",
                Path.Combine(root, "out"), CancellationToken.None, "Trip/../../escape/Day 2");

            Assert.Equal(Path.Combine(root, "out", "Trip", "escape", "Day 2", "greeting.txt"), path);
            Assert.Equal(bytes, await File.ReadAllBytesAsync(path));
        }
        finally
        {
            Directory.Delete(root, recursive: true);
        }
    }
}
