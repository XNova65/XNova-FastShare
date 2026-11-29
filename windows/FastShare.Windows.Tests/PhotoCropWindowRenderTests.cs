using System.IO;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastShare.Windows.Tests;

/// <summary>Draws the circle editor with a sample picture and saves a picture of the window, to look at it.</summary>
public class PhotoCropWindowRenderTests
{
    [Fact]
    public void TheEditorDrawsAndSavesAPicture()
    {
        Exception? failure = null;
        var path = Path.Combine(Path.GetTempPath(), "fs-crop-window.png");
        var thread = new Thread(() =>
        {
            try
            {
                var visual = new DrawingVisual();
                using (var context = visual.RenderOpen())
                {
                    context.DrawRectangle(new SolidColorBrush(Color.FromRgb(70, 120, 200)), null, new Rect(0, 0, 800, 600));
                    context.DrawEllipse(new SolidColorBrush(Color.FromRgb(250, 215, 175)), null, new Point(470, 250), 150, 150);
                    context.DrawEllipse(Brushes.Black, null, new Point(420, 220), 18, 18);
                    context.DrawEllipse(Brushes.Black, null, new Point(520, 220), 18, 18);
                    context.DrawRectangle(new SolidColorBrush(Color.FromRgb(230, 120, 60)), null, new Rect(0, 480, 800, 120));
                }
                var picture = new RenderTargetBitmap(800, 600, 96, 96, PixelFormats.Pbgra32);
                picture.Render(visual);
                picture.Freeze();

                var window = new PhotoCropWindow(picture) { Left = 0, Top = 0, ShowActivated = false, WindowStartupLocation = WindowStartupLocation.Manual };
                window.Show();
                window.UpdateLayout();
                var size = new Size(window.ActualWidth, window.ActualHeight);
                var target = new RenderTargetBitmap((int)size.Width, (int)size.Height, 96, 96, PixelFormats.Pbgra32);
                target.Render((Visual)window.Content);
                var encoder = new PngBitmapEncoder();
                encoder.Frames.Add(BitmapFrame.Create(target));
                using (var output = File.Create(path)) encoder.Save(output);
                window.Close();
            }
            catch (Exception error) { failure = error; }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        Assert.Null(failure);
        Assert.True(File.Exists(path));
    }
}
