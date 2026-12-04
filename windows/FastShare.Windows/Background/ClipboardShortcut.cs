namespace FastShare.Windows.Background;

/// <summary>
/// The keys Send clipboard may use anywhere in Windows. Off unless the person picks one in Settings. None uses Ctrl+Alt:
/// Windows reports AltGr+key as Ctrl+Alt+key, so such a shortcut would swallow letters like the Polish "ć" system-wide. None
/// uses Win either, since Windows keeps those for itself.
/// </summary>
public static class ClipboardShortcut
{
    public sealed record Choice(string Id, uint Modifiers, uint Key)
    {
        public string Keys => Hotkey.Describe(Modifiers, Key);
    }

    private const uint VkInsert = 0x2D;
    private const uint VkF9 = 0x78;
    private const uint VkF12 = 0x7B;

    /// <summary>What Settings offers, in order.</summary>
    public static readonly IReadOnlyList<Choice> Choices =
    [
        new("CtrlShiftF12", Hotkey.ModControl | Hotkey.ModShift, VkF12),
        new("CtrlShiftF9", Hotkey.ModControl | Hotkey.ModShift, VkF9),
        new("CtrlShiftInsert", Hotkey.ModControl | Hotkey.ModShift, VkInsert),
    ];

    /// <summary>One line of the Settings drop-down: the saved id ("" for Off) and what it shows.</summary>
    public sealed record MenuItem(string Id, string Label)
    {
        public override string ToString() => Label;
    }

    public const string Title = "Clipboard shortcut";
    public const string Detail = "Press it anywhere on the PC to send what you copied to your phone. Off unless you pick one.";
    public const string SafeNote = "Only safe keys are offered: never Ctrl+Alt or Win.";
    public const string InUseNote = "While one is on, other apps can't use those keys.";

    /// <summary>The line the card adds under its text: only when the picked keys can't be used; null when off or working.</summary>
    public static string? Problem(Choice? saved, bool available) =>
        saved is null || available ? null : $"{saved.Keys} is unavailable: another app uses it";

    /// <summary>The Settings drop-down, in order: Off, then each of <see cref="Choices"/>.</summary>
    public static readonly IReadOnlyList<MenuItem> Menu = [new("", "Off"), .. Choices.Select(choice => new MenuItem(choice.Id, choice.Keys))];

    /// <summary>Which line of <see cref="Menu"/> the saved setting shows: Off for nothing, or for a value this version doesn't offer.</summary>
    public static int MenuIndex(string? saved) =>
        ToRegister(saved) is { } choice ? Menu.ToList().FindIndex(item => item.Id == choice.Id) : 0;

    /// <summary>The shortcut to register for the saved setting, or null: off, or a value this version doesn't offer.</summary>
    public static Choice? ToRegister(string? saved) =>
        saved is null ? null : Choices.FirstOrDefault(choice => string.Equals(choice.Id, saved, StringComparison.Ordinal));

    /// <summary>Whether a combination is safe to take over system-wide: no Ctrl+Alt (AltGr) and no Win.</summary>
    public static bool IsSafe(uint modifiers) =>
        (modifiers & Hotkey.ModWin) == 0 && (modifiers & (Hotkey.ModControl | Hotkey.ModAlt)) != (Hotkey.ModControl | Hotkey.ModAlt);
}
