using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>Dragging the window's edge switches the layout live, and going back to wide looks exactly as it did.</summary>
[Collection("MainWindow")]
public sealed class WindowResizeTests
{
    [Fact]
    public void TheLayoutFollowsTheWidthBothWays() => OnUiThread(() =>
    {
        var main = new MainWindow { Width = 1280, Height = 800, Left = -20_000, Top = -20_000, ShowInTaskbar = false, ShowActivated = false };
        main.Show();
        try
        {
            Settle(main);
            Assert.Equal(LayoutMode.Wide, main.Layout);
            var before = Shot(main);
            var sidebar = (Border)main.FindName("Sidebar");
            var bar = (Border)main.FindName("BottomBar");
            Assert.Equal(Visibility.Collapsed, bar.Visibility);

            main.Width = 760;
            Settle(main);
            Assert.Equal(LayoutMode.Medium, main.Layout);
            Assert.Equal(Visibility.Visible, sidebar.Visibility);
            Assert.Equal(72, sidebar.ActualWidth, 0.5);
            Assert.Equal(Visibility.Collapsed, ((FrameworkElement)main.FindName("SidebarTitle")).Visibility);

            main.Width = 420;
            Settle(main);
            Assert.Equal(LayoutMode.Narrow, main.Layout);
            Assert.Equal(Visibility.Collapsed, sidebar.Visibility);
            Assert.Equal(Visibility.Visible, bar.Visibility);

            // The bar opens pages the same way the sidebar does.
            var settings = (RadioButton)main.FindName("SettingsNav");
            var barButtons = ((Panel)bar.Child).Children.OfType<Button>().ToList();
            barButtons[3].RaiseEvent(new RoutedEventArgs(System.Windows.Controls.Primitives.ButtonBase.ClickEvent));
            Assert.True(settings.IsChecked);
            Assert.Equal(Visibility.Visible, ((FrameworkElement)main.FindName("SettingsPage")).Visibility);
            barButtons[0].RaiseEvent(new RoutedEventArgs(System.Windows.Controls.Primitives.ButtonBase.ClickEvent));
            Settle(main);

            main.Width = 1280;
            Settle(main);
            Assert.Equal(LayoutMode.Wide, main.Layout);
            Assert.Equal(Visibility.Collapsed, bar.Visibility);
            Assert.True(Same(before, Shot(main)), "the wide layout looks different after being narrow");
        }
        finally { main.Close(); }
    });

    [Fact]
    public void TheWindowCanBeMadeAsSmallAsTheMinimum() => OnUiThread(() =>
    {
        var main = new MainWindow();
        Assert.Equal(WindowLayout.MinWidth, main.MinWidth);
        Assert.Equal(WindowLayout.MinHeight, main.MinHeight);
    });

    private static void Settle(Window window)
    {
        var until = DateTime.UtcNow.AddMilliseconds(500);
        while (DateTime.UtcNow < until)
        {
            var frame = new DispatcherFrame();
            Dispatcher.CurrentDispatcher.BeginInvoke(DispatcherPriority.Background, () => frame.Continue = false);
            Dispatcher.PushFrame(frame);
            Thread.Sleep(15);
        }
        window.UpdateLayout();
    }

    private static byte[] Shot(Window window)
    {
        var root = (FrameworkElement)window.Content;
        var shot = new RenderTargetBitmap((int)root.ActualWidth, (int)root.ActualHeight, 96, 96, PixelFormats.Pbgra32);
        shot.Render(root);
        var pixels = new byte[shot.PixelWidth * shot.PixelHeight * 4];
        shot.CopyPixels(pixels, shot.PixelWidth * 4, 0);
        return pixels;
    }

    private static bool Same(byte[] a, byte[] b) => a.Length == b.Length && a.AsSpan().SequenceEqual(b);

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
