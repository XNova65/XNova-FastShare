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

    /// <summary>The shortcut to register for the saved setting, or null: off, or a value this version doesn't offer.</summary>
    public static Choice? ToRegister(string? saved) =>
        saved is null ? null : Choices.FirstOrDefault(choice => string.Equals(choice.Id, saved, StringComparison.Ordinal));

    /// <summary>Whether a combination is safe to take over system-wide: no Ctrl+Alt (AltGr) and no Win.</summary>
    public static bool IsSafe(uint modifiers) =>
        (modifiers & Hotkey.ModWin) == 0 && (modifiers & (Hotkey.ModControl | Hotkey.ModAlt)) != (Hotkey.ModControl | Hotkey.ModAlt);
}
