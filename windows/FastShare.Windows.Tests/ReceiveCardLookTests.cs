using System.IO;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace FastShare.Windows.Tests;

/// <summary>
/// How the "Received" corner card looks: pictures of it on light and dark desktops at 100, 125 and 150% (only when
/// FASTSHARE_CARD_SHOTS names a folder), and lasting checks that nothing dark shows outside its rounded corners and
/// that the picture fills its rounded box.
/// </summary>
[Collection("MainWindow")]
public sealed class ReceiveCardLookTests
{
    private sealed class CardShotsFactAttribute : FactAttribute
    {
        public CardShotsFactAttribute()
        {
            if (string.IsNullOrEmpty(Environment.GetEnvironmentVariable("FASTSHARE_CARD_SHOTS")))
                Skip = "Set FASTSHARE_CARD_SHOTS to a folder (and FASTSHARE_CARD_SAMPLES to the sample files) to save pictures of the card.";
        }
    }

    [CardShotsFact]
    public void SavePictures()
    {
        var folder = Environment.GetEnvironmentVariable("FASTSHARE_CARD_SHOTS")!;
        var samples = Environment.GetEnvironmentVariable("FASTSHARE_CARD_SAMPLES") ?? folder;
        Directory.CreateDirectory(folder);
        var cases = new (string Name, string File)[]
        {
            ("photo-landscape", "IMG_landscape.jpg"), ("photo-portrait", "IMG_portrait.jpg"),
            ("video", "VID_20261204_181126.mp4"), ("video-landscape", "VID_landscape.mp4"), ("video-rotated", "VID_rotated.mp4"),
            ("apk", "Telegram.apk"), ("pdf", "Invoice.pdf"), ("zip", "Photos.zip"), ("folder", "Holiday folder"), ("unknown", "notes.qqq"),
        };
        OnUiThread(() =>
        {
            foreach (var (name, file) in cases)
            {
                var path = Path.GetFullPath(Path.Combine(samples, file));
                var picture = Ui.Thumbnails.GetAsync(path, 200).GetAwaiter().GetResult();
                var card = SavedCard(path, picture);
                try
                {
                    foreach (var scale in new[] { 100, 125, 150 })
                        foreach (var dark in new[] { false, true })
                            Save(Composite(card, scale, dark), Path.Combine(folder, $"{name}-{(dark ? "dark" : "light")}-{scale}.png"));
                }
                finally { card.Close(); }
            }
            var pill = Open();
            try
            {
                foreach (var scale in new[] { 100, 125, 150 })
                    Save(Composite(pill, scale, dark: false), Path.Combine(folder, $"pill-light-{scale}.png"));
            }
            finally { pill.Close(); }
        });
    }

    /// <summary>
    /// Outside the card's rounded corners the window is see-through: no square of shadow or anything dark where the
    /// corner curves away, which on the desktop shows as a dark block behind the corner by the × button.
    /// </summary>
    [Theory]
    [InlineData(100)]
    [InlineData(125)]
    [InlineData(150)]
    public void NothingDarkShowsOutsideTheRoundedCorners(int scale) => OnUiThread(() =>
    {
        var card = SavedCard(@"C:\x\VID_1.mp4", Solid(255, 0, 0));
        try
        {
            var shot = Shot(card, scale);
            var box = (FrameworkElement)card.FindName("Actions");
            var at = box.TransformToAncestor(card).Transform(new Point(0, 0));
            double k = scale / 100.0, w = box.ActualWidth, h = box.ActualHeight;
            // Just outside each corner's curve, a little in from the window's edge.
            foreach (var (x, y) in new[] { (at.X + 3, at.Y + 3), (at.X + w - 3, at.Y + 3), (at.X + 3, at.Y + h - 3), (at.X + w - 3, at.Y + h - 3) })
            {
                var alpha = Pixel(shot, (int)(x * k), (int)(y * k))[3];
                Assert.True(alpha < 90, $"something dark (alpha {alpha}) shows outside the rounded corner at {x:0},{y:0}");
            }
            // The shadow fades out before the window's edge, so it never ends in a straight, square line.
            int width = shot.PixelWidth, height = shot.PixelHeight;
            for (var x = 0; x < width; x++)
                foreach (var y in new[] { 0, height - 1 })
                    Assert.True(Pixel(shot, x, y)[3] < 12, $"the shadow is cut square at the window's edge ({x},{y})");
            for (var y = 0; y < height; y++)
                foreach (var x in new[] { 0, width - 1 })
                    Assert.True(Pixel(shot, x, y)[3] < 12, $"the shadow is cut square at the window's edge ({x},{y})");
        }
        finally { card.Close(); }
    });

