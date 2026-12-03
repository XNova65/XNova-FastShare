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
    public void CtrlAltAndWinCombinationsAreNotSafe()
    {
        Assert.False(ClipboardShortcut.IsSafe(Hotkey.ModControl | Hotkey.ModAlt));
        Assert.False(ClipboardShortcut.IsSafe(Hotkey.ModControl | Hotkey.ModAlt | Hotkey.ModShift));
        Assert.False(ClipboardShortcut.IsSafe(Hotkey.ModWin | Hotkey.ModShift));
        Assert.True(ClipboardShortcut.IsSafe(Hotkey.ModControl | Hotkey.ModShift));
    }
}
