using System.IO;
using System.Reflection;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace FastShare.Windows.Tests;

/// <summary>
/// Pictures of the main window at several sizes and on every page, for checking the layout by eye. Runs only when
/// FASTSHARE_SHOTS names a folder to save them in (a normal test run skips it). The window is drawn off screen, so it
/// works while the installed copy is running.
/// </summary>
[Collection("MainWindow")]
public sealed class WindowShotsTests
{
    private static readonly (int Width, int Height)[] Sizes = [(1280, 800), (1000, 700), (760, 620), (420, 620), (380, 420)];
    private static readonly string[] Views = ["send", "chosen", "transfer", "done", "received", "history", "devices", "settings", "shortcut"];

    /// <summary>Skipped unless FASTSHARE_SHOTS names a folder for the pictures.</summary>
    private sealed class ShotsFactAttribute : FactAttribute
    {
        public ShotsFactAttribute()
        {
            if (string.IsNullOrEmpty(Environment.GetEnvironmentVariable("FASTSHARE_SHOTS")))
                Skip = "Set FASTSHARE_SHOTS to a folder to save pictures of the window.";
        }
    }

    [ShotsFact]
    public void SavePictures()
    {
        var folder = Environment.GetEnvironmentVariable("FASTSHARE_SHOTS")!;
        Directory.CreateDirectory(folder);
        // FASTSHARE_SHOTS_FILES (paths split by ';') shows those files instead of the made-up ones; FASTSHARE_SHOTS_SIZES
        // ("1000x700,420x620") and FASTSHARE_SHOTS_VIEWS ("done,received") pick fewer pictures.
        var samples = Environment.GetEnvironmentVariable("FASTSHARE_SHOTS_FILES") is { Length: > 0 } files
            ? files.Split(';', StringSplitOptions.RemoveEmptyEntries).Select(Path.GetFullPath).ToArray() : Samples(folder);
        var sizes = Environment.GetEnvironmentVariable("FASTSHARE_SHOTS_SIZES") is { Length: > 0 } pick
            ? pick.Split(',').Select(size => size.Split('x')).Select(wh => (int.Parse(wh[0]), int.Parse(wh[1]))).ToArray() : Sizes;
        var views = Environment.GetEnvironmentVariable("FASTSHARE_SHOTS_VIEWS") is { Length: > 0 } only ? only.Split(',') : Views;
        var scales = (Environment.GetEnvironmentVariable("FASTSHARE_SHOTS_SCALES") ?? "100,150").Split(',').Select(int.Parse).ToArray();
        OnUiThread(() =>
        {
            foreach (var (width, height) in sizes)
                foreach (var view in views)
                {
                    var main = new MainWindow { Width = width, Height = height, Left = -20_000, Top = -20_000, ShowInTaskbar = false, ShowActivated = false };
                    main.Show();
                    try
                    {
                        Show(main, view, samples);
                        Settle(main);
                        foreach (var scale in scales)
                            Save(main, Path.Combine(folder, $"{width}x{height}-{view}-{scale}.png"), scale);
                    }
                    finally { main.Close(); }
                }
        });
    }

    /// <summary>
    /// At every smaller size and on every page, nothing sticks out sideways: each visible button lies inside the
    /// window's width, and each one outside a scrolling page lies inside its height too.
    /// </summary>
    [Theory]
    [InlineData(1000, 700)]
    [InlineData(760, 620)]
    [InlineData(420, 620)]
    [InlineData(380, 420)]
    public void EveryButtonFitsInsideTheWindow(int width, int height)
    {
        var samples = Samples(Path.Combine(Path.GetTempPath(), "FastShareWindowTests"));
        var checkedButtons = 0;
        OnUiThread(() =>
        {
            foreach (var view in Views)
            {
                var main = new MainWindow { Width = width, Height = height, Left = -20_000, Top = -20_000, ShowInTaskbar = false, ShowActivated = false };
                main.Show();
                try
                {
                    Show(main, view, samples);
                    Settle(main);
                    var root = (FrameworkElement)main.Content;
                    var buttons = Find<Button>(root).Where(button => button.IsVisible && button.ActualWidth > 0).ToList();
                    checkedButtons += buttons.Count;
                    foreach (var button in buttons)
                    {
                        var box = button.TransformToAncestor(root).TransformBounds(new Rect(0, 0, button.ActualWidth, button.ActualHeight));
                        var label = $"{view} at {width}x{height}: {button.Name} \"{button.Content}\" at {box}";
                        Assert.True(box.Left >= -0.5 && box.Right <= root.ActualWidth + 0.5, $"{label} sticks out sideways");
                        if (!InsideScrolling(button, root))
                            Assert.True(box.Top >= -0.5 && box.Bottom <= root.ActualHeight + 0.5, $"{label} is below the window");
                    }
                    if (view == "transfer" && height >= 620)
                    {
                        // The Cancel button shows without scrolling, above the bottom bar.
                        var cancel = (Button)main.FindName("CancelButton");
                        var bar = (FrameworkElement)main.FindName("BottomBar");
                        var limit = bar.IsVisible ? bar.TransformToAncestor(root).Transform(new Point(0, 0)).Y : root.ActualHeight;
                        var bottom = cancel.TransformToAncestor(root).Transform(new Point(0, cancel.ActualHeight)).Y;
                        Assert.True(bottom <= limit + 0.5, $"Cancel is hidden at {width}x{height} ({bottom} > {limit})");
                    }
                }
                finally { main.Close(); }
            }
        });
        Assert.True(checkedButtons > 20, $"only {checkedButtons} buttons were checked");
    }

