using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastShare.Windows.Ui;

/// <summary>
/// The phone's look on the PC: a dusk scene behind the window, and frosted glass panels that show a blurred,
/// tinted copy of exactly the part of the scene behind them. The blur is baked into an image, so the glass costs
/// nothing to draw (no live blur), and it stays lined up when the window is resized or the panel moves.
/// </summary>
public static class Frost
{
    private static BitmapSource? Scene;
    private static BitmapSource? Frosted;

    /// <summary>The user's own picture (Settings), kept as a private copy.</summary>
    public static readonly string WallpaperPath = System.IO.Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare", "wallpaper.jpg");

    /// <summary>Raised on the UI thread after the wallpaper changes, so the window can repaint its background.</summary>
    public static event Action? Changed;

    public static bool HasWallpaper => File.Exists(WallpaperPath);

    static Frost()
    {
        if (HasWallpaper && FromFile(WallpaperPath) is { } custom) (Scene, Frosted) = (custom.Scene, custom.Frosted);
        else (Scene, Frosted) = (Load("dusk.jpg"), DefaultFrost());
    }

    /// <summary>
    /// Uses [source] as the wallpaper (copied in, scaled to screen size). False if it isn't a picture or couldn't be
    /// kept. Decoding runs off the screen thread, so a huge photo never freezes the window.
    /// </summary>
    public static async Task<bool> SetWallpaperAsync(string source)
    {
        var loaded = await OnStaThread(() => FromFile(source)).ConfigureAwait(true);
        if (loaded is not { } ready) return false;
        // Saved only if it really is saved: otherwise the picture would vanish at the next start.
        if (!await Task.Run(() => SaveOriginal(ready.Original)).ConfigureAwait(true)) return false;
        Apply(ready.Scene, ready.Frosted);
        return true;
    }

    /// <summary>Writes beside the old file and swaps it in, so a failure never leaves a broken wallpaper behind.</summary>
    private static bool SaveOriginal(BitmapSource original)
    {
        var temporary = WallpaperPath + ".tmp";
        try
        {
            Directory.CreateDirectory(System.IO.Path.GetDirectoryName(WallpaperPath)!);
            var encoder = new JpegBitmapEncoder { QualityLevel = 90 };
            encoder.Frames.Add(BitmapFrame.Create(original));
            using (var output = File.Create(temporary)) encoder.Save(output);
            File.Move(temporary, WallpaperPath, overwrite: true);
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or NotSupportedException or InvalidOperationException)
        {
            Background.AppLog.Warn("Couldn't keep the wallpaper", error);
            try { File.Delete(temporary); } catch (Exception) { }
            return false;
        }
    }

    /// <summary>Picture work needs a single-threaded apartment, which the thread pool doesn't give.</summary>
    private static Task<T> OnStaThread<T>(Func<T> work)
    {
        var done = new TaskCompletionSource<T>();
        var thread = new Thread(() =>
        {
            try { done.SetResult(work()); }
            catch (Exception error) { done.SetException(error); }
        }) { IsBackground = true, Name = "FastShare-Wallpaper" };
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        return done.Task;
    }

    /// <summary>How much darker the glass is than the scene behind it, so white text stays readable even over the bright sky.</summary>
    private const double GlassTint = 0.34;

    private static BitmapSource? DefaultFrost() => Load("dusk_frost.jpg") is { } frost ? Darken(frost, GlassTint) : null;

    private static BitmapSource Darken(BitmapSource source, double amount)
    {
        var visual = new DrawingVisual();
        using (var context = visual.RenderOpen())
        {
            context.DrawImage(source, new Rect(0, 0, source.PixelWidth, source.PixelHeight));
            context.DrawRectangle(new SolidColorBrush(Color.FromArgb((byte)(amount * 255), 0x0B, 0x0D, 0x14)), null,
                new Rect(0, 0, source.PixelWidth, source.PixelHeight));
        }
        var result = new RenderTargetBitmap(source.PixelWidth, source.PixelHeight, 96, 96, PixelFormats.Pbgra32);
        result.Render(visual);
        result.Freeze();
        return result;
    }

    /// <summary>Back to FastShare's own dusk scene.</summary>
    public static void ClearWallpaper()
    {
        try { File.Delete(WallpaperPath); } catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
        Apply(Load("dusk.jpg"), DefaultFrost());
    }

