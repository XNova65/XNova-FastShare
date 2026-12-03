using FastShare.Windows.Background;
using FastShare.Windows.Networking;
using FastShare.Windows.Storage;
using Xunit;

namespace FastShare.Windows.Tests;

public sealed class ClipboardSendTests
{
    private static TrustedDevice Device(char letter, string name) => new(new string(letter, 64), name, DateTimeOffset.UnixEpoch, "192.168.0.10");

    private static HistoryEntry Sent(string peer, int minute, bool received = false) =>
        new(new DateTime(2026, 12, 2, 10, minute, 0), received, peer, ["a.txt"], 10, null);

    private readonly TrustedDevice _m35 = Device('a', "Galaxy M35");
    private readonly TrustedDevice _redmi = Device('b', "Redmi Note");

    [Fact]
    public void PicksThePairedDeviceSentToMostRecently()
    {
        var history = new[] { Sent("Galaxy M35", 1), Sent("Redmi Note", 3), Sent("Galaxy M35", 2) };
        Assert.Equal(_redmi, LastTarget.Pick([_m35, _redmi], history));
    }

    [Fact]
    public void ReceivedTransfersAndUnpairedDevicesDoNotCount()
    {
        var history = new[] { Sent("Redmi Note", 9, received: true), Sent("A stranger", 8), Sent("galaxy m35", 1) };
        Assert.Equal(_m35, LastTarget.Pick([_redmi, _m35], history));
    }

    [Fact]
    public void WithNoSendsItPicksTheFirstPairedDevice()
    {
        Assert.Equal(_m35, LastTarget.Pick([_m35, _redmi], []));
        Assert.Null(LastTarget.Pick([], [Sent("Galaxy M35", 1)]));
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("  \r\n")]
    public void AnEmptyClipboardSendsNothing(string? text)
    {
        var plan = ClipboardSend.Plan(text, [_m35], []);
        Assert.IsType<ClipboardPlan.NothingCopied>(plan);
        Assert.Equal("Nothing copied", plan.Message);
    }

    [Fact]
    public void WithNoPairedDeviceItAsksToPairFirst()
    {
        var plan = ClipboardSend.Plan("hello", [], []);
        Assert.IsType<ClipboardPlan.NoDevice>(plan);
        Assert.Equal("Pair a device first", plan.Message);
    }

    [Fact]
    public void TextTooLongToPasteIsNotSent()
    {
        Assert.IsType<ClipboardPlan.TooLong>(ClipboardSend.Plan(new string('x', TextShare.MaxBytes + 1), [_m35], []));
    }

    [Fact]
    public void CopiedTextGoesToTheLastDevice()
    {
        var plan = ClipboardSend.Plan("hello", [_m35, _redmi], [Sent("Redmi Note", 1)]);
        var send = Assert.IsType<ClipboardPlan.Send>(plan);
        Assert.Equal(_redmi, send.Device);
        Assert.Equal("hello", send.Text);
        Assert.Equal("Copied text sent to Redmi Note", plan.Message);
    }

    [Fact]
    public void ShortcutsReadAsWindowsWritesThem()
    {
        Assert.Equal("Ctrl+Alt+C", Hotkey.Describe(Hotkey.ModControl | Hotkey.ModAlt, 'C'));
        Assert.Equal("Ctrl+Shift+Win+V", Hotkey.Describe(Hotkey.ModControl | Hotkey.ModShift | Hotkey.ModWin, 'V'));
        Assert.Equal("Ctrl+Shift+F12", Hotkey.Describe(Hotkey.ModControl | Hotkey.ModShift, 0x7B));
        Assert.Equal("Ctrl+Shift+F1", Hotkey.Describe(Hotkey.ModControl | Hotkey.ModShift, 0x70));
        Assert.Equal("Ctrl+Shift+Insert", Hotkey.Describe(Hotkey.ModControl | Hotkey.ModShift, 0x2D));
    }

    [Theory]
    [InlineData("https://example.com/a?b=c", "Link from Galaxy M35", true)]
    [InlineData("  http://example.com  ", "Link from Galaxy M35", true)]
    [InlineData("see https://example.com", "Text from Galaxy M35", false)]
    [InlineData("file:///C:/Windows/System32/calc.exe", "Text from Galaxy M35", false)]
    [InlineData("javascript:alert(1)", "Text from Galaxy M35", false)]
    [InlineData("Meet at 6", "Text from Galaxy M35", false)]
    public void ReceivedTextSaysWhetherItIsALinkAndOnlyWebLinksOpen(string text, string title, bool opens)
    {
        var notice = TextShare.Notice(text, "Galaxy M35");
        Assert.Equal(title, notice.Title);
        Assert.Equal(opens, notice.Link is not null);
        Assert.StartsWith("Copied — paste it anywhere", notice.Body);
    }
}
