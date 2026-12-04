using System.IO;
using System.Net;
using System.Reflection;
using System.Security.Cryptography;
using System.Threading;
using System.Windows;
using FastShare.Windows.Networking;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>Receive timing measured where the bytes arrive, the prompt lined up with the card, and the picture guard.</summary>
[Collection("MainWindow")]
public sealed class ReReviewTests
{
    /// <summary>
    /// The receiver times first byte to last byte itself: the wait for Accept (here 1.5 s) isn't in it, and it says how
    /// many bytes came over the link.
    /// </summary>
    [Fact]
    public async Task TheReceiverTimesTheBytesNotTheWaitForAccept()
    {
        var root = Path.Combine(Path.GetTempPath(), "fs-rtime-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(root);
        try
        {
            var file = Path.Combine(root, "a.bin");
            File.WriteAllBytes(file, RandomNumberGenerator.GetBytes(300_000));
            ReceivedSummary? summary = null;
            var server = new LanTransferServer(Path.Combine(root, "partial"), Path.Combine(root, "out"),
                async (_, _) => { await Task.Delay(1_500); return true; },
                bindAddressOverride: IPAddress.Loopback, port: 0, received: done => summary = done);
            await using (server)
            using (var identity = DeviceIdentity.CreateEphemeral())
            {
                var session = await server.StartAsync();
                await new LanTransferClient(identity).SendAsync("127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint,
                    "test sender", [file], [Guid.NewGuid().ToString("N")], (_, _) => Task.FromResult(true));
                for (var i = 0; i < 100 && summary is null; i++) await Task.Delay(20);
            }
            Assert.NotNull(summary);
            Assert.NotNull(summary!.Seconds);
            Assert.InRange(summary.Seconds!.Value, 0, 1.0);
            Assert.Equal(300_000, summary.MovedBytes);
        }
        finally
        {
            try { Directory.Delete(root, recursive: true); } catch (IOException) { }
        }
    }

    /// <summary>History keeps the receiver's own first-to-last-byte time, not the time since the offer arrived.</summary>
    [Fact]
    public void AReceivedHistoryEntryKeepsTheBytesTime()
    {
        var summary = new ReceivedSummary("Redmi 9 Power", 1, 3_700_000, false, @"C:\x\VID.mp4", [@"C:\x\VID.mp4"], 1.4, 3_700_000);
        Assert.Equal(1.4, App.ReceivedHistory(summary, [@"C:\x\VID.mp4"], sinceOffer: 14.7).Seconds);
        // No bytes timed (every file was already here): the time since the offer is all there is.
        var none = summary with { Seconds = null, MovedBytes = 0 };
        Assert.Equal(14.7, App.ReceivedHistory(none, [@"C:\x\VID.mp4"], sinceOffer: 14.7).Seconds);
    }

    /// <summary>The done screen shows the same time History keeps for a receive.</summary>
    [Fact]
    public void TheReceivedDoneScreenUsesTheReceiversTime()
    {
        var summary = new ReceivedSummary("Redmi 9 Power", 1, 3_700_000, false, null, null, 1.4, 3_700_000);
        Assert.Equal((1.4, 3_700_000L, 3_700_000L), MainWindow.ReceivedWindow(summary));
        Assert.Null(MainWindow.ReceivedWindow(summary with { Seconds = null }));
    }

    /// <summary>The prompt's card and the receive card share their right edge.</summary>
    [Theory]
    [InlineData(400)]
    [InlineData(432)]
    public void ThePromptLinesUpWithTheReceiveCard(double promptWidth)
    {
        var area = new Rect(0, 0, 1920, 1032);
        const double promptMargin = 12, cardWindow = 432;
        var cardRight = ReceiveCard.Place(area, new Size(cardWindow, 180)).X + cardWindow - ReceiveCard.ShadowRoom;
        var promptCardRight = PromptWindow.LeftFor(area, promptWidth) + promptWidth - promptMargin;
        Assert.Equal(cardRight, promptCardRight, 3);
    }

    /// <summary>A report from a receive going on behind a send doesn't get into the send's byte window.</summary>
    [Fact]
    public void ReceiveProgressStaysOutOfASendsWindow() => OnUiThread(() =>
    {
        var main = new MainWindow { Left = -20_000, Top = -20_000, ShowInTaskbar = false, ShowActivated = false };
        main.Show();
        try
        {
            var rows = new List<FileRow> { new("a.bin", "1 MB", "") };
            typeof(MainWindow).GetMethod("BeginTransferView", BindingFlags.Instance | BindingFlags.NonPublic)!.Invoke(main, ["Pixel 9", false, rows, false]);
            var window = (ByteWindow)typeof(MainWindow).GetField("_bytes", BindingFlags.Instance | BindingFlags.NonPublic)!.GetValue(main)!;
            var update = typeof(MainWindow).GetMethod("UpdateProgress", BindingFlags.Instance | BindingFlags.NonPublic)!;
            update.Invoke(main, [new TransferProgress("Receiving", "photo.jpg", 100, 9_000, 0)]);
            Assert.Null(window.Last);
            update.Invoke(main, [new TransferProgress("Sending", "a.bin", 0, 1_000_000, 0)]);
            Assert.NotNull(window.Last);
            Assert.Equal(1_000_000, window.Last!.Value.Total);
        }
        finally { main.Close(); }
    });

    /// <summary>
    /// No XAML picture is bound straight to an Image or ImageBrush, whatever the property is called, except the few
    /// real icons and avatars listed here; file pictures go through RoundedPicture.
    /// </summary>
    [Fact]
    public void OnlyListedIconsBindAnImageDirectly()
    {
        string[] allowed = ["Photo"]; // a device's round avatar on its Nearby tile
        var seen = new HashSet<string>(StringComparer.Ordinal);
        var root = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "FastShare.Windows"));
        var obj = Path.DirectorySeparatorChar + "obj" + Path.DirectorySeparatorChar;
        foreach (var file in Directory.GetFiles(root, "*.xaml", SearchOption.AllDirectories).Where(path => !path.Contains(obj)))
            foreach (var (element, path) in XamlImageBindings.In(File.ReadAllText(file)))
            {
                Assert.True(allowed.Contains(path),
                    $"{Path.GetFileName(file)}: an {element} is bound to {(path.Length == 0 ? "its whole item" : path)}; use RoundedPicture, or list a real icon here");
                seen.Add(path);
            }
        // The guard really reads the XAML: the one listed avatar binding is found.
        Assert.Equal(allowed, seen.Order().ToArray());
    }

    /// <summary>The picture guard reads each real binding, however it is written, and nothing that only looks like one.</summary>
    [Fact]
    public void ThePictureGuardReadsEveryWayABindingIsWritten()
    {
        (string, string)[] Found(string xaml) => XamlImageBindings.In(xaml).ToArray();
        Assert.Equal([("Image", "Thumb")], Found(@"<Image Width=""40"" Source=""{Binding Thumb}""/>"));
        Assert.Equal([("Image", "Thumb")], Found(@"<Image Source=""{Binding Path=Thumb}""/>"));
        Assert.Equal([("Image", "Thumb")], Found(@"<Image Source=""{Binding Mode=OneWay, Path=Thumb}""/>"));
        Assert.Equal([("Image", "Thumb")], Found(@"<Image Source=""{Binding Thumb, Converter={StaticResource Pictures}}""/>"));
        Assert.Equal([("Image", "Thumb")], Found("<Image\n    x:Name=\"Big\"\n    Source = \"{Binding Thumb}\" />"));
        Assert.Equal([("Image", "")], Found(@"<Image Source=""{Binding}""/>"));
        Assert.Equal([("ImageBrush", "Picture.Small")], Found(@"<ImageBrush Stretch=""UniformToFill"" ImageSource=""{Binding Picture.Small}""/>"));
        // Not a picture binding: another element, another attribute, a fixed picture, the wrong attribute for the element.
        Assert.Empty(Found(@"<ImageButton Source=""{Binding Thumb}""/>"));
        Assert.Empty(Found(@"<Image IconSource=""{Binding Thumb}"" Source=""Assets/logo.png""/>"));
        Assert.Empty(Found(@"<Image Tag=""Source={Binding Thumb}""/>"));
        Assert.Empty(Found(@"<Image ImageSource=""{Binding Thumb}""/>"));
        Assert.Empty(Found(@"<ImageBrush Source=""{Binding Thumb}""/>"));
        Assert.Empty(Found(@"<Image Source=""{StaticResource Logo}""/>"));
    }

    private static void OnUiThread(Action action)
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            SynchronizationContext.SetSynchronizationContext(new System.Windows.Threading.DispatcherSynchronizationContext());
            try { action(); } catch (Exception error) { failure = error; }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
    }
}
