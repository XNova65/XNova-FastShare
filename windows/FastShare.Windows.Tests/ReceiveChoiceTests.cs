using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

/// <summary>The five ways to answer "who can send to me": only my devices, anyone for 2, 10 or 30 minutes, or anyone until switched off.</summary>
public class ReceiveChoiceTests
{
    private DateTimeOffset _now = new(2026, 12, 2, 12, 0, 0, TimeSpan.Zero);
    private readonly ReceiveWindow _window;
    private bool _onlyMyDevices;

    public ReceiveChoiceTests() => _window = new ReceiveWindow(() => _now);

    private void Apply(ReceiveChoice choice) => choice.Apply(_window, value => _onlyMyDevices = value);

    [Fact]
    public void Always_turnsOffOnlyMyDevices_andClosesWindow()
    {
        _onlyMyDevices = true;
        _window.Open(10);
        Apply(ReceiveChoice.Always);
        Assert.False(_onlyMyDevices);
        Assert.False(_window.IsOpen);
        Assert.False(_window.RefusesStrangers(_onlyMyDevices));
    }

    [Theory]
    [InlineData(ReceiveChoice.TwoMinutes, 2)]
    [InlineData(ReceiveChoice.TenMinutes, 10)]
    [InlineData(ReceiveChoice.ThirtyMinutes, 30)]
    public void Minutes_keepOnlyMyDevices_andOpenWindow(ReceiveChoice choice, int minutes)
    {
        _onlyMyDevices = false;
        Apply(choice);
        Assert.True(_onlyMyDevices);
        Assert.True(_window.IsOpen);
        Assert.Equal(TimeSpan.FromMinutes(minutes), _window.Remaining);
        Assert.False(_window.RefusesStrangers(_onlyMyDevices));
        _now += TimeSpan.FromMinutes(minutes);
        Assert.True(_window.RefusesStrangers(_onlyMyDevices));
    }

    [Fact]
    public void OnlyMyDevices_turnsItOn_andClosesWindow()
    {
        _onlyMyDevices = false;
        _window.Open(30);
        Apply(ReceiveChoice.OnlyMyDevices);
        Assert.True(_onlyMyDevices);
        Assert.False(_window.IsOpen);
        Assert.True(_window.RefusesStrangers(_onlyMyDevices));
    }

    [Fact]
    public void Current_isAlways_whenOnlyMyDevicesOff()
    {
        Assert.Equal(ReceiveChoice.Always, ReceiveChoices.Current(false, _window));
        _window.Open(2);
        Assert.Equal(ReceiveChoice.Always, ReceiveChoices.Current(false, _window));
    }

    [Fact]
    public void Current_followsTheWindow_whenOnlyMyDevicesOn()
    {
        Assert.Equal(ReceiveChoice.OnlyMyDevices, ReceiveChoices.Current(true, _window));
        _window.Open(2); Assert.Equal(ReceiveChoice.TwoMinutes, ReceiveChoices.Current(true, _window));
        _window.Open(10); Assert.Equal(ReceiveChoice.TenMinutes, ReceiveChoices.Current(true, _window));
        _window.Open(30); Assert.Equal(ReceiveChoice.ThirtyMinutes, ReceiveChoices.Current(true, _window));
        _now += TimeSpan.FromMinutes(31);
        Assert.Equal(ReceiveChoice.OnlyMyDevices, ReceiveChoices.Current(true, _window));
    }

    [Fact]
    public void PickingEachChoiceThenReadingItBack_givesTheSameChoice()
    {
        foreach (var choice in Enum.GetValues<ReceiveChoice>())
        {
            Apply(choice);
            Assert.Equal(choice, ReceiveChoices.Current(_onlyMyDevices, _window));
        }
    }
}
