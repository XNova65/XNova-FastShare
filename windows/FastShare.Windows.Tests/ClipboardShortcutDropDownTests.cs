using System.IO;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Threading;
using FastShare.Windows.Background;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>
/// Settings → Clipboard shortcut's drop-down (design 27): its list is the template's PART_Popup, so it opens and closes as a
/// ComboBox should, and the keys pick a line. The window is shown off screen and never takes focus from what is open.
/// </summary>
[Collection("MainWindow")]
public sealed class ClipboardShortcutDropDownTests
{
    [Fact]
    public void TheListOpensClosesAndTheKeysPickALine()
    {
        OnUiThread(() =>
        {
            var main = new MainWindow { Width = 1000, Height = 700, Left = -20_000, Top = -20_000, ShowInTaskbar = false, ShowActivated = false };
            main.Show();
            try
            {
                ((RadioButton)main.FindName("SettingsNav")).IsChecked = true;
                Settle();
                var combo = (ComboBox)main.FindName("ClipboardShortcutChoices");
                combo.ApplyTemplate();
                var popup = Assert.IsType<Popup>(combo.Template.FindName("PART_Popup", combo));

                // Off is shown by default, and the list holds Off and the three safe keys.
                Assert.Equal(0, combo.SelectedIndex);
                Assert.Equal(ClipboardShortcut.Menu.Count, combo.Items.Count);

                // F4 opens it; Down then Enter picks the next line and closes it.
                Press(combo, Key.F4);
                Settle();
                Assert.True(combo.IsDropDownOpen);
                Assert.True(popup.IsOpen);
                Press(combo, Key.Down);
                Press(combo, Key.Enter);
                Settle();
                Assert.False(combo.IsDropDownOpen);
                Assert.False(popup.IsOpen);
                Assert.Equal("CtrlShiftF12", ((ClipboardShortcut.MenuItem)combo.SelectedItem).Id);

                // Esc closes it without changing the pick.
                combo.IsDropDownOpen = true;
                Settle();
                Assert.True(popup.IsOpen);
                Press(combo, Key.Escape);
                Settle();
                Assert.False(popup.IsOpen);
                Assert.Equal(1, combo.SelectedIndex);
            }
            finally { main.Close(); }
        });
    }

    /// <summary>Skipped unless FASTSHARE_LIVE_UI names a folder: it takes the real keyboard and mouse for a few seconds.</summary>
    private sealed class LiveFactAttribute : FactAttribute
    {
        public LiveFactAttribute()
        {
            if (string.IsNullOrEmpty(Environment.GetEnvironmentVariable("FASTSHARE_LIVE_UI")))
                Skip = "Set FASTSHARE_LIVE_UI to a folder to try the drop-down with the real keyboard and mouse.";
        }
    }

