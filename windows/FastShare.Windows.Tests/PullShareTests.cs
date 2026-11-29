using System.IO;
using System.Net;
using FastShare.Protocol;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

public sealed class PullShareTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "fs-pull-" + Guid.NewGuid().ToString("N"));
    private readonly string _docs;
    private readonly string _secret;

    public PullShareTests()
    {
        _docs = Path.Combine(_root, "Documents");
        _secret = Path.Combine(_root, "secret.txt");
        Directory.CreateDirectory(Path.Combine(_docs, "Reports"));
        File.WriteAllText(Path.Combine(_docs, "readme.txt"), "hello");
        File.WriteAllText(Path.Combine(_docs, "Reports", "q4.pdf"), "pdf");
        File.WriteAllText(_secret, "not shared");
    }

    public void Dispose()
    {
        for (var attempt = 0; attempt < 5; attempt++)
        {
            try { Directory.Delete(_root, recursive: true); return; }
            catch (IOException) { Thread.Sleep(100); }
        }
    }

    private PullShare Share() => new(() => [_docs]);

    [Fact]
    public void TopLevelListsOnlyTheSharedFolders()
    {
        var (entries, _) = Share().List("")!.Value;
        var entry = Assert.Single(entries);
        Assert.Equal("Documents", entry.Name);
        Assert.True(entry.IsFolder);
    }

    [Fact]
    public void ListsFoldersFirstThenFiles()
    {
        var (entries, truncated) = Share().List("Documents")!.Value;
        Assert.False(truncated);
        Assert.Equal(["Reports", "readme.txt"], entries.Select(e => e.Name).ToArray());
        Assert.Equal(5, entries[1].Size);
    }

    [Theory]
    [InlineData("..")]
    [InlineData("Documents/..")]
    [InlineData("Documents/../secret.txt")]
    [InlineData("../secret.txt")]
    [InlineData("C:/Windows")]
    [InlineData("Documents/C:/Windows")]
    [InlineData("Other")]
    public void NothingOutsideTheSharedFoldersIsReachable(string path)
    {
        Assert.Null(Share().List(path));
        Assert.Null(Share().Resolve(path));
    }

    [Fact]
    public void ResolvesOneFileOrAWholeFolder()
    {
        var file = Share().Resolve("Documents/readme.txt")!.Value;
        Assert.Equal([Path.Combine(_docs, "readme.txt")], file.Files);

        var folder = Share().Resolve("Documents/Reports")!.Value;
        Assert.Equal([Path.Combine(_docs, "Reports", "q4.pdf")], folder.Files);
        Assert.Equal("Reports", folder.Folders[Path.Combine(_docs, "Reports", "q4.pdf")]);
    }

    [Fact]
    public void NothingIsSharedUntilAFolderIsAdded()
    {
        var none = new PullShare(() => []);
        Assert.Empty(none.List("")!.Value.Entries);
        Assert.Null(none.Resolve("Documents/readme.txt"));
    }

    [Fact]
    public void ALinkInsideASharedFolderCannotLeadOutside()
    {
        var link = Path.Combine(_docs, "escape");
        try { Directory.CreateSymbolicLink(link, _root); }
        catch (Exception error) when (error is UnauthorizedAccessException or IOException || error.GetType().Name.Contains("Privilege"))
        {
            return; // creating links needs a privilege this machine's user may not have
        }
        Assert.DoesNotContain(Share().List("Documents")!.Value.Entries, entry => entry.Name == "escape");
        Assert.Null(Share().Resolve("Documents/escape/secret.txt"));
    }

    [Fact]
    public void HiddenFilesAreNeverListed()
    {
        var hidden = Path.Combine(_docs, "hidden.txt");
        File.WriteAllText(hidden, "x");
        File.SetAttributes(hidden, FileAttributes.Hidden);
        Assert.DoesNotContain(Share().List("Documents")!.Value.Entries, entry => entry.Name == "hidden.txt");
    }

    [Fact]
    public async Task OnlyAPairedPhoneCanBrowseAndPullOverTls()
    {
        var sent = new List<(string Device, string[] Files)>();
        var share = Share();
        share.Send = (device, files, _) => { lock (sent) sent.Add((device.Name, files.ToArray())); return Task.CompletedTask; };
        var trust = new TrustStore();
        await using var server = new LanTransferServer(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
            (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback, port: 0, trust: trust, pull: share);
        var session = await server.StartAsync();
        using var pairedPhone = DeviceIdentity.CreateEphemeral();
        using var stranger = DeviceIdentity.CreateEphemeral();
        trust.Add(pairedPhone.Fingerprint, "Test phone", "127.0.0.1", session.Port);

        // A paired phone sees the shared folders and what is inside them.
        var top = await AskAsync<BrowseResultMessage>(session, pairedPhone, new BrowseRequestMessage("browse", ""));
        Assert.Equal(["Documents"], top.Entries.Select(e => e.Name).ToArray());
        var inside = await AskAsync<BrowseResultMessage>(session, pairedPhone, new BrowseRequestMessage("browse", "Documents/Reports"));
        Assert.Equal(["q4.pdf"], inside.Entries.Select(e => e.Name).ToArray());

        // It can pull a file: the PC starts sending it.
        var pulled = await AskAsync<PullResultMessage>(session, pairedPhone, new PullRequestMessage("pull", "Documents/readme.txt"));
        Assert.True(pulled.Accepted);
        Assert.Equal(1, pulled.FileCount);
        Assert.Equal(5, pulled.TotalBytes);
        await WaitUntil(() => { lock (sent) return sent.Count == 1; });
        Assert.Equal("Test phone", sent[0].Device);
        Assert.Equal([Path.Combine(_docs, "readme.txt")], sent[0].Files);

        // Anything outside the shared folders is refused, even for a paired phone.
        var outside = await AskAsync<ErrorMessage>(session, pairedPhone, new PullRequestMessage("pull", "../secret.txt"));
        Assert.Equal("notFound", outside.Code);

        // A device that was never paired gets nothing, not even a listing.
        var denied = await AskAsync<ErrorMessage>(session, stranger, new BrowseRequestMessage("browse", ""));
        Assert.Equal("denied", denied.Code);
        Assert.Single(sent);
    }


    [Fact]
    public async Task APairedPhoneGetsAPreviewOfASharedPictureAndNothingElse()
    {
        // A real picture in the shared folder and a text file that has no picture preview.
        var pixels = new byte[64 * 64 * 3];
        new Random(5).NextBytes(pixels);
        var encoder = new System.Windows.Media.Imaging.PngBitmapEncoder();
        encoder.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(System.Windows.Media.Imaging.BitmapSource.Create(
            64, 64, 96, 96, System.Windows.Media.PixelFormats.Bgr24, null, pixels, 64 * 3)));
        await using (var png = File.Create(Path.Combine(_docs, "picture.png"))) encoder.Save(png);

        var share = Share();
        share.Thumbnail = (path, size) => FastShare.Windows.Ui.Thumbnails.JpegAsync(path, size);
        var trust = new TrustStore();
        await using var server = new LanTransferServer(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
            (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback, port: 0, trust: trust, pull: share);
        var session = await server.StartAsync();
        using var pairedPhone = DeviceIdentity.CreateEphemeral();
        using var stranger = DeviceIdentity.CreateEphemeral();
        trust.Add(pairedPhone.Fingerprint, "Test phone", "127.0.0.1", session.Port);

        var preview = await AskAsync<ThumbResponseMessage>(session, pairedPhone, new ThumbRequestMessage("thumb", "Documents/picture.png", 128));
        Assert.NotNull(preview.Data);
        var bytes = Convert.FromBase64String(preview.Data!);
        Assert.True(bytes.Length is > 100 and <= 700 * 1024);
        Assert.Equal(0xFF, bytes[0]); Assert.Equal(0xD8, bytes[1]); // a JPEG

        // A file with no real preview is told "none": the phone draws its own badge.
        var none = await AskAsync<ThumbResponseMessage>(session, pairedPhone, new ThumbRequestMessage("thumb", "Documents/readme.txt", 128));
        Assert.Null(none.Data);

        // Outside the shared folders, a folder, or a missing file: refused. A stranger gets nothing.
        foreach (var bad in new[] { "../secret.txt", "Documents", "Documents/missing.png", "Documents/Reports" })
            Assert.Equal("notFound", (await AskAsync<ErrorMessage>(session, pairedPhone, new ThumbRequestMessage("thumb", bad, 128))).Code);
        Assert.Equal("denied", (await AskAsync<ErrorMessage>(session, stranger, new ThumbRequestMessage("thumb", "Documents/picture.png", 128))).Code);
    }


    [Fact]
    public void TheRealRecycleBinTakesAFileAndAFolder()
    {
        var file = Path.Combine(_root, "recycle-me.txt");
        File.WriteAllText(file, "bye");
        var folder = Path.Combine(_root, "recycle-folder");
        Directory.CreateDirectory(folder);
        File.WriteAllText(Path.Combine(folder, "inside.txt"), "x");
        Assert.True(RecycleBin.Send(file, false));
        Assert.True(RecycleBin.Send(folder, true));
        Assert.False(File.Exists(file));
        Assert.False(Directory.Exists(folder));
    }

    private static byte[] PngBytes(int size)
    {
        var pixels = new byte[size * size * 3];
        new Random(size).NextBytes(pixels);
        var encoder = new System.Windows.Media.Imaging.PngBitmapEncoder();
        encoder.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(System.Windows.Media.Imaging.BitmapSource.Create(
            size, size, 96, 96, System.Windows.Media.PixelFormats.Bgr24, null, pixels, size * 3)));
        using var stream = new MemoryStream();
        encoder.Save(stream);
        return stream.ToArray();
    }

    /// <summary>Sends [bytes] the way the phone does: in order, in pieces.</summary>
    private static (bool Ok, string? Message, string? Name) Upload(PullShare share, string folder, string name, byte[] bytes, string? replace = null, int piece = 4000)
    {
        (bool Ok, string? Message, string? Name) result = (false, "nothing sent", null);
        const string id = "0123456789abcdef";
        for (var offset = 0; offset < bytes.Length || offset == 0; offset += piece)
        {
            var part = bytes.Skip(offset).Take(piece).ToArray();
            result = share.Put(folder, name, id, offset, part, offset + piece >= bytes.Length, replace);
            if (!result.Ok) return result;
        }
        return result;
    }

    [Fact]
    public void ThePhoneCanReadAWholePictureInPieces()
    {
        var png = PngBytes(80);
        File.WriteAllBytes(Path.Combine(_docs, "pic.png"), png);
        var share = Share(); // reading needs no permission to change, only that the folder is shared
        var got = new List<byte>();
        long total = -1;
        while (got.Count < png.Length || total < 0)
        {
            var chunk = share.ReadChunk("Documents/pic.png", got.Count, 1500);
            Assert.NotNull(chunk);
            total = chunk!.Value.Total;
            got.AddRange(chunk.Value.Data);
        }
        Assert.Equal(png.Length, total);
        Assert.Equal(png, got.ToArray());
        Assert.Null(share.ReadChunk("Documents/readme.txt", 0, 100));       // not a picture
        Assert.Null(share.ReadChunk("../secret.txt", 0, 100));
        Assert.Null(share.ReadChunk("Documents/pic.png", png.Length + 1, 100));
    }

    [Fact]
    public void AnEditedPictureIsSavedAsACopyOrReplacesTheOriginalSafely()
    {
        var original = PngBytes(80);
        File.WriteAllBytes(Path.Combine(_docs, "pic.png"), original);
        var share = Editable();
        var edited = PngBytes(48);

        // A copy beside the original; a second copy with the same name gets a number, never overwrites.
        var first = Upload(share, "Documents", "pic (edited).png", edited);
        Assert.True(first.Ok, first.Message);
        Assert.Equal("pic (edited).png", first.Name);
        Assert.Equal(edited, File.ReadAllBytes(Path.Combine(_docs, "pic (edited).png")));
        Assert.Equal(original, File.ReadAllBytes(Path.Combine(_docs, "pic.png")));
        var second = Upload(share, "Documents", "pic (edited).png", PngBytes(40));
        Assert.Equal("pic (edited) (2).png", second.Name);
        Assert.Equal(edited, File.ReadAllBytes(Path.Combine(_docs, "pic (edited).png")));

        // Replacing: the original goes to the (test) bin first, then the new picture takes its place.
        var replaced = Upload(share, "Documents", "pic.png", PngBytes(32), replace: "Documents/pic.png");
        Assert.True(replaced.Ok, replaced.Message);
        Assert.Equal(original, File.ReadAllBytes(Path.Combine(_root, "bin", "pic.png")));
        Assert.NotEqual(original, File.ReadAllBytes(Path.Combine(_docs, "pic.png")));

        // No half-written side files are left behind.
        Assert.Empty(Directory.GetFiles(_docs, ".fastshare-upload-*", SearchOption.TopDirectoryOnly));
        Assert.Empty(Directory.GetFiles(_docs, "*.part", SearchOption.TopDirectoryOnly));
    }

    [Fact]
    public void BadPictureUploadsAreRefusedAndLeaveNothingBehind()
    {
        var share = Editable();
        var png = PngBytes(40);
        Assert.False(Upload(new PullShare(() => [_docs]), "Documents", "x.png", png).Ok);                       // changes not allowed here
        Assert.False(Upload(share, "Documents", "x.txt", png).Ok);                                               // not a picture name
        Assert.False(Upload(share, "Documents", "../x.png", png).Ok);
        Assert.False(Upload(share, "..", "x.png", png).Ok);
        Assert.False(Upload(share, "Other", "x.png", png).Ok);
        Assert.False(Upload(share, "Documents", "x.png", System.Text.Encoding.UTF8.GetBytes("this is not a picture at all")).Ok);
        Assert.False(Upload(share, "Documents", "x.png", png, replace: "Documents/readme.txt").Ok);             // can only replace a picture
        Assert.False(Upload(share, "Documents", "x.png", png, replace: "../secret.txt").Ok);
        // Out of order pieces are refused.
        Assert.True(share.Put("Documents", "x.png", "aaaaaaaaaaaaaaaa", 0, png[..10], false, null).Ok);
        Assert.False(share.Put("Documents", "x.png", "aaaaaaaaaaaaaaaa", 50, png[10..20], false, null).Ok);
        Assert.False(share.Put("Documents", "x.png", "ZZZ", 0, png, true, null).Ok);                             // bad upload id
        Assert.False(File.Exists(Path.Combine(_docs, "x.png")));
        Assert.Equal("hello", File.ReadAllText(Path.Combine(_docs, "readme.txt")));
        Assert.Equal("not shared", File.ReadAllText(_secret));
    }

    private PullShare Editable()
    {
        var share = new PullShare(() => [_docs], () => [_docs]);
        // The test must not touch the real Recycle Bin: "deleting" moves the item into a folder of its own.
        share.Recycle = (path, isFolder) =>
        {
            var bin = Path.Combine(_root, "bin"); Directory.CreateDirectory(bin);
            var to = Path.Combine(bin, Path.GetFileName(path));
            if (isFolder) Directory.Move(path, to); else File.Move(path, to);
            return true;
        };
        return share;
    }

    [Fact]
    public void ChangesWorkOnlyWhenTheFolderAllowsThem()
    {
        var browseOnly = Share();
        Assert.False(browseOnly.CanChange("Documents"));
        var refused = browseOnly.Change("delete", "Documents/readme.txt", null, null);
        Assert.False(refused.Ok);
        Assert.True(File.Exists(Path.Combine(_docs, "readme.txt")));

        var share = Editable();
        Assert.True(share.CanChange("Documents/Reports"));
        Assert.False(share.CanChange("Other"));

        Assert.True(share.Change("mkdir", "Documents", "Archive", null).Ok);
        Assert.True(Directory.Exists(Path.Combine(_docs, "Archive")));

        Assert.True(share.Change("rename", "Documents/readme.txt", "notes.txt", null).Ok);
        Assert.True(File.Exists(Path.Combine(_docs, "notes.txt")));
        Assert.False(File.Exists(Path.Combine(_docs, "readme.txt")));

        var twoLines = "line one" + Environment.NewLine + "line two";
        Assert.True(share.Change("writeText", "Documents/notes.txt", null, twoLines).Ok);
        Assert.Equal(twoLines, share.ReadText("Documents/notes.txt"));
        Assert.False(File.Exists(Path.Combine(_docs, "notes.txt.fastshare-tmp")));

        Assert.True(share.Change("delete", "Documents/Reports", null, null).Ok);
        Assert.False(Directory.Exists(Path.Combine(_docs, "Reports")));
        Assert.True(Directory.Exists(Path.Combine(_root, "bin", "Reports")));
    }

    [Theory]
    [InlineData("rename", "Documents", "x", null)]                       // the shared folder itself
    [InlineData("delete", "Documents", null, null)]
    [InlineData("rename", "Documents/readme.txt", "../escape.txt", null)]
    [InlineData("rename", "Documents/readme.txt", "a/b.txt", null)]
    [InlineData("rename", "Documents/readme.txt", "CON", null)]         // a device name, not a file
    [InlineData("rename", "Documents/readme.txt", "  ", null)]
    [InlineData("rename", "Documents/readme.txt", "Reports", null)]     // already there
    [InlineData("mkdir", "Documents", "Reports", null)]
    [InlineData("mkdir", "Documents", "..", null)]
    [InlineData("delete", "../secret.txt", null, null)]
    [InlineData("delete", "Documents/../secret.txt", null, null)]
    [InlineData("delete", "Other/readme.txt", null, null)]
    [InlineData("writeText", "Documents/Reports/q4.pdf", null, "x")]    // not a text file
    [InlineData("explode", "Documents/readme.txt", null, null)]
    public void UnsafeOrWrongChangesAreRefusedAndNothingChanges(string action, string path, string? name, string? text)
    {
        var share = Editable();
        var before = Directory.GetFileSystemEntries(_root, "*", SearchOption.AllDirectories).Order().ToArray();
        Assert.False(share.Change(action, path, name, text).Ok);
        Assert.Equal(before, Directory.GetFileSystemEntries(_root, "*", SearchOption.AllDirectories).Order().ToArray());
        Assert.Equal("not shared", File.ReadAllText(_secret));
    }

    [Fact]
    public void HiddenFilesAndOversizedTextCannotBeChanged()
    {
        var hidden = Path.Combine(_docs, "hidden.txt");
        File.WriteAllText(hidden, "x");
        File.SetAttributes(hidden, FileAttributes.Hidden);
        var share = Editable();
        Assert.False(share.Change("delete", "Documents/hidden.txt", null, null).Ok);
        Assert.False(share.Change("rename", "Documents/hidden.txt", "shown.txt", null).Ok);
        Assert.False(share.Change("writeText", "Documents/readme.txt", null, new string('a', PullShare.MaxTextBytes + 1)).Ok);
        Assert.Equal("hello", File.ReadAllText(Path.Combine(_docs, "readme.txt")));
    }

    [Fact]
    public async Task OnlyAPairedPhoneCanChangeFilesAndOnlyWhereAllowed()
    {
        var share = Editable();
        var trust = new TrustStore();
        await using var server = new LanTransferServer(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
            (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback, port: 0, trust: trust, pull: share);
        var session = await server.StartAsync();
        using var pairedPhone = DeviceIdentity.CreateEphemeral();
        using var stranger = DeviceIdentity.CreateEphemeral();
        trust.Add(pairedPhone.Fingerprint, "Test phone", "127.0.0.1", session.Port);

        // The listing tells the phone that this folder allows changes, so it can show the buttons.
        var listing = await AskAsync<BrowseResultMessage>(session, pairedPhone, new BrowseRequestMessage("browse", "Documents"));
        Assert.True(listing.CanChange);

        var text = await AskAsync<TextResponseMessage>(session, pairedPhone, new TextRequestMessage("text", "Documents/readme.txt"));
        Assert.Equal("hello", text.Text);
        Assert.Equal("notFound", (await AskAsync<ErrorMessage>(session, pairedPhone, new TextRequestMessage("text", "Documents/Reports/q4.pdf"))).Code);

        var renamed = await AskAsync<ChangeResultMessage>(session, pairedPhone, new ChangeRequestMessage("change", "rename", "Documents/readme.txt", "hello.txt", null));
        Assert.True(renamed.Ok);
        Assert.True(File.Exists(Path.Combine(_docs, "hello.txt")));

        var strangerTry = await AskAsync<ErrorMessage>(session, stranger, new ChangeRequestMessage("change", "delete", "Documents/hello.txt", null, null));
        Assert.Equal("denied", strangerTry.Code);
        Assert.True(File.Exists(Path.Combine(_docs, "hello.txt")));
    }

    private static async Task<T> AskAsync<T>(ReceiverSession session, DeviceIdentity identity, object request)
    {
        using var cancel = new CancellationTokenSource(TimeSpan.FromSeconds(20));
        using var client = new System.Net.Sockets.TcpClient();
        await client.ConnectAsync(IPAddress.Loopback, session.Port, cancel.Token);
        await using var tls = await Pairing.AuthenticateAsync(client, session.CertificateFingerprint, identity, cancel.Token);
        var payload = request switch
        {
            BrowseRequestMessage browse => ProtocolMessageCodec.Serialize(browse),
            PullRequestMessage pull => ProtocolMessageCodec.Serialize(pull),
            ThumbRequestMessage thumb => ProtocolMessageCodec.Serialize(thumb),
            ChangeRequestMessage change => ProtocolMessageCodec.Serialize(change),
            TextRequestMessage text => ProtocolMessageCodec.Serialize(text),
            _ => throw new ArgumentException("Unknown request"),
        };
        await ProtocolFrameCodec.WriteAsync(tls, payload, cancel.Token);
        return ProtocolMessageCodec.Deserialize<T>(await ProtocolFrameCodec.ReadAsync(tls, cancel.Token));
    }

    private static async Task WaitUntil(Func<bool> condition)
    {
        for (var i = 0; i < 100 && !condition(); i++) await Task.Delay(50);
        Assert.True(condition(), "Timed out waiting");
    }
}
