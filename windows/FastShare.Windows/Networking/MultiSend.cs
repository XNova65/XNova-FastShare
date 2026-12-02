using System.Collections.Concurrent;

namespace FastShare.Windows.Networking;

public enum DeviceResultKind { Done, Failed, Stopped }

/// <summary>How a send to one of several devices ended.</summary>
public sealed record DeviceResult(DeviceResultKind Kind, string? Reason = null)
{
    public static readonly DeviceResult Done = new(DeviceResultKind.Done);
    public static readonly DeviceResult Stopped = new(DeviceResultKind.Stopped);
    public static DeviceResult Failed(string reason) => new(DeviceResultKind.Failed, reason);
}

public enum DeviceProgressKind { Queued, Sending, Finished }

/// <summary>Where a send to one of several devices is right now.</summary>
public sealed record DeviceProgress(DeviceProgressKind Kind, double Fraction = 0, DeviceResult? Result = null)
{
    public static readonly DeviceProgress Queued = new(DeviceProgressKind.Queued);
    public static DeviceProgress Sending(double fraction) => new(DeviceProgressKind.Sending, Math.Clamp(fraction, 0, 1));
    public static DeviceProgress Finished(DeviceResult result) => new(DeviceProgressKind.Finished, result.Kind == DeviceResultKind.Done ? 1 : 0, result);
}

/// <summary>
/// Sends the same files to several devices: up to three at a time, the rest wait their turn. Each device has its own
/// progress and result, one device failing never stops the others, and <see cref="Stop"/> ends them all.
/// The send itself is passed in, so this only decides what runs when.
/// </summary>
public sealed class MultiSend<T>(int maxParallel = 3) where T : notnull
{
    private readonly CancellationTokenSource _stop = new();

    public bool Stopped => _stop.IsCancellationRequested;

    /// <summary>Stops every send in progress; devices still waiting are not started.</summary>
    public void Stop()
    {
        try { _stop.Cancel(); } catch (ObjectDisposedException) { }
    }

    /// <summary>
    /// Sends to every target and finishes once all have, with one result per target. The send completes when that
    /// device has everything and throws when it didn't finish. <paramref name="onChange"/> can be called from several threads.
    /// </summary>
    public async Task<IReadOnlyDictionary<T, DeviceResult>> RunAsync(IReadOnlyList<T> targets, Action<T, DeviceProgress> onChange,
        Func<T, Action<double>, CancellationToken, Task> send)
    {
        var unique = targets.Distinct().ToList();
        var results = new ConcurrentDictionary<T, DeviceResult>();
        var queue = new ConcurrentQueue<T>(unique);
        foreach (var target in unique) onChange(target, DeviceProgress.Queued);
        var workers = Enumerable.Range(0, Math.Min(Math.Max(1, maxParallel), unique.Count)).Select(_ => Task.Run(async () =>
        {
            while (queue.TryDequeue(out var target))
            {
                var result = Stopped ? DeviceResult.Stopped : await SendOneAsync(target, onChange, send).ConfigureAwait(false);
                results[target] = result;
                onChange(target, DeviceProgress.Finished(result));
            }
        }));
        await Task.WhenAll(workers).ConfigureAwait(false);
        return unique.ToDictionary(target => target, target => results[target]);
    }

    private async Task<DeviceResult> SendOneAsync(T target, Action<T, DeviceProgress> onChange, Func<T, Action<double>, CancellationToken, Task> send)
    {
        onChange(target, DeviceProgress.Sending(0));
        try
        {
            await send(target, fraction => onChange(target, DeviceProgress.Sending(fraction)), _stop.Token).ConfigureAwait(false);
            return Stopped ? DeviceResult.Stopped : DeviceResult.Done;
        }
        catch (Exception error)
        {
            // Stop usually surfaces as a closed connection rather than a cancellation: either way it was stopped.
            return Stopped ? DeviceResult.Stopped
                : DeviceResult.Failed(string.IsNullOrWhiteSpace(error.Message) ? "Didn't finish" : error.Message);
        }
    }
}
