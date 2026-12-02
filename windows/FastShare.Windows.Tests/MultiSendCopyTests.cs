using FastShare.Windows.Networking;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

public sealed class MultiSendCopyTests
{
    private static readonly DeviceProgress Done = DeviceProgress.Finished(DeviceResult.Done);
    private static readonly DeviceProgress Failed = DeviceProgress.Finished(DeviceResult.Failed("gone"));
    private static readonly DeviceProgress Stopped = DeviceProgress.Finished(DeviceResult.Stopped);

    [Fact]
    public void TheButtonSaysHowManyArePicked()
    {
        Assert.Equal("Send to 2 devices", MultiSendCopy.SendButton(2));
        Assert.Equal("Send to 1 device", MultiSendCopy.SendButton(1));
    }

    [Fact]
    public void TheLineSaysHowManyAndHowMuchWhileSending()
    {
        Assert.Equal("Sending to 2 devices · Both at the same time · 1.20 GB each",
            MultiSendCopy.Status([DeviceProgress.Sending(0.3), DeviceProgress.Queued], 1_200_000_000));
        Assert.Equal("Sending to 3 devices · At the same time · 64.0 MB each",
            MultiSendCopy.Status([DeviceProgress.Sending(0.3), DeviceProgress.Queued, Done], 64_000_000));
    }

    [Fact]
    public void TheLineSaysHowItWentOnceEveryDeviceHasFinished()
    {
        Assert.Equal("Sent to 2 devices", MultiSendCopy.Status([Done, Done], 1));
        Assert.Equal("Sent to 1 of 2 devices. Your files are still chosen.", MultiSendCopy.Status([Done, Failed], 1));
        Assert.Equal("Stopped. Your files are still chosen.", MultiSendCopy.Status([Stopped, Stopped], 1));
        Assert.Equal("Didn't send. Your files are still chosen.", MultiSendCopy.Status([Failed, Failed], 1));
    }

    [Fact]
    public void EachDeviceSaysWhereItsSendIs()
    {
        Assert.Equal("Waiting", MultiSendCopy.DeviceLabel(DeviceProgress.Queued));
        Assert.Equal("64%", MultiSendCopy.DeviceLabel(DeviceProgress.Sending(0.649)));
        Assert.Equal("Done ✓", MultiSendCopy.DeviceLabel(Done));
        Assert.Equal("Didn't finish", MultiSendCopy.DeviceLabel(Failed));
        Assert.Equal("Stopped", MultiSendCopy.DeviceLabel(Stopped));
    }

    [Fact]
    public void FilesAddedToTheSendShowInItsStatus()
    {
        DeviceProgress[] devices = [DeviceProgress.Sending(0.4), DeviceProgress.Queued];
        Assert.Equal("Sending to 2 devices · 2 just added · they go next", MultiSendCopy.Status(devices, 1_000_000, added: 2, sendingTo: 2));
        // The added files go only to the device that has the others.
        DeviceProgress[] followUp = [DeviceProgress.Sending(0.4), DeviceProgress.Finished(DeviceResult.Failed("gone"))];
        Assert.Equal("Sending to 1 device · 1.0 MB", MultiSendCopy.Status(followUp, 1_000_000, sendingTo: 1));
    }
}