    /// <summary>The picture fills its rounded box right up to the green frame: no gap, ring or band, at any shape.</summary>
    [Theory]
    [InlineData(400, 200)]
    [InlineData(200, 400)]
    [InlineData(200, 200)]
    public void ThePictureFillsItsRoundedBox(int width, int height) => OnUiThread(() =>
    {
        var card = SavedCard(@"C:\x\IMG_1.jpg", Solid(255, 0, 0, width, height));
        try
        {
            var shot = Shot(card, 100);
            var tile = Find<FrameworkElement>(card).First(box => box.Width == 84 && box.Height == 84);
            var at = tile.TransformToAncestor(card).Transform(new Point(0, 0));
            int left = (int)Math.Round(at.X), top = (int)Math.Round(at.Y);
            // Every pixel from just inside the 2 px frame to the middle is the picture, along all four sides.
            for (var i = 18; i < 84 - 18; i++)
                foreach (var (x, y) in new[] { (2, i), (81, i), (i, 2), (i, 81) })
                    Assert.True(IsRed(Pixel(shot, left + x, top + y)), $"the picture doesn't reach the frame at {x},{y} of the box");
            // The frame itself is green all round, with nothing between it and the picture.
            foreach (var (x, y) in new[] { (0, 42), (83, 42), (42, 0), (42, 83) })
                Assert.True(IsGreen(Pixel(shot, left + x, top + y)), $"the green frame is missing at {x},{y} of the box");
        }
        finally { card.Close(); }
    });

    /// <summary>A file with no picture shows its type icon whole and centred in the box, as the phone does.</summary>
    [Fact]
    public void AFileIconSitsWholeInTheMiddleOfTheBox() => OnUiThread(() =>
    {
        // A solid red "icon" shows where and how big the icon is drawn.
        var icon = Ui.FileIcons.MarkIcon(Solid(255, 0, 0, 200, 200));
        var card = SavedCard(@"C:\x\Telegram.apk", icon);
        try
        {
            var shot = Shot(card, 100);
            var tile = Find<FrameworkElement>(card).First(box => box.Width == 84 && box.Height == 84);
            var at = tile.TransformToAncestor(card).Transform(new Point(0, 0));
            int left = (int)Math.Round(at.X), top = (int)Math.Round(at.Y);
            // 56 px of 84, in the middle: from 14 to 70 on both axes.
            foreach (var (x, y) in new[] { (42, 42), (16, 42), (67, 42), (42, 16), (42, 67) })
                Assert.True(IsRed(Pixel(shot, left + x, top + y)), $"the icon is missing at {x},{y} of the box");
            foreach (var (x, y) in new[] { (10, 42), (73, 42), (42, 10), (42, 73) })
                Assert.False(IsRed(Pixel(shot, left + x, top + y)), $"the icon is cropped to fill the box at {x},{y}");
        }
        finally { card.Close(); }
    });

    // ---- helpers ----

    private static ReceiveCard Open()
    {
        var card = (ReceiveCard)Activator.CreateInstance(typeof(ReceiveCard), nonPublic: true)!;
        card.Left = -20_000; card.Top = -20_000;
        ((TextBlock)card.FindName("TitleText")).Text = "VID_20261204_181126.mp4";
        ((TextBlock)card.FindName("DetailText")).Text = "Redmi 9 Power · 42%";
        ((TextBlock)card.FindName("SpeedText")).Text = "38 MB/s";
        ((FrameworkElement)card.FindName("Liquid")).Width = 160;
        card.Show();
        Settle(card);
        return card;
    }

