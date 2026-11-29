using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

/// <summary>"Receive from anyone for a while": a door the person opens on purpose, that closes by itself. Only matters while "Only my devices" is on.</summary>
public class ReceiveWindowTests
{
    private DateTimeOffset _now = new(2026, 11, 25, 12, 0, 0, TimeSpan.Zero);
    private readonly ReceiveWindow _window;

    public ReceiveWindowTests() => _window = new ReceiveWindow(() => _now);

    [Fact]
    public void ItIsClosedUntilThePersonOpensIt()
    {
        Assert.False(_window.IsOpen);
        Assert.Equal(TimeSpan.Zero, _window.Remaining);
    }

    [Fact]
    public void ItClosesByItselfExactlyWhenTheTimeIsUp()
    {
        _window.Open(10);
        Assert.True(_window.IsOpen);
        _now += TimeSpan.FromMinutes(10) - TimeSpan.FromMilliseconds(1);
        Assert.True(_window.IsOpen);
        _now += TimeSpan.FromMilliseconds(1);
        Assert.False(_window.IsOpen);
        Assert.Equal(TimeSpan.Zero, _window.Remaining);
    }

    [Fact]
    public void TheCountdownIsReadableForTheScreen()
    {
        _window.Open(2);
        _now += TimeSpan.FromSeconds(30);
        Assert.Equal(TimeSpan.FromSeconds(90), _window.Remaining);
        Assert.Equal(_now + TimeSpan.FromSeconds(90), _window.OpenUntil);
    }

    [Fact]
    public void CloseNowEndsItAtOnce()
    {
        _window.Open(30);
        _window.Close();
        Assert.False(_window.IsOpen);
        Assert.Null(_window.OpenUntil);
    }

    [Fact]
    public void OnlyTwoTenOrThirtyMinutesAreOffered()
    {
        _window.Open(7);
        Assert.Equal(TimeSpan.FromMinutes(10), _window.Remaining);
        _window.Open(2); Assert.Equal(TimeSpan.FromMinutes(2), _window.Remaining);
        _window.Open(30); Assert.Equal(TimeSpan.FromMinutes(30), _window.Remaining);
    }

    [Fact]
    public void OpeningAgainStartsTheCountdownOver()
    {
        _window.Open(2);
        _now += TimeSpan.FromSeconds(100);
        _window.Open(2);
        Assert.Equal(TimeSpan.FromMinutes(2), _window.Remaining);
    }

    [Fact]
    public void StrangersAreRefusedOnlyWhenOnlyMyDevicesIsOnAndTheWindowIsShut()
    {
        Assert.False(_window.RefusesStrangers(onlyMyDevices: false));
        Assert.True(_window.RefusesStrangers(onlyMyDevices: true));
        _window.Open(10);
        Assert.False(_window.RefusesStrangers(onlyMyDevices: true));
        Assert.False(_window.RefusesStrangers(onlyMyDevices: false));
        _now += TimeSpan.FromMinutes(11);
        Assert.True(_window.RefusesStrangers(onlyMyDevices: true));
    }

    [Fact]
    public void TheReceivePolicyFollowsTheWindow()
    {
        var policy = new ReceivePolicy { OnlyMyDevices = true };
        Assert.True(policy.RefusesStrangers);
        policy.Window.Open(10);
        Assert.False(policy.RefusesStrangers);
        policy.Window.Close();
        Assert.True(policy.RefusesStrangers);
        policy.OnlyMyDevices = false;
        Assert.False(policy.RefusesStrangers);
    }
}
