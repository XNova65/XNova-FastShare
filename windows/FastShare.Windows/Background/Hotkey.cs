using System.Runtime.InteropServices;
using System.Windows.Interop;

namespace FastShare.Windows.Background;

/// <summary>
/// A shortcut that works in any app (Send clipboard, with the keys picked in Settings; off until then). It listens on a hidden message-only window, so it costs
/// nothing until pressed. If another app already uses the keys, it stays off and <see cref="Available"/> says so.
/// </summary>
public sealed class Hotkey : IDisposable
{
    public const uint ModAlt = 0x0001;
    public const uint ModControl = 0x0002;
    public const uint ModShift = 0x0004;
    public const uint ModWin = 0x0008;
    private const uint ModNoRepeat = 0x4000;
    private const int WmHotkey = 0x0312;
    private const int Id = 0x4653; // "FS"

    private readonly HwndSource? _window;
    private readonly Action _pressed;

    /// <summary>True when the shortcut is registered and will fire.</summary>
    public bool Available { get; }

    /// <summary>The keys, as Settings shows them.</summary>
    public string Keys { get; }

    /// <summary>Registers the shortcut. Must be created on the UI thread; never throws.</summary>
    public Hotkey(Action pressed, uint modifiers, uint key)
    {
        _pressed = pressed;
        Keys = Describe(modifiers, key);
        try
        {
            // HWND_MESSAGE (-3): a window that only receives messages, never shown.
            _window = new HwndSource(new HwndSourceParameters("FastShare hotkey") { ParentWindow = new IntPtr(-3), Width = 0, Height = 0 });
            _window.AddHook(Hook);
            Available = RegisterHotKey(_window.Handle, Id, modifiers | ModNoRepeat, key);
            if (Available) AppLog.Info($"Shortcut {Keys} is on");
            else AppLog.Warn($"Shortcut {Keys} is unavailable: another app uses it (error {Marshal.GetLastWin32Error()})");
        }
        catch (Exception error)
        {
            AppLog.Warn($"Couldn't set up the shortcut {Keys}", error);
            Available = false;
        }
    }

    private IntPtr Hook(IntPtr hwnd, int message, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        if (message == WmHotkey && wParam.ToInt32() == Id)
        {
            handled = true;
            try { _pressed(); }
            catch (Exception error) { AppLog.Warn("The shortcut's action failed", error); }
        }
        return IntPtr.Zero;
    }

    /// <summary>"Ctrl+Shift+F12": the keys in the order Windows writes them.</summary>
    public static string Describe(uint modifiers, uint key)
    {
        var parts = new List<string>();
        if ((modifiers & ModControl) != 0) parts.Add("Ctrl");
        if ((modifiers & ModShift) != 0) parts.Add("Shift");
        if ((modifiers & ModAlt) != 0) parts.Add("Alt");
        if ((modifiers & ModWin) != 0) parts.Add("Win");
        parts.Add(key switch
        {
            >= 0x70 and <= 0x87 => $"F{key - 0x6F}",
            0x2D => "Insert",
            _ => ((char)key).ToString(),
        });
        return string.Join("+", parts);
    }

    public void Dispose()
    {
        if (_window is null) return;
        if (Available) UnregisterHotKey(_window.Handle, Id);
        _window.RemoveHook(Hook);
        _window.Dispose();
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool UnregisterHotKey(IntPtr hWnd, int id);
}
