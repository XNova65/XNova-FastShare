using System.IO;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>The one picture box every PC screen uses: an even frame, a picture that fills it, the phone's play mark.</summary>
public sealed class RoundedPictureBoxTests
{
    [Theory]
    [InlineData(100)]
    [InlineData(125)]
    [InlineData(150)]
    public void TheFrameIsEvenAndThePictureFillsRightUpToIt(int scale) => OnUiThread(() =>
    {
        var shot = Render(new RoundedPicture { Source = Solid(255, 0, 0, 300, 160), CornerRadius = 16, FrameBrush = Brushes.Lime, FrameThickness = 2 }, 92, scale);
        int n = shot.PixelWidth, frame = (int)Math.Round(2 * scale / 100.0);
        // Along each side's middle: the frame, then straight into the picture, the same on all four sides.
        for (var i = n / 4; i < n * 3 / 4; i++)
            foreach (var (x, y, inward) in new[] { (0, i, (1, 0)), (n - 1, i, (-1, 0)), (i, 0, (0, 1)), (i, n - 1, (0, -1)) })
            {
                Assert.True(IsGreen(Pixel(shot, x, y)), $"no frame at {x},{y} ({scale}%)");
                var (dx, dy) = inward;
                Assert.True(IsRed(Pixel(shot, x + dx * (frame + 1), y + dy * (frame + 1))), $"a gap between frame and picture at {x},{y} ({scale}%)");
            }
        // Outside the rounded corners: nothing at all.
        foreach (var (x, y) in new[] { (0, 0), (n - 1, 0), (0, n - 1), (n - 1, n - 1) })
            Assert.True(Pixel(shot, x, y)[3] < 20, $"the corner at {x},{y} is square ({scale}%)");
    });

    [Fact]
    public void AVideoGetsThePhonesPlayMarkAndAPhotoDoesNot() => OnUiThread(() =>
    {
        var video = Render(new RoundedPicture { Source = Solid(255, 0, 0), FileName = "VID_1.mp4" }, 92, 100);
        var photo = Render(new RoundedPicture { Source = Solid(255, 0, 0), FileName = "IMG_1.jpg" }, 92, 100);
        // The triangle is white in the middle; the circle darkens the picture round it.
        Assert.True(Pixel(video, 47, 46)[0] > 200 && Pixel(video, 47, 46)[1] > 200, "no white play triangle in the middle of a video");
        Assert.True(Pixel(video, 46, 31)[2] < 160, "no dark circle round the play mark");
        Assert.True(IsRed(Pixel(photo, 46, 46)), "a photo got a play mark");
        // Too small for one (the phone shows none under 40), and a type icon never gets one.
        var small = Render(new RoundedPicture { Source = Solid(255, 0, 0), FileName = "VID_1.mp4" }, 36, 100);
        Assert.True(IsRed(Pixel(small, 18, 18)), "a play mark on a tiny tile");
    });

    /// <summary>
    /// Every place that shows a file's picture goes through RoundedPicture, so a fix there reaches all of them: no
    /// screen draws a thumbnail with its own ImageBrush or Image any more.
    /// </summary>
    [Fact]
    public void EveryScreenDrawsPicturesWithTheSharedBox()
    {
        var root = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "FastShare.Windows"));
        foreach (var file in Directory.GetFiles(root, "*.xaml"))
        {
            var text = File.ReadAllText(file);
            Assert.False(Regex.IsMatch(text, @"ImageSource=""\{Binding Thumb"), $"{Path.GetFileName(file)} draws a thumbnail with its own ImageBrush");
            foreach (var name in new[] { "SavedThumb", "PillThumb", "LiquidThumb", "NowImage" })
                Assert.False(Regex.IsMatch(text, $@"<Image\b[^>]*x:Name=""{name}"""), $"{Path.GetFileName(file)}: {name} is a plain Image again");
        }
        Assert.DoesNotContain("new System.Windows.Controls.Image", File.ReadAllText(Path.Combine(root, "PromptWindow.xaml.cs")));
    }

    private static RenderTargetBitmap Render(RoundedPicture box, double size, int scale)
    {
        box.Width = box.Height = size;
        box.Measure(new Size(size, size));
        box.Arrange(new Rect(0, 0, size, size));
        var k = scale / 100.0;
        var shot = new RenderTargetBitmap((int)Math.Round(size * k), (int)Math.Round(size * k), 96 * k, 96 * k, PixelFormats.Pbgra32);
        shot.Render(box);
        return shot;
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
        return pixel;
    }

    private static bool IsRed(byte[] p) => p[2] > 200 && p[1] < 60 && p[0] < 60 && p[3] > 240;
    private static bool IsGreen(byte[] p) => p[1] > 150 && p[2] < 120 && p[3] > 150;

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
