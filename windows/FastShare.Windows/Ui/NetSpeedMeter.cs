using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Threading;
using FastShare.Windows.Background;

namespace FastShare.Windows.Ui;

/// <summary>
/// Upload and download speed of this PC, in two small lines on the taskbar just left of the notification area
/// (Penpot: "28 · PC · Network speed meter on the taskbar"). A borderless, transparent, click-through window that
/// stays out of Alt+Tab. Every second it reads the network counters and finds the taskbar again, so it follows the
/// taskbar when it moves or resizes, and it hides when the taskbar isn't on the bottom of the main screen, is set to
/// hide itself, or a full-screen app is in front.
/// </summary>
public sealed class NetSpeedMeter : Window
{
    private const double WidthDip = 96;
    private const double HeightDip = 34;
    private const double GapDip = 6;

    private readonly TextBlock _up = Line();
    private readonly TextBlock _down = Line();
    private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromSeconds(1) };
    private readonly Stopwatch _clock = Stopwatch.StartNew();
    // Per network interface, so an adapter that appears or goes away never looks like a burst of traffic.
    private Dictionary<string, (long Sent, long Received)> _last = Counters();
    private TimeSpan _lastAt;

    public NetSpeedMeter()
    {
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        ShowInTaskbar = false;
        ShowActivated = false;
        Topmost = true;
        ResizeMode = ResizeMode.NoResize;
        Focusable = false;
        Width = WidthDip;
        Height = HeightDip;
        Content = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Children = { _up, _down } };
        _up.Text = $"↑ {NetSpeed.Format(0)}";
        _down.Text = $"↓ {NetSpeed.Format(0)}";
        SourceInitialized += (_, _) => MakeClickThrough();
        _timer.Tick += (_, _) => Tick();
        Closed += (_, _) => _timer.Stop();
    }

    private static TextBlock Line() => new()
    {
        Foreground = Brushes.White,
        FontSize = 12,
        FontFamily = new FontFamily("Segoe UI"),
        TextAlignment = TextAlignment.Right,
        HorizontalAlignment = HorizontalAlignment.Right,
    };

    /// <summary>Starts the meter (Settings switched on). It appears at the taskbar after its first reading; close it to stop.</summary>
    public void Begin()
    {
        _last = Counters();
        _lastAt = _clock.Elapsed;
        // Off screen until the first reading finds the taskbar.
        Left = -10000;
        Top = -10000;
        Show();
        _timer.Start();
        Tick();
    }

    private void Tick()
    {
        try
        {
            var elapsed = _clock.Elapsed;
            var seconds = (elapsed - _lastAt).TotalSeconds;
            // A rate needs a (nearly) full second between readings: the call right after Begin() just shows "0 B/s".
            if (seconds >= 0.9)
            {
                var now = Counters();
                var (up, down) = NetSpeed.Speeds(_last, now, seconds);
                _last = now;
                _lastAt = elapsed;
                var upText = $"↑ {NetSpeed.Format(up)}";
                var downText = $"↓ {NetSpeed.Format(down)}";
                if (_up.Text != upText) _up.Text = upText;
                if (_down.Text != downText) _down.Text = downText;
            }
            ApplyTheme();
            Reposition();
        }
        catch (Exception error) when (error is NetworkInformationException or System.ComponentModel.Win32Exception or InvalidOperationException)
        {
            AppLog.Warn("Network speed meter couldn't update", error);
        }
    }

    /// <summary>Up and down byte counters of every network adapter that is up and has an address, except loopback and tunnels.</summary>
    private static Dictionary<string, (long Sent, long Received)> Counters()
    {
        var readings = new List<AdapterReading>();
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (!NetSpeed.IsCounted(adapter.OperationalStatus, adapter.NetworkInterfaceType)) continue;
            try
            {
                // The IP statistics use 64-bit counters (the IPv4 ones wrap every 4 GB).
                // Filter layers on an adapter have no address and repeat its counters: skipped before reading them.
                if (adapter.GetIPProperties().UnicastAddresses.Count == 0) continue;
                var statistics = adapter.GetIPStatistics();
                readings.Add(new AdapterReading(adapter.Id, adapter.OperationalStatus, adapter.NetworkInterfaceType, statistics.BytesSent, statistics.BytesReceived, HasAddress: true));
            }
            catch (NetworkInformationException) { }
        }
        return NetSpeed.Counted(readings);
    }

    // ---- Text colour: dark on a light taskbar, white on a dark one, followed live ----

    private static readonly Brush DarkText = Frozen(0x1A, 0x1A, 0x1A);
    private bool? _lightTaskbar;

    private static Brush Frozen(byte red, byte green, byte blue)
    {
        var brush = new SolidColorBrush(Color.FromRgb(red, green, blue));
        brush.Freeze();
        return brush;
    }

    /// <summary>Windows' "Choose your default Windows mode" (the taskbar follows it): 1 is light.</summary>
    private static bool TaskbarIsLight()
    {
        try
        {
            return Microsoft.Win32.Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize",
                "SystemUsesLightTheme", 0) is 1;
        }
        catch (Exception error) when (error is System.Security.SecurityException or System.IO.IOException or UnauthorizedAccessException) { return false; }
    }

    private void ApplyTheme()
    {
        var light = TaskbarIsLight();
        if (light == _lightTaskbar) return;
        _lightTaskbar = light;
        var brush = light ? DarkText : Brushes.White;
        _up.Foreground = brush;
        _down.Foreground = brush;
    }

    // ---- Position: over the taskbar, just left of the notification area ----

    private void Reposition()
    {
        var handle = new WindowInteropHelper(this).Handle;
        if (handle == IntPtr.Zero) return;
        if (FindSpot() is not { } place)
        {
            if (IsVisible) Hide();
            return;
        }
        if (!IsVisible) Show();
        var scale = VisualTreeHelper.GetDpi(this);
        var width = (int)Math.Ceiling(WidthDip * scale.DpiScaleX);
        var height = (int)Math.Ceiling(HeightDip * scale.DpiScaleY);
        var gap = (int)Math.Round(GapDip * scale.DpiScaleX);
        var x = place.TrayLeft - gap - width;
        var y = place.Top + (place.Bottom - place.Top - height) / 2;
        // Topmost again every second: the taskbar can come in front after the Start menu opens.
        SetWindowPos(handle, HwndTopmost, x, y, width, height, SwpNoActivate | SwpShowWindow);
    }

    private readonly record struct Spot(int TrayLeft, int Top, int Bottom);

    /// <summary>Null when the meter shouldn't show: the taskbar isn't at the bottom, hides itself, or a full-screen app is in front.</summary>
    private static Spot? FindSpot()
    {
        var taskbar = FindWindow("Shell_TrayWnd", null);
        if (taskbar == IntPtr.Zero || !IsWindowVisible(taskbar)) return null;
        var bar = new AppBarData { Size = Marshal.SizeOf<AppBarData>(), Window = taskbar };
        if ((SHAppBarMessage(AbmGetState, ref bar) & AbsAutoHide) != 0) return null;
        bar = new AppBarData { Size = Marshal.SizeOf<AppBarData>(), Window = taskbar };
        if (SHAppBarMessage(AbmGetTaskbarPos, ref bar) == 0 || bar.Edge != AbeBottom) return null;
        // 1 locked or screen saver, 2 a full-screen app, 3 a full-screen game, 4 presenting: the taskbar isn't showing.
        if (SHQueryUserNotificationState(out var notification) == 0 && notification is >= 1 and <= 4) return null;

        var area = bar.Rect;
        var tray = FindWindowEx(taskbar, IntPtr.Zero, "TrayNotifyWnd", null);
        var trayLeft = tray != IntPtr.Zero && GetWindowRect(tray, out var trayRect) && trayRect.Right > trayRect.Left
            ? trayRect.Left
            : area.Right - 200;
        return new Spot(trayLeft, area.Top, area.Bottom);
    }

    // ---- Click-through, out of Alt+Tab, never takes focus ----

    private void MakeClickThrough()
    {
        var handle = new WindowInteropHelper(this).Handle;
        var style = GetWindowLong(handle, GwlExStyle);
        SetWindowLong(handle, GwlExStyle, style | WsExTransparent | WsExLayered | WsExToolWindow | WsExNoActivate);
    }

    private const int GwlExStyle = -20;
    private const int WsExTransparent = 0x20;
    private const int WsExLayered = 0x80000;
    private const int WsExToolWindow = 0x80;
    private const int WsExNoActivate = 0x08000000;
    private static readonly IntPtr HwndTopmost = new(-1);
    private const uint SwpNoActivate = 0x0010;
    private const uint SwpShowWindow = 0x0040;
    private const uint AbmGetState = 0x4;
    private const uint AbmGetTaskbarPos = 0x5;
    private const uint AbsAutoHide = 0x1;
    private const uint AbeBottom = 3;

    [StructLayout(LayoutKind.Sequential)]
    private struct Rect32 { public int Left, Top, Right, Bottom; }

    [StructLayout(LayoutKind.Sequential)]
    private struct AppBarData
    {
        public int Size;
        public IntPtr Window;
        public uint CallbackMessage;
        public uint Edge;
        public Rect32 Rect;
        public IntPtr Param;
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern IntPtr FindWindow(string? className, string? windowName);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern IntPtr FindWindowEx(IntPtr parent, IntPtr after, string? className, string? windowName);

    [DllImport("user32.dll")]
    private static extern bool IsWindowVisible(IntPtr window);

    [DllImport("user32.dll")]
    private static extern bool GetWindowRect(IntPtr window, out Rect32 rect);

    [DllImport("user32.dll")]
    private static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y, int width, int height, uint flags);

    [DllImport("user32.dll", EntryPoint = "GetWindowLongW")]
    private static extern int GetWindowLong(IntPtr window, int index);

    [DllImport("user32.dll", EntryPoint = "SetWindowLongW")]
    private static extern int SetWindowLong(IntPtr window, int index, int value);

    [DllImport("shell32.dll")]
    private static extern uint SHAppBarMessage(uint message, ref AppBarData data);

    [DllImport("shell32.dll")]
    private static extern int SHQueryUserNotificationState(out int state);
}
