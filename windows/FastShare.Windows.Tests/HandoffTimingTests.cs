using System.IO;
using System.Net;
using System.Security.Cryptography;
using FastShare.Windows.Networking;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>
/// A transfer that moves from Wi-Fi to the direct link half way is timed as one transfer, from its first byte on Wi-Fi
/// to its last on the link, on both ends; and a batch of empty files is timed as nothing, not as protocol round trips.
/// </summary>
[Collection("MainWindow")]
public sealed class HandoffTimingTests
{
    /// <summary>
    /// The phone sends over Wi-Fi, then moves the rest to the direct link (a second receiver on this PC). History gets
    /// the whole transfer's time, gap included, and every byte that moved, not just the link's share.
    /// </summary>
    [Fact]
    public async Task AReceiveMovedToTheDirectLinkIsTimedFromItsFirstByteOnWifi()
    {
        var root = Path.Combine(Path.GetTempPath(), "fs-handoff-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(root);
        try
        {
            const int size = 3_000_000;
            var file = Path.Combine(root, "a.bin");
            File.WriteAllBytes(file, RandomNumberGenerator.GetBytes(size));
            string[] ids = [Guid.NewGuid().ToString("N")];
            var summaries = new List<ReceivedSummary>();
            using var pc = DeviceIdentity.CreateEphemeral();
            using var phone = DeviceIdentity.CreateEphemeral();
            var partial = Path.Combine(root, "partial");
            var output = Path.Combine(root, "out");
            // Two receivers with this PC's one identity, as the Wi-Fi one and the direct link's are.
            var wifi = new LanTransferServer(partial, output, (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback,
                port: 0, identity: pc, received: done => { lock (summaries) summaries.Add(done); });
            var link = new LanTransferServer(partial, output, (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback,
                port: 0, identity: pc, received: done => { lock (summaries) summaries.Add(done); }, directLink: true);
            await using (wifi)
            await using (link)
            {
                var overWifi = await wifi.StartAsync();
                var overLink = await link.StartAsync();
                Assert.Equal(overWifi.SessionId, overLink.SessionId);
                var sender = new LanTransferClient(phone);
                sender.RequestHandOff();
                var moved = await Assert.ThrowsAsync<TransferMovedException>(() => sender.SendAsync("127.0.0.1", overWifi.Port,
                    overWifi.SessionId, overWifi.CertificateFingerprint, "Pixel 9", [file], ids, (_, _) => Task.FromResult(true)));
                Assert.InRange(moved.SentBytes, 1, size - 1);
                // The link takes a moment to be ready.
                await Task.Delay(1_200);
                await new LanTransferClient(phone).SendAsync("127.0.0.1", overLink.Port, overLink.SessionId, overLink.CertificateFingerprint,
                    "Pixel 9", [file], ids, (_, _) => Task.FromResult(true));
                for (var i = 0; i < 100 && summaries.Count == 0; i++) await Task.Delay(20);
            }
            var summary = Assert.Single(summaries);
            Assert.NotNull(summary.Seconds);
            Assert.InRange(summary.Seconds!.Value, 1.0, 30);
            Assert.Equal(size, summary.MovedBytes);
            Assert.Equal(summary.Seconds, App.ReceivedHistory(summary, [file], sinceOffer: 0.2).Seconds);
        }
        finally
        {
            try { Directory.Delete(root, recursive: true); } catch (IOException) { }
        }
    }

    /// <summary>
    /// The phone hands off, the link never forms, and it sends the same files over Wi-Fi again: that is a new receive,
    /// not timed from the abandoned one (no idle gap or Accept wait in it), and it never counts more bytes than it moved.
    /// </summary>
    [Fact]
    public async Task AHandoffWhoseLinkNeverFormedIsNotCarriedIntoAWifiResend()
    {
        await WithTwoReceivers(async (wifi, _, phone, file, ids, summaries) =>
        {
            var moved = await HandOffAsync(phone, wifi, file, ids);
            await Task.Delay(1_200);
            await new LanTransferClient(phone).SendAsync("127.0.0.1", wifi.Port, wifi.SessionId, wifi.CertificateFingerprint,
                "Pixel 9", [file], ids, (_, _) => Task.FromResult(true));
            var summary = await OneSummary(summaries);
            Assert.InRange(summary.Seconds!.Value, 0, 1.0);
            Assert.Equal(Size - moved, summary.MovedBytes);
        });
    }

    /// <summary>
    /// A record left by an earlier handoff whose bytes are no longer on disk (it was cancelled, or its link failed and
    /// the partial was dropped) is not used by the link's receiver: it would count bytes this receive never had.
    /// </summary>
    [Fact]
    public async Task AStaleRecordWhoseBytesAreGoneIsNotCarried()
    {
        await WithTwoReceivers(async (_, link, phone, file, ids, summaries) =>
        {
            HandoffClocks.Shared.Leave(link.SessionId, phone.Fingerprint, ids,
                System.Diagnostics.Stopwatch.GetTimestamp() - 5 * System.Diagnostics.Stopwatch.Frequency, 2_000_000);
            await new LanTransferClient(phone).SendAsync("127.0.0.1", link.Port, link.SessionId, link.CertificateFingerprint,
                "Pixel 9", [file], ids, (_, _) => Task.FromResult(true));
            var summary = await OneSummary(summaries);
            Assert.InRange(summary.Seconds!.Value, 0, 1.0);
            Assert.Equal(Size, summary.MovedBytes);
        });
    }

    /// <summary>A record claiming more bytes than the transfer has is refused: MovedBytes never exceeds the total.</summary>
    [Fact]
    public async Task MovedBytesNeverExceedTheTotal()
    {
        await WithTwoReceivers(async (wifi, link, phone, file, ids, summaries) =>
        {
            var moved = await HandOffAsync(phone, wifi, file, ids);
            await Task.Delay(300);
            HandoffClocks.Shared.Leave(link.SessionId, phone.Fingerprint, ids, System.Diagnostics.Stopwatch.GetTimestamp(), Size + 1);
            await new LanTransferClient(phone).SendAsync("127.0.0.1", link.Port, link.SessionId, link.CertificateFingerprint,
                "Pixel 9", [file], ids, (_, _) => Task.FromResult(true));
            var summary = await OneSummary(summaries);
            Assert.InRange(summary.MovedBytes, 1, Size);
            Assert.Equal(Size - moved, summary.MovedBytes);
        });
    }

    private const int Size = 3_000_000;

    private static async Task<long> HandOffAsync(DeviceIdentity phone, ReceiverSession wifi, string file, string[] ids)
    {
        var sender = new LanTransferClient(phone);
        sender.RequestHandOff();
        var moved = await Assert.ThrowsAsync<TransferMovedException>(() => sender.SendAsync("127.0.0.1", wifi.Port,
            wifi.SessionId, wifi.CertificateFingerprint, "Pixel 9", [file], ids, (_, _) => Task.FromResult(true)));
        Assert.InRange(moved.SentBytes, 1, Size - 1);
        return moved.SentBytes;
    }

    private static async Task<ReceivedSummary> OneSummary(List<ReceivedSummary> summaries)
    {
        for (var i = 0; i < 150; i++)
        {
            lock (summaries) if (summaries.Count > 0) break;
            await Task.Delay(20);
        }
        lock (summaries)
        {
            var summary = Assert.Single(summaries);
            Assert.NotNull(summary.Seconds);
            return summary;
        }
    }

    /// <summary>This PC's Wi-Fi receiver and its direct link's (one identity, one partial store) and a phone with a 3 MB file.</summary>
    private static async Task WithTwoReceivers(
        Func<ReceiverSession, ReceiverSession, DeviceIdentity, string, string[], List<ReceivedSummary>, Task> test)
    {
        var root = Path.Combine(Path.GetTempPath(), "fs-handoff-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(root);
        try
        {
            var file = Path.Combine(root, "a.bin");
            File.WriteAllBytes(file, RandomNumberGenerator.GetBytes(Size));
            string[] ids = [Guid.NewGuid().ToString("N")];
            var summaries = new List<ReceivedSummary>();
            using var pc = DeviceIdentity.CreateEphemeral();
            using var phone = DeviceIdentity.CreateEphemeral();
            var partial = Path.Combine(root, "partial");
            var output = Path.Combine(root, "out");
            var wifi = new LanTransferServer(partial, output, (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback,
                port: 0, identity: pc, received: done => { lock (summaries) summaries.Add(done); });
            var link = new LanTransferServer(partial, output, (_, _) => Task.FromResult(true), bindAddressOverride: IPAddress.Loopback,
                port: 0, identity: pc, received: done => { lock (summaries) summaries.Add(done); }, directLink: true);
            await using (wifi)
            await using (link)
                await test(await wifi.StartAsync(), await link.StartAsync(), phone, file, ids, summaries);
        }
        finally
        {
            try { Directory.Delete(root, recursive: true); } catch (IOException) { }
        }
    }

    /// <summary>A record lasts about 30 seconds: long enough for the link to form, too short to meet a later send.</summary>
    [Fact]
    public void AHandoffRecordLastsAboutThirtySeconds()
    {
        long now = 0;
        var clocks = new HandoffClocks(clockMillis: () => now);
        clocks.Leave("session", "phone", ["a"], 1, 2);
        now = 29_999;
        Assert.Equal((1L, 2L), clocks.Take("session", "phone", ["a"]));
        clocks.Leave("session", "phone", ["a"], 1, 2);
        now += 30_000;
        Assert.Null(clocks.Take("session", "phone", ["a"]));
    }

    /// <summary>What the Wi-Fi receiver leaves for the link's: only that sender's very same files, once, and not for long.</summary>
    [Fact]
    public void AHandoffClockIsTakenOnceByTheSameSendersSameFiles()
    {
        long now = 0;
        var clocks = new HandoffClocks(TimeSpan.FromMinutes(2), () => now);
        string[] files = ["a", "b"];
        clocks.Leave("session", "phone", files, firstByteAt: 1234, movedBytes: 500);
        Assert.Null(clocks.Take("session", "other phone", files));
        Assert.Null(clocks.Take("session", "phone", ["a"]));
        Assert.Null(clocks.Take("other session", "phone", files));
        Assert.Equal((1234L, 500L), clocks.Take("session", "PHONE", files));
        Assert.Null(clocks.Take("session", "phone", files));

        clocks.Leave("session", "phone", files, 1, 2);
        now = (long)TimeSpan.FromMinutes(2).TotalMilliseconds;
        Assert.Null(clocks.Take("session", "phone", files));
        // A sender that can't be told apart from another leaves nothing.
        clocks.Leave("session", null, files, 1, 2);
        Assert.Null(clocks.Take("session", null, files));
    }

    /// <summary>
    /// The sending side has no such gap: its byte window is not reset when the link takes over, and the link's client
    /// reports from where Wi-Fi stopped, so the window runs from the first byte on Wi-Fi to the last on the link.
    /// </summary>
    [Fact]
    public void ASendMovedToTheDirectLinkIsTimedAcrossTheSwitch()
    {
        double now = 0;
        var window = new ByteWindow(() => now);
        const long total = 100_000_000;
        window.Report(0, total);
        now = 2;
        window.Report(30_000_000, total);
        // Wi-Fi stops; the link forms; the link's client starts at the resume offset.
        now = 3;
        window.Report(30_000_000, total);
        now = 5;
        window.Report(total, total);
        Assert.Equal((5.0, total, total), window.Last);
        Assert.Equal(5.0, DoneNumbers.Seconds(total, 9, window.Last));
    }

    /// <summary>A batch of empty files moves no bytes: it takes no time and has no speed, rather than the round trips' time.</summary>
    [Fact]
    public async Task ABatchOfEmptyFilesIsTimedAsNothing()
    {
        var root = Path.Combine(Path.GetTempPath(), "fs-empty-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(root);
        try
        {
            var files = Enumerable.Range(0, 3).Select(i => Path.Combine(root, $"empty{i}.txt")).ToArray();
            foreach (var path in files) File.WriteAllBytes(path, []);
            ReceivedSummary? summary = null;
            var server = new LanTransferServer(Path.Combine(root, "partial"), Path.Combine(root, "out"), (_, _) => Task.FromResult(true),
                bindAddressOverride: IPAddress.Loopback, port: 0, received: done => summary = done);
            await using (server)
            using (var identity = DeviceIdentity.CreateEphemeral())
            {
                var session = await server.StartAsync();
                await new LanTransferClient(identity).SendAsync("127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint,
                    "Pixel 9", files, files.Select(_ => Guid.NewGuid().ToString("N")).ToArray(), (_, _) => Task.FromResult(true));
                for (var i = 0; i < 100 && summary is null; i++) await Task.Delay(20);
            }
            Assert.NotNull(summary);
            Assert.Equal(0, summary!.Seconds);
            Assert.Equal(0, summary.MovedBytes);
            Assert.Equal(0, App.ReceivedHistory(summary, files, sinceOffer: 7.0).Seconds);
            Assert.Equal((null, DoneNumbers.UnderASecond), DoneNumbers.For(0, 7.0, MainWindow.ReceivedWindow(summary)));
        }
        finally
        {
            try { Directory.Delete(root, recursive: true); } catch (IOException) { }
        }
    }

    /// <summary>On the sending side the window never closes for an empty batch (its total is 0): the numbers say nothing moved.</summary>
    [Fact]
    public void AnEmptySendShowsNoSpeedAndNoTime()
    {
        Assert.Equal((null, DoneNumbers.UnderASecond), DoneNumbers.For(0, 7.0, (2.3, 0, 0)));
        Assert.Equal((null, DoneNumbers.UnderASecond), DoneNumbers.For(0, 7.0, null));
        Assert.Equal(0, DoneNumbers.Seconds(0, 7.0, (2.3, 0, 0)));
        Assert.Equal(0, DoneNumbers.Seconds(0, 7.0, null));
    }
}
