using System.IO;
using FastShare.Windows.Background;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>Send clipboard's shortcut is off until picked, never takes Ctrl+Alt (AltGr) or Win, and is saved in Settings.</summary>
public sealed class ClipboardShortcutTests
{
    [Fact]
    public void ItIsOffByDefaultAndNothingIsRegistered()
    {
        var settings = new AppSettings();
        Assert.Null(settings.ClipboardShortcut);
        Assert.Null(ClipboardShortcut.ToRegister(settings.ClipboardShortcut));
    }

    [Fact]
    public void OlderSettingsFilesStartWithItOff()
    {
        // Earlier versions always registered Ctrl+Alt+C and saved nothing about it.
        var path = Path.Combine(Path.GetTempPath(), "fs-shortcut-settings-" + Guid.NewGuid().ToString("N") + ".json");
        try
        {
            File.WriteAllText(path, """{"OnlyMyDevices":true,"CopyReceivedText":true}""");
            var settings = AppSettings.Load(path);
            Assert.Null(settings.ClipboardShortcut);
            Assert.Null(ClipboardShortcut.ToRegister(settings.ClipboardShortcut));
        }
        finally { File.Delete(path); }
    }

    [Fact]
    public void APickedShortcutIsSavedAndLoadedBack()
    {
        var path = Path.Combine(Path.GetTempPath(), "fs-shortcut-settings-" + Guid.NewGuid().ToString("N") + ".json");
        try
        {
            var settings = AppSettings.Load(path);
            settings.ClipboardShortcut = "CtrlShiftF12";
            settings.Save();
            var loaded = AppSettings.Load(path);
            Assert.Equal("CtrlShiftF12", loaded.ClipboardShortcut);
            var choice = ClipboardShortcut.ToRegister(loaded.ClipboardShortcut);
            Assert.NotNull(choice);
            Assert.Equal("Ctrl+Shift+F12", choice.Keys);

            loaded.ClipboardShortcut = null;
            loaded.Save();
            Assert.Null(ClipboardShortcut.ToRegister(AppSettings.Load(path).ClipboardShortcut));
        }
        finally { File.Delete(path); }
    }

    [Theory]
    [InlineData("")]
    [InlineData("CtrlAltC")]
    [InlineData("ctrlshiftf12")]
    [InlineData("Ctrl+Shift+F12")]
    public void AnythingNotOfferedRegistersNothing(string saved)
    {
        Assert.Null(ClipboardShortcut.ToRegister(saved));
    }

    [Fact]
    public void EveryChoiceIsSafeAndDistinct()
    {
        Assert.NotEmpty(ClipboardShortcut.Choices);
        Assert.All(ClipboardShortcut.Choices, choice => Assert.True(ClipboardShortcut.IsSafe(choice.Modifiers), choice.Keys));
        Assert.Equal(ClipboardShortcut.Choices.Count, ClipboardShortcut.Choices.Select(choice => (choice.Modifiers, choice.Key)).Distinct().Count());
        Assert.Equal(ClipboardShortcut.Choices.Count, ClipboardShortcut.Choices.Select(choice => choice.Id).Distinct().Count());
    }

    [Fact]
    public void TheDropDownOffersOffFirstThenOnlyTheSafeKeys()
    {
        Assert.Equal(
            [("", "Off"), ("CtrlShiftF12", "Ctrl+Shift+F12"), ("CtrlShiftF9", "Ctrl+Shift+F9"), ("CtrlShiftInsert", "Ctrl+Shift+Insert")],
            ClipboardShortcut.Menu.Select(item => (item.Id, item.Label)));
        // Every entry but Off is a shortcut that would be registered; Off registers nothing.
        Assert.Null(ClipboardShortcut.ToRegister(ClipboardShortcut.Menu[0].Id));
        Assert.All(ClipboardShortcut.Menu.Skip(1), item => Assert.NotNull(ClipboardShortcut.ToRegister(item.Id)));
    }

    [Fact]
    public void TheDropDownShowsOffForAnythingNotOffered()
    {
        Assert.Equal(0, ClipboardShortcut.MenuIndex(null));
        Assert.Equal(0, ClipboardShortcut.MenuIndex("CtrlAltC"));
        Assert.Equal(1, ClipboardShortcut.MenuIndex("CtrlShiftF12"));
        Assert.Equal(3, ClipboardShortcut.MenuIndex("CtrlShiftInsert"));
    }

    [Fact]
    public void TheSettingsRowSaysWhatItDoes()
    {
        Assert.Equal("Clipboard shortcut", ClipboardShortcut.Title);
        Assert.Equal("Press it anywhere on the PC to send what you copied to your phone. Off unless you pick one.", ClipboardShortcut.Detail);
        Assert.Equal("Only safe keys are offered: never Ctrl+Alt or Win.", ClipboardShortcut.SafeNote);
        Assert.Equal("While one is on, other apps can't use those keys.", ClipboardShortcut.InUseNote);
    }

    [Fact]
    public void TheCardOnlyAddsALineWhenThePickedKeysCantBeUsed()
    {
        // Off, or on and working: the drop-down already says it all.
        Assert.Null(ClipboardShortcut.Problem(null, available: false));
        Assert.Null(ClipboardShortcut.Problem(ClipboardShortcut.Choices[0], available: true));
        Assert.Equal("Ctrl+Shift+F12 is unavailable: another app uses it", ClipboardShortcut.Problem(ClipboardShortcut.Choices[0], available: false));
    }

    [Fact]
    public void CtrlAltAndWinCombinationsAreNotSafe()
    {
        Assert.False(ClipboardShortcut.IsSafe(Hotkey.ModControl | Hotkey.ModAlt));
        Assert.False(ClipboardShortcut.IsSafe(Hotkey.ModControl | Hotkey.ModAlt | Hotkey.ModShift));
        Assert.False(ClipboardShortcut.IsSafe(Hotkey.ModWin | Hotkey.ModShift));
        Assert.True(ClipboardShortcut.IsSafe(Hotkey.ModControl | Hotkey.ModShift));
    }
}
