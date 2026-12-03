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
            // The rail hides the "Ready" words from view, not from screen readers.
            var ready = (TextBlock)main.FindName("ReadyText");
            Assert.True(ready.IsVisible);
            Assert.NotNull(System.Windows.Automation.Peers.UIElementAutomationPeer.CreatePeerForElement(ready));

            main.Width = 420;
            Settle(main);
            Assert.Equal(LayoutMode.Narrow, main.Layout);
            Assert.Equal(Visibility.Collapsed, sidebar.Visibility);
            Assert.Equal(Visibility.Visible, bar.Visibility);

            // The bar opens pages the same way the sidebar does.
            var settings = (RadioButton)main.FindName("SettingsNav");
            var barButtons = ((Panel)bar.Child).Children.OfType<RadioButton>().ToList();
            Assert.Equal(4, barButtons.Count);
            Assert.True(barButtons[0].IsChecked, "the bar shows Send as the open page");
            barButtons[3].IsChecked = true;
            Assert.True(settings.IsChecked);
            Assert.False(barButtons[0].IsChecked);
            Assert.Equal(Visibility.Visible, ((FrameworkElement)main.FindName("SettingsPage")).Visibility);
            // Screen readers hear the open page through the radio button's selection state.
            var peer = System.Windows.Automation.Peers.UIElementAutomationPeer.CreatePeerForElement(barButtons[3]);
            var item = (System.Windows.Automation.Provider.ISelectionItemProvider)peer.GetPattern(System.Windows.Automation.Peers.PatternInterface.SelectionItem);
            Assert.True(item.IsSelected);
            // The sidebar changing the page moves the bar's pill too.
            ((RadioButton)main.FindName("HistoryNav")).IsChecked = true;
            Assert.True(barButtons[1].IsChecked);
            barButtons[0].IsChecked = true;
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
    public void AHiddenPreviewIsNotLoaded() => OnUiThread(() =>
    {
        var file = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "FastShareWindowTests-preview.txt");
        System.IO.File.WriteAllText(file, "hello");
        var main = new MainWindow { Width = 760, Height = 620, Left = -20_000, Top = -20_000, ShowInTaskbar = false, ShowActivated = false };
        main.Show();
        try
        {
            Settle(main);
            main.SelectFromShell([file]);
            Settle(main);
            Assert.Equal(Visibility.Collapsed, ((FrameworkElement)main.FindName("PreviewPanel")).Visibility);
            Assert.Equal("", ((TextBlock)main.FindName("PreviewName")).Text);
            main.Width = 1280;
            Settle(main);
            Assert.Equal(Visibility.Visible, ((FrameworkElement)main.FindName("PreviewPanel")).Visibility);
            Assert.Equal("FastShareWindowTests-preview.txt", ((TextBlock)main.FindName("PreviewName")).Text);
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