    private static bool InsideScrolling(DependencyObject element, DependencyObject root)
    {
        for (var at = VisualTreeHelper.GetParent(element); at is not null && at != root; at = VisualTreeHelper.GetParent(at))
            if (at is ScrollViewer) return true;
        return false;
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

    private static void Show(MainWindow main, string view, string[] samples)
    {
        void Check(string name) => ((RadioButton)main.FindName(name)).IsChecked = true;
        switch (view)
        {
            case "chosen": main.SelectFromShell(samples); break;
            case "transfer":
                var rows = samples.Select(path => new FileRow(Path.GetFileName(path), "1.2 MB", path)).ToList();
                Call(main, "BeginTransferView", "Pixel 9", false, rows, true);
                break;
            case "done": Call(main, "ShowDone", true, "Pixel 9", samples, 3_400_000L, (double?)1.4, null); break;
            // What the Send page shows once a phone's one file is in: the picture at the top and the list on the right.
            case "received": Call(main, "ShowDone", true, "Redmi 9 Power", samples.Take(1).ToArray(), 3_700_000L, (double?)1.4, null); break;
            case "history": Check("HistoryNav"); break;
            case "devices": Check("DevicesNav"); break;
            case "settings": Check("SettingsNav"); HideSaveFolder(main); break;
            case "shortcut":
                // Settings, scrolled to the Clipboard shortcut card (design 27).
                Check("SettingsNav");
                HideSaveFolder(main);
                main.UpdateLayout();
                var card = (FrameworkElement)main.FindName("ClipboardShortcutCard");
                card.BringIntoView(new Rect(0, 0, card.ActualWidth, card.ActualHeight + 60));
                break;
        }
    }

    /// <summary>A made-up save folder, so pictures never show the real user folder.</summary>
    private static void HideSaveFolder(MainWindow main) => ((TextBlock)main.FindName("SaveFolderText")).Text = @"D:\Shared\Downloads";

    private static void Call(object target, string method, params object?[] args) =>
        target.GetType().GetMethod(method, BindingFlags.Instance | BindingFlags.NonPublic)!.Invoke(target, args);

    /// <summary>Lets layout, pictures and the page's glide-in animation finish before the picture is taken.</summary>
    private static void Settle(Window window)
    {
        // FASTSHARE_SHOTS_SETTLE_MS gives slow previews (videos, PDFs) longer to arrive.
        var until = DateTime.UtcNow.AddMilliseconds(int.TryParse(Environment.GetEnvironmentVariable("FASTSHARE_SHOTS_SETTLE_MS"), out var wait) ? wait : 700);
        while (DateTime.UtcNow < until)
        {
            var frame = new DispatcherFrame();
            Dispatcher.CurrentDispatcher.BeginInvoke(DispatcherPriority.Background, () => frame.Continue = false);
            Dispatcher.PushFrame(frame);
            Thread.Sleep(15);
        }
        window.UpdateLayout();
    }

    private static void Save(Window window, string path, int scale)
    {
        var root = (FrameworkElement)window.Content;
        var dpi = 96.0 * scale / 100;
        var shot = new RenderTargetBitmap((int)Math.Ceiling(root.ActualWidth * scale / 100), (int)Math.Ceiling(root.ActualHeight * scale / 100), dpi, dpi, PixelFormats.Pbgra32);
        shot.Render(root);
        var png = new PngBitmapEncoder();
        png.Frames.Add(BitmapFrame.Create(shot));
        using var file = File.Create(path);
        png.Save(file);
    }

    /// <summary>A picture and a document to choose, send and show as done.</summary>
    private static string[] Samples(string folder)
    {
        var dir = Directory.CreateDirectory(Path.Combine(folder, "samples")).FullName;
        var photo = Path.Combine(dir, "Beach at dusk.png");
        if (!File.Exists(photo))
        {
            var pixels = new byte[320 * 240 * 4];
            for (var y = 0; y < 240; y++)
                for (var x = 0; x < 320; x++)
                {
                    var i = (y * 320 + x) * 4;
                    pixels[i] = (byte)(120 + y / 3); pixels[i + 1] = (byte)(80 + x / 4); pixels[i + 2] = (byte)(200 - y / 3); pixels[i + 3] = 255;
                }
            var picture = BitmapSource.Create(320, 240, 96, 96, PixelFormats.Bgra32, null, pixels, 320 * 4);
            var png = new PngBitmapEncoder();
            png.Frames.Add(BitmapFrame.Create(picture));
            using var file = File.Create(photo);
            png.Save(file);
        }
        var notes = Path.Combine(dir, "Trip notes.txt");
        if (!File.Exists(notes)) File.WriteAllText(notes, "Bring the charger.");
        var report = Path.Combine(dir, "Quarterly report.pdf");
        if (!File.Exists(report)) File.WriteAllText(report, "%PDF-1.4");
        return [photo, notes, report];
    }

    private static void OnUiThread(Action action)
    {
        Exception? failure = null;
        // As in the app, pictures that load later come back on the window's own thread (without this, rows filled before
        // the first frame never showed their pictures here).
        var thread = new Thread(() =>
        {
            SynchronizationContext.SetSynchronizationContext(new System.Windows.Threading.DispatcherSynchronizationContext());
            try { action(); } catch (Exception error) { failure = error; }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
    }
}
