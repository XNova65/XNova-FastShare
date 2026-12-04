using System.IO;
using System.Reflection;
using System.Threading;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace FastShare.Windows.Tests;

/// <summary>
/// A screenshot tool, not a check: it asserts nothing. It saves pictures of the Accept prompt (a photo, a video, an app
/// and a PDF) and of the Nearby tiles, at 100 and 150%, for looking at by eye. Runs only when FASTSHARE_PROMPT_SHOTS
/// names a folder (and FASTSHARE_PROMPT_FILES lists the files, split by ';'); a normal test run skips it.
/// </summary>
[Collection("MainWindow")]
public sealed class PromptShotsTests
{
    private sealed class PromptShotsFactAttribute : FactAttribute
    {
        public PromptShotsFactAttribute()
        {
            if (string.IsNullOrEmpty(Environment.GetEnvironmentVariable("FASTSHARE_PROMPT_SHOTS")))
                Skip = "Set FASTSHARE_PROMPT_SHOTS to a folder to save pictures of the Accept prompt.";
        }
    }

    [PromptShotsFact]
    public void SavePictures()
    {
        var folder = Environment.GetEnvironmentVariable("FASTSHARE_PROMPT_SHOTS")!;
        Directory.CreateDirectory(folder);
        var files = (Environment.GetEnvironmentVariable("FASTSHARE_PROMPT_FILES") ?? "").Split(';', StringSplitOptions.RemoveEmptyEntries).Select(Path.GetFullPath).ToArray();
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                // The prompt places itself using the app's window list: an app object for this run (pictures only, run on its own).
                if (Application.Current is null) _ = new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
                var tiles = files.Select(path =>
                {
                    var name = Path.GetFileName(path);
                    var kind = Ui.FileIcons.StyleOf(name, folder: false);
                    var picture = kind is "photo" or "video" ? Ui.Thumbnails.GetAsync(path, 200).GetAwaiter().GetResult() : null;
                    return new OfferTile(name, picture, kind == "video", kind == "app" ? "App" : null);
                }).ToList();
                var offer = new OfferPrompt("Redmi 9 Power wants to share", $"{tiles.Count} files · 12.4 MB", tiles, null, "Decline and block Redmi 9 Power");
                var prompt = (Window)typeof(PromptWindow).GetConstructor(BindingFlags.Instance | BindingFlags.NonPublic, null,
                    [typeof(string), typeof(string), typeof(string), typeof(string), typeof(string)], null)!
                    .Invoke([offer.Title, offer.Body, null, "Accept", "Decline"]);
                typeof(PromptWindow).GetMethod("ShowOffer", BindingFlags.Instance | BindingFlags.NonPublic)!.Invoke(prompt, [offer]);
                prompt.ShowActivated = false;
                prompt.Show();
                prompt.Left = -20_000; prompt.Top = -20_000;
                Settle(prompt);
                try
                {
                    foreach (var scale in new[] { 100, 150 })
                        Save(prompt, Path.Combine(folder, $"prompt-{scale}.png"), scale);
                }
                finally { prompt.Close(); }
            }
            catch (Exception error) { failure = error; }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
    }

    /// <summary>The Nearby list's device tiles (a phone, a computer, one picked), at 100 and 150%.</summary>
    [PromptShotsFact]
    public void SaveNearbyPictures()
    {
        var folder = Environment.GetEnvironmentVariable("FASTSHARE_PROMPT_SHOTS")!;
        Directory.CreateDirectory(folder);
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                static DeviceRow Row(string name, string fingerprint, string type) =>
                    new(new Networking.NearbyPeer("id-" + fingerprint, name, "192.168.1.20", 39770, new string('a', 32), fingerprint, type), name, "Nearby", Brushes.White);
                var main = new MainWindow();
                var rows = new[] { Row("Redmi 9 Power", "f1", "android"), Row("Office PC", "f2", "windows"), Row("Galaxy M35", "f3", "android") };
                var list = new System.Windows.Controls.ItemsControl
                {
                    ItemTemplate = ((System.Windows.Controls.ItemsControl)main.FindName("PeerDevices")).ItemTemplate,
                    ItemsPanel = ((System.Windows.Controls.ItemsControl)main.FindName("PeerDevices")).ItemsPanel,
                    ItemsSource = rows,
                };
                var window = new Window { Resources = main.Resources, Content = list, Width = 460, Height = 200, Left = -20_000, Top = -20_000,
                    ShowInTaskbar = false, ShowActivated = false, WindowStyle = WindowStyle.None, AllowsTransparency = true, Background = Brushes.Transparent };
                window.Show();
                Settle(window);
                try
                {
                    foreach (var scale in new[] { 100, 150 })
                        Save(window, Path.Combine(folder, $"nearby-{scale}.png"), scale);
                }
                finally { window.Close(); main.Close(); }
            }
            catch (Exception error) { failure = error; }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
    }

    private static void Save(Window window, string path, int scale)
    {
        var root = (Visual)VisualTreeHelper.GetChild(window, 0);
        var k = scale / 100.0;
        double pad = 24, w = window.ActualWidth + pad * 2, h = window.ActualHeight + pad * 2;
        var shot = new RenderTargetBitmap((int)Math.Ceiling(window.ActualWidth * k), (int)Math.Ceiling(window.ActualHeight * k), 96 * k, 96 * k, PixelFormats.Pbgra32);
        shot.Render(root);
        var visual = new DrawingVisual();
        using (var dc = visual.RenderOpen())
        {
            dc.DrawRectangle(new LinearGradientBrush(Color.FromRgb(0x1B, 0x22, 0x33), Color.FromRgb(0x3A, 0x2A, 0x4A), 30), null, new Rect(0, 0, w, h));
            dc.DrawImage(shot, new Rect(pad, pad, window.ActualWidth, window.ActualHeight));
        }
        var result = new RenderTargetBitmap((int)Math.Ceiling(w * k), (int)Math.Ceiling(h * k), 96 * k, 96 * k, PixelFormats.Pbgra32);
        result.Render(visual);
        var png = new PngBitmapEncoder();
        png.Frames.Add(BitmapFrame.Create(result));
        using var file = File.Create(path);
        png.Save(file);
    }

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
}
