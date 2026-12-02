using FastShare.Windows.Networking;

namespace FastShare.Windows.Ui;

/// <summary>The words shown while sending to several devices at once (the same as the phone's).</summary>
public static class MultiSendCopy
{
    public const string Hint = "Ctrl+click or tick to pick several";

    public static string SendButton(int picked) => picked == 1 ? "Send to 1 device" : $"Send to {picked} devices";

    /// <summary>
    /// The line under Nearby: how many and how much while sending, then how it went. Files added to the send show instead of
    /// how much; <paramref name="sendingTo"/> is how many devices the files now moving go to, when that's fewer than all.
    /// </summary>
    public static string Status(IReadOnlyList<DeviceProgress> devices, long eachBytes, int added = 0, int? sendingTo = null)
    {
        var moving = devices.Any(device => device.Kind != DeviceProgressKind.Finished);
        if (moving && added > 0) return $"Sending to {devices.Count} devices · {AddedFilesCopy.Subtitle(added)}";
        if (moving && sendingTo == 1 && devices.Count > 1) return $"Sending to 1 device · {Sizes.Format(eachBytes)}";
        if (moving)
            return $"Sending to {devices.Count} devices · {((sendingTo ?? devices.Count) == 2 ? "Both at the same time" : "At the same time")} · {Sizes.Format(eachBytes)} each";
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