    private static void Apply(BitmapSource? scene, BitmapSource? frosted)
    {
        (Scene, Frosted) = (scene, frosted);
        lock (Panels)
            foreach (var reference in Panels)
                if (reference.TryGetTarget(out var panel) && panel.Background is ImageBrush brush && frosted is not null) brush.ImageSource = frosted;
        Changed?.Invoke();
        foreach (var window in Watched.ToArray()) Align(window);
    }

    /// <summary>
    /// A picture file as a sharp scene (at most 1920 across) and a frosted copy: shrunk to a few dozen pixels and
    /// drawn back large and smooth, then dimmed if it is bright so white text stays readable on the glass.
    /// </summary>
    private static (BitmapSource Scene, BitmapSource Frosted, BitmapSource Original)? FromFile(string path)
    {
        try
        {
            var (rawWidth, orientation) = ReadSizeAndOrientation(path);
            var decoded = new BitmapImage();
            decoded.BeginInit();
            decoded.UriSource = new Uri(path);
            // Only shrink big pictures: a small one is never blown up.
            if (rawWidth > 1920) decoded.DecodePixelWidth = 1920;
            decoded.CacheOption = BitmapCacheOption.OnLoad;
            decoded.CreateOptions = BitmapCreateOptions.IgnoreImageCache;
            decoded.EndInit();
            decoded.Freeze();
            // Camera photos store their turn in the file's metadata, not in the pixels.
            BitmapSource image = decoded;
            Transform? turn = orientation switch
            {
                3 or 4 => new RotateTransform(180),
                6 or 5 => new RotateTransform(90),
                8 or 7 => new RotateTransform(270),
                _ => null,
            };
            if (turn is not null)
            {
                var rotated = new TransformedBitmap(decoded, turn);
                rotated.Freeze();
                image = rotated;
            }
            var original = image;
            var tiny = new TransformedBitmap(image, new ScaleTransform(48.0 / image.PixelWidth, 48.0 / image.PixelWidth));
            var light = AverageLight(tiny);
            var dim = Math.Clamp(1 - 0.30 / Math.Max(light, 0.30), 0, 0.6); // bright pictures darker, dark ones as they are
            int width = 480, height = Math.Max(2, (int)(480.0 * image.PixelHeight / image.PixelWidth));
            var visual = new DrawingVisual();
            RenderOptions.SetBitmapScalingMode(visual, BitmapScalingMode.HighQuality);
            using (var context = visual.RenderOpen())
            {
                context.DrawImage(tiny, new Rect(0, 0, width, height));
                // The glass is never lighter than a dark tint, whatever the picture, so white text always reads on it.
                context.DrawRectangle(new SolidColorBrush(Color.FromArgb((byte)(Math.Max(dim, GlassTint) * 255), 0, 0, 0)), null, new Rect(0, 0, width, height));
            }
            var frosted = new RenderTargetBitmap(width, height, 96, 96, PixelFormats.Pbgra32);
            frosted.Render(visual);
            frosted.Freeze();
            BitmapSource scene = image;
            if (dim > 0.02)
            {
                var sharp = new DrawingVisual();
                using (var context = sharp.RenderOpen())
                {
                    context.DrawImage(image, new Rect(0, 0, image.PixelWidth, image.PixelHeight));
                    context.DrawRectangle(new SolidColorBrush(Color.FromArgb((byte)(dim * 255), 0, 0, 0)), null, new Rect(0, 0, image.PixelWidth, image.PixelHeight));
                }
                var dimmed = new RenderTargetBitmap(image.PixelWidth, image.PixelHeight, 96, 96, PixelFormats.Pbgra32);
                dimmed.Render(sharp);
                dimmed.Freeze();
                scene = dimmed;
            }
            return (scene, frosted, original);
        }
        catch (Exception error) when (error is IOException or NotSupportedException or UriFormatException or InvalidOperationException or ArgumentException or System.Runtime.InteropServices.COMException or FileFormatException)
        {
            Background.AppLog.Warn("Couldn't open the wallpaper picture", error);
            return null;
        }
    }

    /// <summary>The picture's width in pixels and its EXIF turn (1 when it has none).</summary>
    private static (int Width, int Orientation) ReadSizeAndOrientation(string path)
    {
        var frame = BitmapFrame.Create(new Uri(path), BitmapCreateOptions.DelayCreation, BitmapCacheOption.None);
        var orientation = 1;
        try
        {
            if (frame.Metadata is BitmapMetadata metadata && metadata.ContainsQuery("System.Photo.Orientation") &&
                metadata.GetQuery("System.Photo.Orientation") is ushort value) orientation = value;
        }
        catch (Exception error) when (error is NotSupportedException or InvalidOperationException or System.Runtime.InteropServices.COMException) { }
        return (frame.PixelWidth, orientation);
    }