    /// <summary>
    /// The same with real input on a visible window: a click opens the list (a picture of it is saved), Esc and a click
    /// outside close it, and Down and Enter pick a line.
    /// </summary>
    [LiveFact]
    public void TheListWorksWithTheRealKeyboardAndMouse()
    {
        var folder = Environment.GetEnvironmentVariable("FASTSHARE_LIVE_UI")!;
        Directory.CreateDirectory(folder);
        var log = new List<string>();
        OnUiThread(() =>
        {
            var main = new MainWindow { Width = 1000, Height = 700, Left = 40, Top = 40, Topmost = true };
            main.Show();
            try
            {
                main.Activate();
                ((RadioButton)main.FindName("SettingsNav")).IsChecked = true;
                Settle(700);
                var card = (FrameworkElement)main.FindName("ClipboardShortcutCard");
                card.BringIntoView(new Rect(0, 0, card.ActualWidth, card.ActualHeight + 60));
                Settle(500);
                var combo = (ComboBox)main.FindName("ClipboardShortcutChoices");
                var popup = (Popup)combo.Template.FindName("PART_Popup", combo);
                Point Screen(FrameworkElement element, double x, double y) => element.PointToScreen(new Point(x, y));

                Click(Screen(combo, combo.ActualWidth / 2, combo.ActualHeight / 2));
                Settle(500);
                log.Add($"click on the field: open={popup.IsOpen}");
                Assert.True(popup.IsOpen);
                SavePicture((FrameworkElement)popup.Child, Path.Combine(folder, "open_list.png"));

                TypeKey(0x1B); // Esc
                Settle(400);
                log.Add($"Esc: open={popup.IsOpen}, picked={combo.SelectedIndex}");
                Assert.False(popup.IsOpen);

                Click(Screen(combo, combo.ActualWidth / 2, combo.ActualHeight / 2));
                Settle(400);
                Assert.True(popup.IsOpen);
                Click(Screen(card, 30, 10)); // the card's top-left corner, outside the list
                Settle(400);
                log.Add($"click outside: open={popup.IsOpen}, picked={combo.SelectedIndex}");
                Assert.False(popup.IsOpen);

                Click(Screen(combo, combo.ActualWidth / 2, combo.ActualHeight / 2));
                Settle(400);
                TypeKey(0x28); // Down
                TypeKey(0x28);
                Settle(300);
                TypeKey(0x0D); // Enter
                Settle(400);
                log.Add($"Down, Down, Enter: open={popup.IsOpen}, picked={combo.SelectedItem}");
                Assert.False(popup.IsOpen);
                Assert.Equal(2, combo.SelectedIndex);
            }
            finally
            {
                main.Close();
                File.WriteAllLines(Path.Combine(folder, "live_ui.txt"), log);
            }
        });
    }

    private static void SavePicture(FrameworkElement element, string path)
    {
        var shot = new System.Windows.Media.Imaging.RenderTargetBitmap((int)Math.Ceiling(element.ActualWidth), (int)Math.Ceiling(element.ActualHeight), 96, 96, System.Windows.Media.PixelFormats.Pbgra32);
        shot.Render(element);
        var png = new System.Windows.Media.Imaging.PngBitmapEncoder();
        png.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(shot));
        using var file = File.Create(path);
        png.Save(file);
    }

    private static void Click(Point screen)
    {
        SetCursorPos((int)screen.X, (int)screen.Y);
        mouse_event(0x0002, 0, 0, 0, 0); // left down
        mouse_event(0x0004, 0, 0, 0, 0); // left up
    }

    private static void TypeKey(byte key)
    {
        keybd_event(key, 0, 0, 0);
        keybd_event(key, 0, 0x0002, 0);
    }

    [System.Runtime.InteropServices.DllImport("user32.dll")] private static extern bool SetCursorPos(int x, int y);
    [System.Runtime.InteropServices.DllImport("user32.dll")] private static extern void mouse_event(uint flags, uint dx, uint dy, uint data, nint extra);
    [System.Runtime.InteropServices.DllImport("user32.dll")] private static extern void keybd_event(byte key, byte scan, uint flags, nint extra);

    private static void Press(UIElement target, Key key)
    {
        var source = PresentationSource.FromVisual(target)!;
        target.RaiseEvent(new KeyEventArgs(Keyboard.PrimaryDevice, source, 0, key) { RoutedEvent = Keyboard.KeyDownEvent });
    }

    private static void Settle(int millis = 300)
    {
        var until = DateTime.UtcNow.AddMilliseconds(millis);
        while (DateTime.UtcNow < until)
        {
            var frame = new DispatcherFrame();
            Dispatcher.CurrentDispatcher.BeginInvoke(DispatcherPriority.Background, () => frame.Continue = false);
            Dispatcher.PushFrame(frame);
            Thread.Sleep(15);
        }
    }

    private static void OnUiThread(Action action)
    {
        Exception? failure = null;
        var thread = new Thread(() => { try { action(); } catch (Exception error) { failure = error; } });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
    }
}
