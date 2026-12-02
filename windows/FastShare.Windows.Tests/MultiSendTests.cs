using System.Collections.Concurrent;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

/// <summary>Sending to several devices at once: each device goes its own way, and Stop ends them all.</summary>
public sealed class MultiSendTests
{
    private static readonly TimeSpan Wait = TimeSpan.FromSeconds(5);

    [Fact]
    public async Task EveryDeviceGetsItsOwnResult()
    {
        var results = await new MultiSend<string>().RunAsync(["a", "b", "c"], (_, _) => { }, (_, _, _) => Task.CompletedTask);
        Assert.Equal(3, results.Count);
        Assert.All(results.Values, result => Assert.Equal(DeviceResult.Done, result));
    }

    [Fact]
    public async Task OneDeviceFailingNeverStopsTheOthers()
    {
        var results = await new MultiSend<string>().RunAsync(["a", "b", "c", "d"], (_, _) => { }, async (target, _, _) =>
        {
            await Task.Yield();
            if (target == "b") throw new IOException("b went away");
        });
        Assert.Equal(DeviceResult.Failed("b went away"), results["b"]);
        Assert.Equal(DeviceResult.Done, results["a"]);
        Assert.Equal(DeviceResult.Done, results["c"]);
        Assert.Equal(DeviceResult.Done, results["d"]);
    }

    [Fact]
    public async Task NoMoreThanThreeSendAtOnceAndTheRestWait()
    {
        var running = 0;
        var peak = 0;
        var started = new ConcurrentBag<string>();
        var threeIn = new CountdownEvent(3);
        var release = new TaskCompletionSource();
        var run = new MultiSend<string>().RunAsync(["a", "b", "c", "d", "e"], (_, _) => { }, async (target, _, _) =>
        {
            started.Add(target);
            var now = Interlocked.Increment(ref running);
            lock (started) peak = Math.Max(peak, now);
            lock (threeIn) if (!threeIn.IsSet) threeIn.Signal(); // the later two arrive after the first three are in
            await release.Task;
            Interlocked.Decrement(ref running);
        });
        Assert.True(threeIn.Wait(Wait));
        await Task.Delay(100); // a fourth send would have started by now if the limit didn't hold
        Assert.Equal(3, started.Count);
        release.SetResult();
        var results = await run.WaitAsync(Wait);
        Assert.Equal(3, peak);
        Assert.Equal(5, results.Values.Count(result => result == DeviceResult.Done));
    }

    [Fact]
    public async Task StopEndsTheRunningSendsAndTheQueuedOnesNeverStart()
    {
        var multi = new MultiSend<string>();
        var started = new ConcurrentBag<string>();
        var threeIn = new CountdownEvent(3);
        var run = multi.RunAsync(["a", "b", "c", "d", "e"], (_, _) => { }, async (target, _, token) =>
        {
            started.Add(target);
            threeIn.Signal();
            await Task.Delay(Timeout.Infinite, token);
        });
        Assert.True(threeIn.Wait(Wait));
        multi.Stop();
        var results = await run.WaitAsync(Wait);
        Assert.Equal(3, started.Count);
        Assert.Equal(5, results.Count);
        Assert.All(results.Values, result => Assert.Equal(DeviceResult.Stopped, result));
    }

    [Fact]
    public async Task ASendThatFailsBecauseOfStopCountsAsStopped()
    {
        var multi = new MultiSend<string>();
        var inside = new TaskCompletionSource();
        var run = multi.RunAsync(["a"], (_, _) => { }, async (_, _, token) =>
        {
            inside.SetResult();
            // Like a real send: the closed connection surfaces as an I/O error, not a cancellation.
            try { await Task.Delay(Timeout.Infinite, token); }
            catch (OperationCanceledException) { throw new IOException("socket closed"); }
        });
        await inside.Task.WaitAsync(Wait);
        multi.Stop();
        var results = await run.WaitAsync(Wait);
        Assert.Equal(DeviceResult.Stopped, results["a"]);
    }

    [Fact]
    public async Task EachDeviceReportsItsOwnProgress()
    {
        var seen = new ConcurrentDictionary<string, List<DeviceProgress>>();
        await new MultiSend<string>().RunAsync(["a", "b"], (target, progress) =>
        {
            var list = seen.GetOrAdd(target, _ => []);
            lock (list) list.Add(progress);
        }, (target, report, _) =>
        {
            report(target == "a" ? 0.25 : 0.75);
            return target == "b" ? Task.FromException(new InvalidOperationException("nope")) : Task.CompletedTask;
        });
        Assert.Equal(new[] { DeviceProgress.Queued, DeviceProgress.Sending(0), DeviceProgress.Sending(0.25), DeviceProgress.Finished(DeviceResult.Done) }, seen["a"]);
        Assert.Equal(new[] { DeviceProgress.Queued, DeviceProgress.Sending(0), DeviceProgress.Sending(0.75), DeviceProgress.Finished(DeviceResult.Failed("nope")) }, seen["b"]);
    }

    [Fact]
    public async Task AFailureWithNoMessageStillSaysSomething()
    {
        var results = await new MultiSend<string>().RunAsync(["a"], (_, _) => { }, (_, _, _) => Task.FromException(new IOException("")));
        Assert.Equal(DeviceResult.Failed("Didn't finish"), results["a"]);
    }
}
