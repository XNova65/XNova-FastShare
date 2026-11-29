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
            // No real preview: a program keeps its own icon, anything else gets a clear type badge. Windows' stand-in
            // for an unknown type is a blank white page, which glares on the dark glass and says nothing.
            if (hr != 0 && !KeepsShellIcon(path)) return Badge(path, size);
            if (hr != 0) hr = factory.GetImage(new NativeSize(size, size), BiggerSizeOk, out bitmap);
            if (hr != 0 || bitmap == IntPtr.Zero) return Badge(path, size);
            try { return ToImage(bitmap); }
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
    /// A rounded square tinted by the kind of file, with its type written on it (PDF, ZIP, BIN, DIR...). The same badges the
    /// phone uses, so a file looks the same on both. Drawn at [size] pixels and kept sharp at any display scale.
    /// </summary>
    internal static ImageSource Badge(string path, int size)
    {
        var folder = Directory.Exists(path);
        var extension = folder ? "" : Path.GetExtension(path).TrimStart('.').ToUpperInvariant();
        var label = folder ? "DIR" : extension.Length == 0 ? "FILE" : extension.Length > 4 ? extension[..4] : extension;
        var tint = BadgeColor(folder ? "dir" : extension.ToLowerInvariant());
        var visual = new DrawingVisual();
        using (var context = visual.RenderOpen())
        {
            var rect = new Rect(size * 0.04, size * 0.04, size * 0.92, size * 0.92);
            var fill = new SolidColorBrush(Color.FromArgb(0x30, tint.R, tint.G, tint.B));
            var edge = new Pen(new SolidColorBrush(Color.FromArgb(0x99, tint.R, tint.G, tint.B)), Math.Max(1, size * 0.03));
            context.DrawRoundedRectangle(fill, edge, rect, size * 0.22, size * 0.22);
            var text = new FormattedText(label, System.Globalization.CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                new Typeface(new FontFamily("Segoe UI"), FontStyles.Normal, FontWeights.Bold, FontStretches.Normal),
                size * (label.Length > 3 ? 0.24 : 0.28), new SolidColorBrush(tint), 1.0);
            context.DrawText(text, new Point((size - text.Width) / 2, (size - text.Height) / 2));
        }
        var bitmap = new RenderTargetBitmap(size, size, 96, 96, PixelFormats.Pbgra32);
        bitmap.Render(visual);
        bitmap.Freeze();
        return bitmap;
    }

    private static Color BadgeColor(string extension) => extension switch
    {
        "dir" => Color.FromRgb(0x9F, 0xB3, 0xD9),
        "pdf" => Color.FromRgb(0xFF, 0x7A, 0x7A),
        "xls" or "xlsx" or "csv" => Color.FromRgb(0x4A, 0xDE, 0x80),
        "doc" or "docx" or "txt" or "md" or "rtf" => Color.FromRgb(0x7B, 0x8C, 0xFF),
        "mp4" or "mkv" or "mov" or "avi" or "webm" => Color.FromRgb(0x7B, 0x8C, 0xFF),
        "mp3" or "m4a" or "wav" or "flac" or "ogg" => Color.FromRgb(0xC7, 0x92, 0xEA),
        "jpg" or "jpeg" or "png" or "heic" or "webp" or "gif" or "bmp" => Color.FromRgb(0xFF, 0x9A, 0x62),
        "zip" or "rar" or "7z" or "tar" or "gz" => Color.FromRgb(0xFF, 0xD1, 0x66),
        "apk" => Color.FromRgb(0x4F, 0xD1, 0xC5),
        "bin" or "dat" or "iso" => Color.FromRgb(0xB0, 0xB8, 0xCC),
        _ => Color.FromRgb(0x9F, 0xB3, 0xD9),
    };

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
