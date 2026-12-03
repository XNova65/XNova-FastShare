using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastShare.Windows.Tests;

/// <summary>Pictures in rounded tiles follow the tile's corners instead of poking out square over its frame.</summary>
// Windows are opened one test at a time: loading the same XAML on several threads at once can fail inside WPF.
[Collection("MainWindow")]
public sealed class RoundedPictureTests
{
    [Theory]
    [InlineData("DoneGrid", 92, 3)]
    [InlineData("SideList", 44, 1)]
    [InlineData("QueueList", 44, 1)]
    public void ThePictureStaysInsideTheRoundedCorners(string list, double size, int near) => OnUiThread(() =>
    {
        var main = new MainWindow();
        var red = BitmapSource.Create(2, 2, 96, 96, PixelFormats.Bgra32, null,
            Enumerable.Repeat(new byte[] { 0, 0, 255, 255 }, 4).SelectMany(p => p).ToArray(), 8);
        red.Freeze();
        var items = new ItemsControl { ItemTemplate = ((ItemsControl)main.FindName(list)).ItemTemplate,
            ItemsSource = new[] { new { Thumb = red, Name = "a.jpg", Path = "a.jpg", Size = "1 KB", Status = "Sent", StatusBrush = Brushes.White } } };
        var window = new Window { Resources = main.Resources, Content = items, Width = 400, Height = 200, Left = -10_000, Top = -10_000,
            ShowInTaskbar = false, ShowActivated = false, WindowStyle = WindowStyle.None };
        window.Show();
        window.UpdateLayout();
        try
        {
            var tile = Find<Border>(items).First(border => border.Width == size && border.Height == size);
            var shot = new RenderTargetBitmap((int)size, (int)size, 96, 96, PixelFormats.Pbgra32);
            var visual = new DrawingVisual();
            using (var draw = visual.RenderOpen()) draw.DrawRectangle(new VisualBrush(tile) { Stretch = Stretch.None }, null, new Rect(0, 0, size, size));
            shot.Render(visual);
            Assert.True(Red(shot, (int)size / 2, (int)size / 2), "the picture is drawn in the middle");
            var last = (int)size - 1 - near;
            foreach (var (x, y) in new[] { (near, near), (last, near), (near, last), (last, last) })
                Assert.False(Red(shot, x, y), $"the picture pokes out of the corner at {x},{y}");
        }
        finally { window.Close(); main.Close(); }
    });

    [Fact]
    public void TheSavedCardsPictureStaysInsideItsRoundedCorners() => OnUiThread(() =>
    {
        var card = (ReceiveCard)Activator.CreateInstance(typeof(ReceiveCard), nonPublic: true)!;
        var red = BitmapSource.Create(2, 2, 96, 96, PixelFormats.Bgra32, null,
            Enumerable.Repeat(new byte[] { 0, 0, 255, 255 }, 4).SelectMany(p => p).ToArray(), 8);
        red.Freeze();
        ((ImageBrush)card.FindName("SavedThumb")).ImageSource = red;
        // The saved card, as it shows once files are in.
        ((FrameworkElement)card.FindName("Pill")).Visibility = Visibility.Collapsed;
        ((FrameworkElement)card.FindName("Actions")).Visibility = Visibility.Visible;
        card.Left = -10_000; card.Top = -10_000;
        card.Show();
        card.UpdateLayout();
        try
        {
            const int size = 84;
            var tile = Find<Border>(card).First(border => border.Width == size && border.Height == size);
            var shot = new RenderTargetBitmap(size, size, 96, 96, PixelFormats.Pbgra32);
            var visual = new DrawingVisual();
            using (var draw = visual.RenderOpen()) draw.DrawRectangle(new VisualBrush(tile) { Stretch = Stretch.None }, null, new Rect(0, 0, size, size));
            shot.Render(visual);
            Assert.True(Red(shot, size / 2, size / 2), "the picture is drawn in the middle");
            const int near = 3, last = size - 1 - near;
            foreach (var (x, y) in new[] { (near, near), (last, near), (near, last), (last, last) })
                Assert.False(Red(shot, x, y), $"the picture pokes out of the corner at {x},{y}");
        }
        finally { card.Close(); }
    });

    private static bool Red(BitmapSource shot, int x, int y)
    {
        var pixel = new byte[4];
        shot.CopyPixels(new Int32Rect(x, y, 1, 1), pixel, 4, 0);
        return pixel[2] > 150 && pixel[1] < 80 && pixel[0] < 80 && pixel[3] > 150;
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

    private static List<T> Find<T>(DependencyObject root) where T : DependencyObject
    {
        var found = new List<T>();
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
        {
            var child = VisualTreeHelper.GetChild(root, i);
            if (child is T match) found.Add(match);
            found.AddRange(Find<T>(child));
        }
        return found;
    }
}
