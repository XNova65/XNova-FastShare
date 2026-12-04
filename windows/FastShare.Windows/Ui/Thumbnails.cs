using System.Collections.Concurrent;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastShare.Windows.Ui;

/// <summary>
/// Real previews of any file, the same ones File Explorer shows: a photo, a video frame, a PDF's first page,
/// an app's icon. Made by Windows' shell on one background thread and kept in memory, so lists stay smooth.
/// </summary>
public static class Thumbnails
{
    private static readonly BlockingCollection<Action> Work = [];
    private static readonly ConcurrentDictionary<string, Task<ImageSource?>> Cache = new(StringComparer.OrdinalIgnoreCase);

    static Thumbnails()
    {
        // Shell thumbnail makers want a single-threaded apartment.
        var thread = new Thread(() => { foreach (var job in Work.GetConsumingEnumerable()) job(); }) { IsBackground = true, Name = "Thumbnails" };
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
    }

    /// <summary>A preview of [path] about [size] pixels across, or null when Windows has nothing for it.</summary>
    public static Task<ImageSource?> GetAsync(string path, int size) => Cache.GetOrAdd($"{size}|{path}", _ =>
    {
        var done = new TaskCompletionSource<ImageSource?>(TaskCreationOptions.RunContinuationsAsynchronously);
        Work.Add(() =>
        {
            try { done.SetResult(Make(path, size)); }
            catch (Exception error) when (error is COMException or IOException or ArgumentException or UnauthorizedAccessException or InvalidCastException) { done.SetResult(null); }
        });
        return done.Task;
    });

