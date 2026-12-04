using System.IO;
using System.Net;
using System.Reflection;
using System.Security.Cryptography;
using System.Threading;
using System.Windows.Controls;
using FastShare.Windows.Networking;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>How a transfer is timed for the done screen and History: first byte to last, nothing else.</summary>
[Collection("MainWindow")]
public sealed class TransferTimingTests
{
    /// <summary>A clock the test moves by hand.</summary>
    private sealed class Clock { public double Now; }

    [Fact]
    public void TheRepeatedFullTotalAfterTheAckDoesNotStartANewWindow()
    {
        var clock = new Clock();
        var window = new ByteWindow(() => clock.Now);
        window.Report(0, 50_000_000);
        clock.Now = 2.0;
        window.Report(50_000_000, 50_000_000);
        // The receiver's ack comes in and the last file's full total is reported once more.
        clock.Now = 2.1;
        window.Report(50_000_000, 50_000_000);
        Assert.Equal((2.0, 50_000_000L, 50_000_000L), window.Last);
        Assert.Equal(("25.0 MB/s", "2.0 s"), DoneNumbers.For(50_000_000, 9, window.Last));
    }

    [Fact]
    public void AResetForgetsTheWindowAndANewTransferStartsAfresh()
    {
        var clock = new Clock();
        var window = new ByteWindow(() => clock.Now);
        window.Report(0, 1_000);
        clock.Now = 1;
        window.Report(400, 1_000);
        window.Reset();
        Assert.Null(window.Last);
        Assert.False(window.Running);
        clock.Now = 5;
        window.Report(0, 1_000);
        clock.Now = 6.5;
        window.Report(1_000, 1_000);
        Assert.Equal((1.5, 1_000L, 1_000L), window.Last);
    }

    /// <summary>
    /// A window that started late (the first report came when most of the bytes were already across) can't give a fair
    /// speed for a sub-second transfer: no speed rather than a made-up one ("0.8 MB/s" for 9 MB at 45 MB/s).
    /// </summary>
    [Fact]
    public void AWindowThatMissedMostOfTheBytesShowsNoSpeed()
    {
        var (speed, time) = DoneNumbers.For(9_000_000, 3.0, (0.5, 400_000, 9_000_000));
        Assert.Null(speed);
        Assert.Equal(DoneNumbers.UnderASecond, time);
    }

    [Fact]
    public void HistoryGetsTheSameSecondsAsTheDoneScreen()
    {
        Assert.Equal(0.03, DoneNumbers.Seconds(620_000, 14.7, (0.03, 620_000, 620_000)));
        Assert.Equal(14.7, DoneNumbers.Seconds(620_000, 14.7, null));
        Assert.Equal(14.7, DoneNumbers.Seconds(620_000, 14.7, (0.03, 100, 100)));
    }

    /// <summary>
    /// Both ends report the moment the first file's bytes start (with what had moved by then), so the window opens at the
    /// first byte rather than at the first 200 ms report.
    /// </summary>
    [Fact]
    public async Task SenderAndReceiverReportWhenTheBytesStart()
    {
        var root = Path.Combine(Path.GetTempPath(), "fs-timing-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(root);
        try
        {
            var file = Path.Combine(root, "a.bin");
            File.WriteAllBytes(file, RandomNumberGenerator.GetBytes(300_000));
            var received = new Recorder();
            var sent = new Recorder();
            var server = new LanTransferServer(Path.Combine(root, "partial"), Path.Combine(root, "out"),
                (_, _) => Task.FromResult(true), received, bindAddressOverride: IPAddress.Loopback, port: 0);
            await using (server)
            using (var identity = DeviceIdentity.CreateEphemeral())
            {
                var session = await server.StartAsync();
                await new LanTransferClient(identity).SendAsync("127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint,
                    "test sender", [file], [Guid.NewGuid().ToString("N")], (_, _) => Task.FromResult(true), sent);
            }
            Assert.Equal(0, sent.First!.CompletedBytes);
            await WaitFor(() => received.First is not null);
            Assert.Equal(0, received.First!.CompletedBytes);
        }
        finally
        {
            try { Directory.Delete(root, recursive: true); } catch (IOException) { }
        }
    }

    /// <summary>The window is forgotten when files start arriving, so a stale one from an earlier transfer can't time them.</summary>
    [Fact]
    public void ArrivingFilesStartAFreshWindow() => OnUiThread(() =>
    {
        var main = new MainWindow { Left = -20_000, Top = -20_000, ShowInTaskbar = false, ShowActivated = false };
        main.Show();
        try
        {
            var window = (ByteWindow)typeof(MainWindow).GetField("_bytes", BindingFlags.Instance | BindingFlags.NonPublic)!.GetValue(main)!;
            window.Report(0, 5_000);
            window.Report(1_000, 5_000);
            var offer = new IncomingOffer("Redmi 9 Power", [new FastShare.Protocol.TransferFile(Guid.NewGuid().ToString("N"), "a.jpg", "image/jpeg", 5_000)]);
            typeof(MainWindow).GetMethod("OnReceiveStarted", BindingFlags.Instance | BindingFlags.NonPublic)!.Invoke(main, [offer]);
            Pump();
            Assert.False(window.Running);
            Assert.Null(window.Last);
        }
        finally { main.Close(); }
    });

    private sealed class Recorder : IProgress<TransferProgress>
    {
        public TransferProgress? First;
        public void Report(TransferProgress value) { lock (this) First ??= value; }
    }

    private static async Task WaitFor(Func<bool> done)
    {
        for (var i = 0; i < 100 && !done(); i++) await Task.Delay(20);
    }

    private static void Pump()
    {
        var until = DateTime.UtcNow.AddMilliseconds(200);
        while (DateTime.UtcNow < until)
        {
            var frame = new System.Windows.Threading.DispatcherFrame();
            System.Windows.Threading.Dispatcher.CurrentDispatcher.BeginInvoke(System.Windows.Threading.DispatcherPriority.Background, () => frame.Continue = false);
            System.Windows.Threading.Dispatcher.PushFrame(frame);
        }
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