    private static double AverageLight(BitmapSource image)
    {
        var converted = new FormatConvertedBitmap(image, PixelFormats.Bgra32, null, 0);
        int stride = converted.PixelWidth * 4;
        var pixels = new byte[stride * converted.PixelHeight];
        converted.CopyPixels(pixels, stride, 0);
        double total = 0;
        for (var i = 0; i < pixels.Length; i += 4) total += (0.0722 * pixels[i] + 0.7152 * pixels[i + 1] + 0.2126 * pixels[i + 2]) / 255;
        return total / Math.Max(1, pixels.Length / 4);
    }
    private static readonly List<WeakReference<Border>> Panels = [];
    private static readonly HashSet<Window> Watched = [];

    /// <summary>Loads an image from this app's own resources (named by assembly, so it works from any host).</summary>
    private static BitmapSource? Load(string name)
    {
        try
        {
            var image = new BitmapImage();
            image.BeginInit();
            image.UriSource = new Uri($"pack://application:,,,/FastShare.Windows;component/Assets/{name}");
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (Exception error) when (error is IOException or NotSupportedException or UriFormatException or InvalidOperationException)
        {
            Background.AppLog.Warn($"Couldn't load {name}; using a plain background", error);
            return null;
        }
    }

    /// <summary>The dusk scene, filling (and centred in) whatever it is the background of.</summary>
    public static Brush SceneBrush()
    {
        if (Scene is null) return new SolidColorBrush(Color.FromRgb(0x1A, 0x16, 0x26));
        var brush = new ImageBrush(Scene) { Stretch = Stretch.UniformToFill, AlignmentX = AlignmentX.Center, AlignmentY = AlignmentY.Center };
        brush.Freeze();
        return brush;
    }

    public static readonly DependencyProperty GlassProperty = DependencyProperty.RegisterAttached(
        "Glass", typeof(bool), typeof(Frost), new PropertyMetadata(false, OnGlassChanged));

    public static bool GetGlass(DependencyObject element) => (bool)element.GetValue(GlassProperty);
    public static void SetGlass(DependencyObject element, bool value) => element.SetValue(GlassProperty, value);

    private static void OnGlassChanged(DependencyObject element, DependencyPropertyChangedEventArgs change)
    {
        if (element is not Border border || change.NewValue is not true) return;
        if (Frosted is null) { border.Background = new SolidColorBrush(Color.FromArgb(0x33, 0xFF, 0xFF, 0xFF)); return; }
        border.Background = new ImageBrush(Frosted) { ViewportUnits = BrushMappingMode.Absolute, Stretch = Stretch.Fill };
        lock (Panels) Panels.Add(new WeakReference<Border>(border));
        border.Loaded += (_, _) =>
        {
            if (Window.GetWindow(border) is not { } window || !Watched.Add(window)) return;
            window.LayoutUpdated += (_, _) => Align(window);
            window.Closed += (_, _) => Watched.Remove(window);
            Align(window);
        };
    }

    /// <summary>Lines every glass panel's frosted copy up with the scene behind it.</summary>
    private static void Align(Window window)
    {
        if (Scene is null || window.Content is not FrameworkElement root || root.ActualWidth <= 0) return;
        // Where the scene sits: UniformToFill, centred (the same as SceneBrush on the root).
        var scale = Math.Max(root.ActualWidth / Scene.PixelWidth, root.ActualHeight / Scene.PixelHeight);
        var width = Scene.PixelWidth * scale;
        var height = Scene.PixelHeight * scale;
        var left = (root.ActualWidth - width) / 2;
        var top = (root.ActualHeight - height) / 2;
        lock (Panels)
        {
            for (var i = Panels.Count - 1; i >= 0; i--)
            {
                if (!Panels[i].TryGetTarget(out var panel)) { Panels.RemoveAt(i); continue; }
                if (!panel.IsVisible || panel.Background is not ImageBrush brush || Window.GetWindow(panel) != window) continue;
                Point at;
                try { at = panel.TransformToAncestor(root).Transform(new Point(0, 0)); }
                catch (InvalidOperationException) { continue; }
                var viewport = new Rect(left - at.X, top - at.Y, width, height);
                if (brush.Viewport != viewport) brush.Viewport = viewport;
            }
        }
    }
}