    private static ImageSource? Make(string path, int size)
    {
        // Gone (moved or deleted): a badge for its type, so the row still says what it was.
        if (!File.Exists(path) && !Directory.Exists(path)) return Badge(path, size);
        var iid = typeof(IShellItemImageFactory).GUID;
        SHCreateItemFromParsingName(path, IntPtr.Zero, ref iid, out var factory);
        try
        {
            // The real content first; only when there's none, the file type's icon.
            var hr = factory.GetImage(new NativeSize(size, size), ThumbnailOnly | BiggerSizeOk, out var bitmap);
            // PDFs often have no thumbnail maker (a browser opens them): draw the first page ourselves.
            if (hr != 0 && path.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase) && PdfFirstPage(path, size) is { } page) return page;
            if (hr != 0 && TextExtensions.Contains(Path.GetExtension(path)) && TextPage(path, size) is { } text) return text;
            // An Android app shows its own icon, as on the phone; FastShare's file-type icon only when it has none.
            if (hr != 0 && path.EndsWith(".apk", StringComparison.OrdinalIgnoreCase) && ApkIcon.Read(path) is { } appIcon) return FileIcons.MarkIcon(appIcon);
            // No real preview: a program keeps its own icon, anything else gets a clear type badge. Windows' stand-in
            // for an unknown type is a blank white page, which glares on the dark glass and says nothing.
            if (hr != 0 && !KeepsShellIcon(path)) return Badge(path, size);
            var icon = hr != 0;
            if (icon) hr = factory.GetImage(new NativeSize(size, size), BiggerSizeOk, out bitmap);
            if (hr != 0 || bitmap == IntPtr.Zero) return Badge(path, size);
            try { return ToImage(bitmap) is { } image ? (icon ? FileIcons.MarkIcon(image) : TrimClearEdges(image)) : null; }
            finally { DeleteObject(bitmap); }
        }
        finally { Marshal.ReleaseComObject(factory); }
    }

    /// <summary>
    /// The file's real preview as a JPEG about [size] pixels across, or null when Windows has none (the phone draws its own
    /// badge for those). Kept under 700 KB so it fits in one message.
    /// </summary>
    public static Task<byte[]?> JpegAsync(string path, int size, int quality = 82)
    {
        var done = new TaskCompletionSource<byte[]?>(TaskCreationOptions.RunContinuationsAsynchronously);
        Work.Add(() =>
        {
            try { done.SetResult(EncodeReal(path, Math.Clamp(size, 32, 1280), quality)); }
            catch (Exception error) when (error is COMException or IOException or ArgumentException or UnauthorizedAccessException or InvalidCastException or NotSupportedException)
            { done.SetResult(null); }
        });
        return done.Task;
    }

    /// <summary>
    /// A small JPEG of a photo or video for an offer's preview: at most <paramref name="side"/> pixels on its longest side and
    /// <paramref name="maxBytes"/> long, or null when Windows has no picture for it or it won't fit.
    /// </summary>
    public static Task<byte[]?> OfferPreviewAsync(string path, int side, int maxBytes)
    {
        var done = new TaskCompletionSource<byte[]?>(TaskCreationOptions.RunContinuationsAsynchronously);
        Work.Add(() =>
        {
            try { done.SetResult(EncodeSmall(path, side, maxBytes)); }
            catch (Exception error) when (error is COMException or IOException or ArgumentException or UnauthorizedAccessException or InvalidCastException or NotSupportedException or InvalidOperationException)
            { done.SetResult(null); }
        });
        return done.Task;
    }

    private static byte[]? EncodeSmall(string path, int side, int maxBytes)
    {
        if (!File.Exists(path)) return null;
        var iid = typeof(IShellItemImageFactory).GUID;
        SHCreateItemFromParsingName(path, IntPtr.Zero, ref iid, out var factory);
        try
        {
            var hr = factory.GetImage(new NativeSize(side, side), ThumbnailOnly | BiggerSizeOk, out var bitmap);
            if (hr != 0 || bitmap == IntPtr.Zero) return null;
            ImageSource? image;
            try { image = ToImage(bitmap); }
            finally { DeleteObject(bitmap); }
            if (image is not BitmapSource source || source.PixelWidth < 1 || source.PixelHeight < 1) return null;
            // Windows may hand back a bigger picture than asked for: scaled down so the longest side fits.
            // A pixel to spare, so rounding never lands one over.
            var longest = Math.Max(source.PixelWidth, source.PixelHeight);
            var scale = longest <= side ? 1.0 : (side - 1.0) / longest;
            BitmapSource small = scale < 1 ? new TransformedBitmap(source, new ScaleTransform(scale, scale)) : source;
            foreach (var quality in new[] { 70, 55, 40 })
            {
                var encoder = new JpegBitmapEncoder { QualityLevel = quality };
                encoder.Frames.Add(BitmapFrame.Create(small));
                using var stream = new MemoryStream();
                encoder.Save(stream);
                if (stream.Length <= maxBytes) return stream.ToArray();
            }
            return null;
        }
        finally { Marshal.ReleaseComObject(factory); }
    }

    private static byte[]? EncodeReal(string path, int size, int quality)
    {
        if (!File.Exists(path)) return null;
        var iid = typeof(IShellItemImageFactory).GUID;
        SHCreateItemFromParsingName(path, IntPtr.Zero, ref iid, out var factory);
        try
        {
            ImageSource? image = null;
            var hr = factory.GetImage(new NativeSize(size, size), ThumbnailOnly | BiggerSizeOk, out var bitmap);
            if (hr == 0 && bitmap != IntPtr.Zero)
            {
                try { image = ToImage(bitmap); }
                finally { DeleteObject(bitmap); }
            }
            if (image is null && path.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase)) image = PdfFirstPage(path, size);
            if (image is not BitmapSource source) return null;
            for (var q = quality; q >= 40; q -= 14)
            {
                var encoder = new JpegBitmapEncoder { QualityLevel = q };
                encoder.Frames.Add(BitmapFrame.Create(source));
                using var stream = new MemoryStream();
                encoder.Save(stream);
                if (stream.Length <= 700 * 1024) return stream.ToArray();
            }
            return null;
        }
        finally { Marshal.ReleaseComObject(factory); }
    }

    private static bool KeepsShellIcon(string path) =>
        Path.GetExtension(path).ToLowerInvariant() is ".exe" or ".lnk" or ".msi" or ".ico" or ".url";

    /// <summary>
    /// The file-type icon (FileIcons): a gradient tile with a symbol and the extension. The same set the phone uses, so a
    /// file looks the same on both. Drawn at [size] pixels and kept sharp at any display scale.
    /// </summary>
    internal static ImageSource Badge(string path, int size) => FileIcons.Draw(path, size);

    private static ImageSource? TypeIcon(string path)
    {
        if (string.IsNullOrEmpty(Path.GetExtension(path))) return null;
        var info = new FileInfoNative();
        // Large icon, looked up by extension only: the file doesn't have to exist.
        if (SHGetFileInfo(path, 0x80, ref info, (uint)Marshal.SizeOf<FileInfoNative>(), 0x100 | 0x0 | 0x10) == IntPtr.Zero || info.Icon == IntPtr.Zero) return null;
        try
        {
            var image = System.Windows.Interop.Imaging.CreateBitmapSourceFromHIcon(info.Icon, Int32Rect.Empty, BitmapSizeOptions.FromEmptyOptions());
            image.Freeze();
            return image;
        }
        finally { DestroyIcon(info.Icon); }
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct FileInfoNative
    {
        public IntPtr Icon;
        public int IconIndex;
        public uint Attributes;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 260)] public string DisplayName;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 80)] public string TypeName;
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    private static extern IntPtr SHGetFileInfo(string path, uint attributes, ref FileInfoNative info, uint size, uint flags);

    [DllImport("user32.dll")]
    private static extern bool DestroyIcon(IntPtr icon);

    private static readonly HashSet<string> TextExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".txt", ".md", ".csv", ".log", ".json", ".xml", ".yaml", ".yml", ".ini", ".cfg", ".html", ".css",
        ".js", ".ts", ".py", ".cs", ".kt", ".java", ".c", ".cpp", ".h", ".go", ".rs", ".sh", ".ps1", ".sql",
    };

    /// <summary>A text file's first lines on a white page, like a sheet of paper.</summary>
    private static ImageSource? TextPage(string path, int size)
    {
        string text;
        try
        {
            using var reader = new StreamReader(path, detectEncodingFromByteOrderMarks: true);
            var buffer = new char[2048];
            text = new string(buffer, 0, reader.ReadBlock(buffer, 0, buffer.Length));
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
        if (text.Contains('\0')) return null; // not really text
        var lines = text.Replace("\r", "").Split('\n').Take(22).Select(line => line.Length > 60 ? line[..60] : line);
        int width = size, height = (int)(size * 1.3);
        var visual = new DrawingVisual();
        using (var context = visual.RenderOpen())
        {
            context.DrawRectangle(Brushes.White, null, new Rect(0, 0, width, height));
            var body = new FormattedText(string.Join("\n", lines), System.Globalization.CultureInfo.CurrentCulture, FlowDirection.LeftToRight,
                new Typeface("Consolas"), size / 22.0, new SolidColorBrush(Color.FromRgb(0x33, 0x36, 0x3D)), 1.0)
            { MaxTextWidth = width - size / 6.0, MaxTextHeight = height - size / 6.0, Trimming = TextTrimming.CharacterEllipsis };
            context.DrawText(body, new Point(size / 12.0, size / 12.0));
        }
        var image = new RenderTargetBitmap(width, height, 96, 96, PixelFormats.Pbgra32);
        image.Render(visual);
        image.Freeze();
        return image;
    }

    /// <summary>The first page of a PDF, drawn by Windows' own PDF renderer, or null (locked or damaged files).</summary>
    private static ImageSource? PdfFirstPage(string path, int size)
    {
        try
        {
            var file = global::Windows.Storage.StorageFile.GetFileFromPathAsync(path).AsTask().GetAwaiter().GetResult();
            var document = global::Windows.Data.Pdf.PdfDocument.LoadFromFileAsync(file).AsTask().GetAwaiter().GetResult();
            if (document.PageCount == 0) return null;
            using var page = document.GetPage(0);
            using var rendered = new global::Windows.Storage.Streams.InMemoryRandomAccessStream();
            var options = new global::Windows.Data.Pdf.PdfPageRenderOptions
            {
                DestinationWidth = (uint)size,
                BackgroundColor = global::Windows.UI.Color.FromArgb(255, 255, 255, 255),
            };
            page.RenderToStreamAsync(rendered, options).AsTask().GetAwaiter().GetResult();
            var memory = new MemoryStream();
            using (var input = rendered.AsStreamForRead()) input.CopyTo(memory);
            memory.Position = 0;
            var image = new BitmapImage();
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.StreamSource = memory;
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (Exception error)
        {
            Background.AppLog.Warn($"Couldn't draw a preview of {Path.GetFileName(path)}", error);
            return null;
        }
    }

    /// <summary>
    /// Copies the shell's bitmap out as top-down 32-bit pixels. Asking GDI for a fixed row order is what makes it
    /// come out the right way up every time (the shell returns either order); transparency is kept.
    /// </summary>
    private static ImageSource? ToImage(IntPtr handle)
    {
        var bitmap = new NativeBitmap();
        if (GetObject(handle, Marshal.SizeOf<NativeBitmap>(), ref bitmap) == 0 || bitmap.Width <= 0 || bitmap.Height == 0) return null;
        int width = bitmap.Width, height = Math.Abs(bitmap.Height), stride = width * 4;
        var pixels = new byte[stride * height];
        var header = new BitmapHeader { Size = Marshal.SizeOf<BitmapHeader>(), Width = width, Height = -height, Planes = 1, BitCount = 32 };
        var screen = GetDC(IntPtr.Zero);
        try
        {
            if (GetDIBits(screen, handle, 0, (uint)height, pixels, ref header, 0) == 0) return null;
        }
        finally { ReleaseDC(IntPtr.Zero, screen); }
        // Pictures without transparency come back with alpha all zero: make them opaque.
        var anyAlpha = false;
        for (var i = 3; i < pixels.Length; i += 4) if (pixels[i] != 0) { anyAlpha = true; break; }
        if (!anyAlpha) for (var i = 3; i < pixels.Length; i += 4) pixels[i] = 255;
        var image = BitmapSource.Create(width, height, 96, 96, PixelFormats.Pbgra32, null, pixels, stride);
        image.Freeze();
        return image;
    }

    /// <summary>
    /// [image] without the see-through bars some thumbnail makers put round a picture to make it square (a video's
    /// frame especially), so it can fill a box edge to edge; anything else is returned as it is.
    /// </summary>
    internal static ImageSource? TrimClearEdges(ImageSource? image)
    {
        if (image is not BitmapSource source || source.PixelWidth < 2 || source.PixelHeight < 2) return image;
        BitmapSource bgra = source.Format == PixelFormats.Bgra32 || source.Format == PixelFormats.Pbgra32 ? source : new FormatConvertedBitmap(source, PixelFormats.Bgra32, null, 0);
        int width = bgra.PixelWidth, height = bgra.PixelHeight, stride = width * 4;
        var pixels = new byte[stride * height];
        bgra.CopyPixels(pixels, stride, 0);
        bool Clear(int x, int y) => pixels[y * stride + x * 4 + 3] < 8;
        bool RowClear(int y) { for (var x = 0; x < width; x++) if (!Clear(x, y)) return false; return true; }
        bool ColumnClear(int x) { for (var y = 0; y < height; y++) if (!Clear(x, y)) return false; return true; }
        int top = 0, bottom = height - 1, left = 0, right = width - 1;
        while (top < bottom && RowClear(top)) top++;
        while (bottom > top && RowClear(bottom)) bottom--;
        while (left < right && ColumnClear(left)) left++;
        while (right > left && ColumnClear(right)) right--;
        if (top == 0 && left == 0 && bottom == height - 1 && right == width - 1) return image;
        if (top >= bottom || left >= right) return image;
        var cropped = new CroppedBitmap(source, new Int32Rect(left, top, right - left + 1, bottom - top + 1));
        cropped.Freeze();
        return cropped;
    }

    private const int ThumbnailOnly = 0x8;
    private const int BiggerSizeOk = 0x1;

    [StructLayout(LayoutKind.Sequential)]
    private readonly struct NativeSize(int width, int height) { public readonly int Width = width, Height = height; }

    [StructLayout(LayoutKind.Sequential)]
    private struct NativeBitmap { public int Type, Width, Height, WidthBytes; public ushort Planes, BitsPixel; public IntPtr Bits; }

    [StructLayout(LayoutKind.Sequential)]
    private struct BitmapHeader { public int Size, Width, Height; public ushort Planes, BitCount; public int Compression, SizeImage, XPerMeter, YPerMeter, ColorsUsed, ColorsImportant; }


    [ComImport, Guid("bcc18b79-ba16-442f-80c4-8a59c30c463b"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IShellItemImageFactory
    {
        [PreserveSig] int GetImage(NativeSize size, int flags, out IntPtr bitmap);
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)]
    private static extern void SHCreateItemFromParsingName(string path, IntPtr context, ref Guid iid, [MarshalAs(UnmanagedType.Interface)] out IShellItemImageFactory item);

    [DllImport("gdi32.dll")] private static extern int GetObject(IntPtr handle, int size, ref NativeBitmap bitmap);
    [DllImport("gdi32.dll")] private static extern int GetDIBits(IntPtr dc, IntPtr bitmap, uint start, uint lines, byte[] bits, ref BitmapHeader header, uint usage);
    [DllImport("user32.dll")] private static extern IntPtr GetDC(IntPtr window);
    [DllImport("user32.dll")] private static extern int ReleaseDC(IntPtr window, IntPtr dc);
    [DllImport("gdi32.dll")] private static extern bool DeleteObject(IntPtr handle);
}
