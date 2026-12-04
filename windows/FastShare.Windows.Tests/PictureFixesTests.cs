using System.IO;
using System.Reflection;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>The corner card's place on screen, and the shared picture box's edge cases.</summary>
[Collection("MainWindow")]
public sealed class PictureFixesTests
{
    private static readonly Rect WorkArea = new(0, 0, 1920, 1032);

    /// <summary>The window stays inside the work area: it never covers the taskbar or reaches onto the next screen.</summary>
    [Theory]
    [InlineData(432, 180)]
    [InlineData(432, 128)]
    public void TheCardWindowStaysInsideTheWorkArea(double width, double height)
    {
        var at = ReceiveCard.Place(WorkArea, new Size(width, height));
        Assert.True(at.X + width <= WorkArea.Right, $"the window reaches {at.X + width - WorkArea.Right} px past the right edge");
        Assert.True(at.Y + height <= WorkArea.Bottom, $"the window reaches {at.Y + height - WorkArea.Bottom} px below the work area");
        Assert.True(at.X >= WorkArea.Left && at.Y >= WorkArea.Top);
    }

    /// <summary>
    /// A prompt sits above the card with the same gap as before the card's window grew to hold its shadow: 24 px from
    /// the prompt's card to the receive card.
    /// </summary>
    [Fact]
    public void APromptKeepsItsGapAboveTheCard()
    {
        const double cardHeight = 120, cardMargin = 32, promptMargin = 12, promptHeight = 200;
        var window = cardHeight + cardMargin * 2;
        var cardTop = ReceiveCard.Place(WorkArea, new Size(432, window)).Y + cardMargin;
        // PromptWindow: Top = area.Bottom - ActualHeight - 8 - below.
        var promptTop = WorkArea.Bottom - promptHeight - 8 - ReceiveCard.HeightBelowPrompts(window);
        var promptCardBottom = promptTop + promptHeight - promptMargin;
        Assert.Equal(24, cardTop - promptCardBottom, 3);
    }

    /// <summary>A PDF's first page or a text page in the transfer view is shown whole, not cropped to fill.</summary>
    [Fact]
    public void ThePdfPageInTheTransferViewIsShownWhole() => OnUiThread(() =>
    {
        var main = new MainWindow();
        try
        {
            var row = new FileRow("Invoice.pdf", "1 MB", @"C:\x\Invoice.pdf");
            typeof(MainWindow).GetMethod("ShowStage", BindingFlags.Instance | BindingFlags.NonPublic)!.Invoke(main, [row]);
            Assert.True(((RoundedPicture)main.FindName("NowImage")).Whole);
            var photo = new FileRow("IMG_1.jpg", "1 MB", @"C:\x\IMG_1.jpg");
            typeof(MainWindow).GetMethod("ShowStage", BindingFlags.Instance | BindingFlags.NonPublic)!.Invoke(main, [photo]);
            Assert.False(((RoundedPicture)main.FindName("NowImage")).Whole);
        }
        finally { main.Close(); }
    });

    /// <summary>The sender said it's a video: the play mark shows even when the name has no video extension.</summary>
    [Fact]
    public void AVideoWithoutAVideoNameStillGetsThePlayMark() => OnUiThread(() =>
    {
        var video = Render(new RoundedPicture { Source = Solid(255, 0, 0, 4, 4), FileName = "clip", Video = true }, 92);
        Assert.True(Pixel(video, 47, 46)[0] > 200 && Pixel(video, 47, 46)[1] > 200, "no play mark");
        // And the prompt passes on what the sender said.
        var tile = (UIElement)typeof(PromptWindow).GetMethod("Tile", BindingFlags.Static | BindingFlags.NonPublic)!
            .Invoke(null, [new OfferTile("clip", Solid(255, 0, 0, 4, 4), true, null)])!;
        Assert.Contains(Find<RoundedPicture>(tile), box => box.Video);
    });

    /// <summary>
    /// Every place that shows a file's picture goes through RoundedPicture: no XAML Image or ImageBrush bound to a
    /// thumbnail, named or not, and no picture built in code with a plain Image.
    /// </summary>
    [Fact]
    public void NoScreenDrawsAThumbnailItsOwnWay()
    {
        var root = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "FastShare.Windows"));
        foreach (var file in Directory.GetFiles(root, "*.xaml", SearchOption.AllDirectories).Where(path => !path.Contains(Path.DirectorySeparatorChar + "obj" + Path.DirectorySeparatorChar)))
        {
            var text = File.ReadAllText(file);
            Assert.False(Regex.IsMatch(text, @"<Image\b[^>]*Source=""\{Binding\s+Thumb"), $"{Path.GetFileName(file)} has an Image bound to a thumbnail");
            Assert.False(Regex.IsMatch(text, @"<ImageBrush\b[^>]*ImageSource=""\{Binding\s+Thumb"), $"{Path.GetFileName(file)} has an ImageBrush bound to a thumbnail");
        }
        foreach (var file in Directory.GetFiles(root, "*.cs", SearchOption.AllDirectories).Where(path => !path.Contains(Path.DirectorySeparatorChar + "obj" + Path.DirectorySeparatorChar)))
            Assert.False(Regex.IsMatch(File.ReadAllText(file), @"new\s+(System\.Windows\.Controls\.)?Image\s*[({]"), $"{Path.GetFileName(file)} builds a plain Image");
    }

    [Fact]
    public void ClearBarsAboveAndBelowAPictureAreTrimmed()
    {
        // 10 x 20: rows 0-4 and 15-19 see-through, the middle opaque.
        var pixels = new byte[10 * 20 * 4];
        for (var y = 5; y < 15; y++)
            for (var x = 0; x < 10; x++) { var i = (y * 10 + x) * 4; pixels[i + 2] = 255; pixels[i + 3] = 255; }
        var image = BitmapSource.Create(10, 20, 96, 96, PixelFormats.Bgra32, null, pixels, 40);
        var trimmed = (BitmapSource)Thumbnails.TrimClearEdges(image)!;
        Assert.Equal(10, trimmed.PixelWidth);
        Assert.Equal(10, trimmed.PixelHeight);
    }

    [Fact]
    public void AFullyClearOrFullyOpaquePictureIsLeftAsItIs()
    {
        var clear = BitmapSource.Create(8, 8, 96, 96, PixelFormats.Bgra32, null, new byte[8 * 8 * 4], 32);
        Assert.Same(clear, Thumbnails.TrimClearEdges(clear));
        var opaque = Solid(10, 20, 30, 8, 8);
        Assert.Same(opaque, Thumbnails.TrimClearEdges(opaque));
        Assert.Null(Thumbnails.TrimClearEdges(null));
    }

    private static RenderTargetBitmap Render(RoundedPicture box, double size)
    {
        box.Width = box.Height = size;
        box.Measure(new Size(size, size));
        box.Arrange(new Rect(0, 0, size, size));
        var shot = new RenderTargetBitmap((int)size, (int)size, 96, 96, PixelFormats.Pbgra32);
        shot.Render(box);
        return shot;
    }

    private static BitmapSource Solid(byte r, byte g, byte b, int width, int height)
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
        return pixel;
    }

    private static List<T> Find<T>(DependencyObject root) where T : DependencyObject
    {
        var found = new List<T>();
        if (root is T self) found.Add(self);
        foreach (var child in LogicalTreeHelper.GetChildren(root).OfType<DependencyObject>()) found.AddRange(Find<T>(child));
        return found;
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
