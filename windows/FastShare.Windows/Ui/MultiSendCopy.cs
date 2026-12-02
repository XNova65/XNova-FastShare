using FastShare.Windows.Networking;

namespace FastShare.Windows.Ui;

/// <summary>The words shown while sending to several devices at once (the same as the phone's).</summary>
public static class MultiSendCopy
{
    public const string Hint = "Ctrl+click or tick to pick several";

    public static string SendButton(int picked) => picked == 1 ? "Send to 1 device" : $"Send to {picked} devices";

    /// <summary>The line under Nearby: how many and how much while sending, then how it went.</summary>
    public static string Status(IReadOnlyList<DeviceProgress> devices, long eachBytes)
    {
        if (devices.Any(device => device.Kind != DeviceProgressKind.Finished))
            return $"Sending to {devices.Count} devices · {(devices.Count == 2 ? "Both at the same time" : "At the same time")} · {Sizes.Format(eachBytes)} each";
        var done = devices.Count(device => device.Result?.Kind == DeviceResultKind.Done);
        if (done == devices.Count) return $"Sent to {done} devices";
        // Not everyone has them: the files stay chosen, to try the others again.
        var how = done > 0 ? $"Sent to {done} of {devices.Count} devices"
            : devices.Any(device => device.Result?.Kind == DeviceResultKind.Stopped) ? "Stopped" : "Didn't send";
        return how + ". Your files are still chosen.";
    }

    public static string DeviceLabel(DeviceProgress progress) => progress.Kind switch
    {
        DeviceProgressKind.Queued => "Waiting",
        DeviceProgressKind.Sending => $"{(int)(progress.Fraction * 100)}%",
        _ => progress.Result?.Kind switch
        {
            DeviceResultKind.Done => "Done ✓",
            DeviceResultKind.Stopped => "Stopped",
            _ => "Didn't finish",
        },
    };
}