    /// <summary>The card in its saved state, as it shows once a file is in.</summary>
    private static ReceiveCard SavedCard(string path, ImageSource? picture)
    {
        var card = (ReceiveCard)Activator.CreateInstance(typeof(ReceiveCard), nonPublic: true)!;
        card.Left = -20_000; card.Top = -20_000;
        ((TextBlock)card.FindName("SavedTitle")).Text = Path.GetFileName(path);
        ((TextBlock)card.FindName("SavedDetail")).Text = "Redmi 9 Power · 3.7 MB · checked";
        ReceiveCard.ShowPicture(card, path, picture);
        ((FrameworkElement)card.FindName("Pill")).Visibility = Visibility.Collapsed;
        ((FrameworkElement)card.FindName("Actions")).Visibility = Visibility.Visible;
        card.Show();
        Settle(card);
        return card;
    }

    /// <summary>What the see-through window draws, pixel for pixel, at a display scale.</summary>
    private static RenderTargetBitmap Shot(Window window, int scale)
    {
        var root = (Visual)VisualTreeHelper.GetChild(window, 0);
        var k = scale / 100.0;
        var shot = new RenderTargetBitmap((int)Math.Ceiling(window.ActualWidth * k), (int)Math.Ceiling(window.ActualHeight * k), 96 * k, 96 * k, PixelFormats.Pbgra32);
        shot.Render(root);
        return shot;
    }

    /// <summary>The window over a desktop wallpaper, with room around it so a shadow cut at the window's edge shows.</summary>
    private static BitmapSource Composite(Window window, int scale, bool dark)
    {
        var shot = Shot(window, scale);
        var k = scale / 100.0;
        double pad = 24, w = window.ActualWidth + pad * 2, h = window.ActualHeight + pad * 2;
        var visual = new DrawingVisual();
        using (var dc = visual.RenderOpen())
        {
            var wallpaper = dark
                ? new LinearGradientBrush(Color.FromRgb(0x1B, 0x22, 0x33), Color.FromRgb(0x3A, 0x2A, 0x4A), 30)
                : new LinearGradientBrush(Color.FromRgb(0xE8, 0xF0, 0xFA), Color.FromRgb(0xFF, 0xF4, 0xE2), 30);
            dc.DrawRectangle(wallpaper, null, new Rect(0, 0, w, h));
            dc.DrawImage(shot, new Rect(pad, pad, window.ActualWidth, window.ActualHeight));
        }
        var result = new RenderTargetBitmap((int)Math.Ceiling(w * k), (int)Math.Ceiling(h * k), 96 * k, 96 * k, PixelFormats.Pbgra32);
        result.Render(visual);
        return result;
    }

    private static void Save(BitmapSource image, string path)
    {
        var png = new PngBitmapEncoder();
        png.Frames.Add(BitmapFrame.Create(image));
        using var file = File.Create(path);
        png.Save(file);
    }

    private static BitmapSource Solid(byte r, byte g, byte b, int width = 4, int height = 4)
    {
        var pixels = Enumerable.Repeat(new byte[] { b, g, r, 255 }, width * height).SelectMany(p => p).ToArray();
        var image = BitmapSource.Create(width, height, 96, 96, PixelFormats.Bgra32, null, pixels, width * 4);
        image.Freeze();
        return image;
    }

    private static byte[] Pixel(BitmapSource shot, int x, int y)
    {
        var pixel = new byte[4];
        shot.CopyPixels(new Int32Rect(x, y, 1, 1), pixel, 4, 0);
        return pixel; // B, G, R, A (premultiplied)
    }

    private static bool IsRed(byte[] p) => p[2] > 200 && p[1] < 60 && p[0] < 60 && p[3] > 240;
    private static bool IsGreen(byte[] p) => p[1] > 150 && p[2] < 120 && p[3] > 200;

    /// <summary>Lets layout, pictures and the slide-in finish before the picture is taken.</summary>
    private static void Settle(Window window)
    {
        var until = DateTime.UtcNow.AddMilliseconds(900);
        while (DateTime.UtcNow < until)
        {
            var frame = new DispatcherFrame();
            Dispatcher.CurrentDispatcher.BeginInvoke(DispatcherPriority.Background, () => frame.Continue = false);
            Dispatcher.PushFrame(frame);
            Thread.Sleep(15);
        }
        window.UpdateLayout();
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
