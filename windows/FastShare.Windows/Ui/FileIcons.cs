using System.Globalization;
using System.IO;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastShare.Windows.Ui;

/// <summary>
/// FastShare's file-type icons, the same set the phone draws (Penpot: "File type icons", board 28, "real file look, modern"):
/// a soft white page with a shadow, its corner folded in the type's colour, a glossy colour badge with a white symbol, and
/// the extension. Folders are a glossy yellow folder. Small (list) sizes show the page and badge only.
/// The same list is in app/src/main/java/com/fastshare/android/FileIcons.kt; keep the two in step.
/// </summary>
internal static class FileIcons
{
    private sealed record Style(Color Light, Color Dark, string Symbol);

    private static Color Hex(uint rgb) => Color.FromRgb((byte)(rgb >> 16), (byte)(rgb >> 8), (byte)rgb);

    private static readonly Dictionary<string, Style> Styles = new()
    {
        ["app"] = new(Hex(0x6BF2A8), Hex(0x13A150), "M5 15a7 7 0 0 1 14 0z M8 8.5L6.5 6 M16 8.5L17.5 6 M9.5 12h.01 M14.5 12h.01"),
        ["archive"] = new(Hex(0xFFD45E), Hex(0xE07F00), "M12 3v2 M12 7v2 M12 11v2 M10 15h4v4h-4z"),
        ["pdf"] = new(Hex(0xFF7E7E), Hex(0xD11F2B), "M7 7h10 M7 11h10 M7 15h6"),
        ["word"] = new(Hex(0x73A9FF), Hex(0x1F4FBF), "M4 6l3 12 5-9 5 9 3-12"),
        ["sheet"] = new(Hex(0x5BE38D), Hex(0x15803D), "M5 5h14v14H5z M5 10h14 M5 14.5h14 M10 5v14"),
        ["slides"] = new(Hex(0xFFA673), Hex(0xD9461C), "M3 5h18v10H3z M12 15v4 M8 20h8 M8 12v-2 M12 12V8 M16 12V9"),
        ["music"] = new(Hex(0xFF8FDA), Hex(0xB026C9), "M9 18V6l11-2v12 M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0z M20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"),
        ["video"] = new(Hex(0xB09BFF), Hex(0x5B3FD1), "M8 5l11 7-11 7z"),
        ["photo"] = new(Hex(0x6ADBFF), Hex(0x0284C7), "M3 5h18v14H3z M3 16l5-5 4 4 2-2 7 7 M16.5 9a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0z"),
        ["code"] = new(Hex(0x6CEBD7), Hex(0x0F766E), "M9 7l-6 5 6 5 M15 7l6 5-6 5 M13.5 4l-3 16"),
        ["text"] = new(Hex(0xC9D3E3), Hex(0x5E6E88), "M5 6h14 M5 10h14 M5 14h14 M5 18h9"),
        ["program"] = new(Hex(0x9CC8FF), Hex(0x1D4ED8), "M3 5h18v14H3z M3 9h18 M7 13l2.5 2L7 17 M12 17h5"),
        ["folder"] = new(Hex(0xFFE07A), Hex(0xFFB72B), ""),
        ["font"] = new(Hex(0xDDB8FF), Hex(0x7C3AED), "M3 19L8 5l5 14 M4.8 14h6.4 M17.5 12a3 3 0 1 1 0 6 3 3 0 0 1 0-6z M20.5 11v8"),
        ["book"] = new(Hex(0xF7C28E), Hex(0x9A5B2E), "M4 5a2 2 0 0 1 2-2h13v15H6a2 2 0 0 0-2 2z M4 20a2 2 0 0 1 2-2h13v3H6a2 2 0 0 1-2-1z M9 7.5h6"),
        ["disc"] = new(Hex(0xE5EAF2), Hex(0x5E6B80), "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18z M12 9.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5z"),
        ["other"] = new(Hex(0xBCC7DB), Hex(0x596884), "M7 7h10 M7 11h10 M7 15h6"),
    };

    private static readonly Dictionary<string, string> ByExtension = new Dictionary<string, string>
    {
        ["app"] = "apk apks xapk aab",
        ["archive"] = "zip rar 7z tar gz tgz bz2 xz zst cab",
        ["pdf"] = "pdf",
        ["word"] = "doc docx odt rtf pages",
        ["sheet"] = "xls xlsx ods csv numbers",
        ["slides"] = "ppt pptx odp key",
        ["music"] = "mp3 m4a aac wav flac ogg opus wma amr mid midi",
        ["video"] = "mp4 mkv mov webm avi 3gp m4v wmv flv",
        ["photo"] = "jpg jpeg png webp heic heif gif bmp tif tiff svg raw dng psd ico",
        ["code"] = "js ts jsx tsx kt kts java py c cpp h hpp cs go rs html htm css scss sh bat ps1 json xml yml yaml toml sql swift dart php rb lua gradle",
        ["text"] = "txt md log ini cfg conf srt vtt",
        ["program"] = "exe msi msix appx dll appimage deb rpm jar",
        ["font"] = "ttf otf woff woff2",
        ["book"] = "epub mobi azw azw3 fb2 cbz cbr djvu",
        ["disc"] = "iso img dmg vhd vhdx bin dat",
    }.SelectMany(pair => pair.Value.Split(' ').Select(extension => (extension, style: pair.Key)))
     .ToDictionary(item => item.extension, item => item.style, StringComparer.OrdinalIgnoreCase);

    // Lists ask for 160 px and show about 44 px, where letters would be unreadable: the extension only on big previews.
    private const int LabelFrom = 256;

    private static readonly Color PageTop = Colors.White, PageBottom = Hex(0xEEF1F7), PageLine = Hex(0xD3D9E4);
    private static readonly Color FolderBackTop = Hex(0xF7B733), FolderBackBottom = Hex(0xE08E0B);

    private static readonly Dictionary<string, Geometry> Symbols = new();

    /// <summary>Which style a name gets ("app", "pdf", "other"...); a folder is "folder".</summary>
    public static string StyleOf(string name, bool folder)
    {
        if (folder) return "folder";
        var extension = Path.GetExtension(name).TrimStart('.');
        return ByExtension.TryGetValue(extension, out var style) ? style : "other";
    }

    /// <summary>The icon for [path] (a file or folder), [size] pixels square.</summary>
    public static ImageSource Draw(string path, int size)
    {
        var folder = Directory.Exists(path);
        var extension = folder ? "" : Path.GetExtension(path).TrimStart('.');
        var style = Styles[StyleOf(path, folder)];
        var label = folder || size < LabelFrom ? "" : extension.Length == 0 ? "FILE" : extension.ToUpperInvariant()[..Math.Min(4, extension.Length)];
        double s = size;
        var visual = new DrawingVisual();
        using (var dc = visual.RenderOpen())
        {
            dc.DrawEllipse(new SolidColorBrush(Color.FromArgb(0x38, 0, 0, 0)), null, new Point(s * 0.52, s * 0.93), s * 0.34, s * 0.035);
            if (style.Symbol.Length == 0) DrawFolder(dc, s, style);
            else DrawPage(dc, s, style, label);
        }
        var bitmap = new RenderTargetBitmap(size, size, 96, 96, PixelFormats.Pbgra32);
        bitmap.Render(visual);
        bitmap.Freeze();
        lock (Drawn) Drawn.AddOrUpdate(bitmap, Drawn);
        return bitmap;
    }

    // Every icon drawn here, so a picture box can tell a type icon (shown whole) from a real picture (shown filling it).
    private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<ImageSource, object> Drawn = new();

    /// <summary>True when [image] is one of these type icons (or an app's icon) rather than the file's own picture.</summary>
    public static bool IsTypeIcon(ImageSource image)
    {
        lock (Drawn) return Drawn.TryGetValue(image, out _);
    }

    /// <summary>Marks [image] as an icon to show whole (an app's or a program's own icon), not a picture to crop.</summary>
    public static ImageSource MarkIcon(ImageSource image)
    {
        lock (Drawn) Drawn.AddOrUpdate(image, Drawn);
        return image;
    }

    private static void DrawPage(DrawingContext dc, double s, Style style, string label)
    {
        var big = label.Length > 0;
        double x0 = s * 0.22, x1 = s * 0.88, y0 = s * 0.06, y1 = s * 0.90, fold = s * 0.24, r = s * 0.07;
        var page = Geometry.Parse(FormattableString.Invariant(
            $"M{x0 + r} {y0}H{x1 - fold}L{x1} {y0 + fold}V{y1 - r}Q{x1} {y1} {x1 - r} {y1}H{x0 + r}Q{x0} {y1} {x0} {y1 - r}V{y0 + r}Q{x0} {y0} {x0 + r} {y0}Z"));
        dc.DrawGeometry(new LinearGradientBrush(PageTop, PageBottom, 90), null, page);
        var corner = Geometry.Parse(FormattableString.Invariant(
            $"M{x1 - fold} {y0}V{y0 + fold - r}Q{x1 - fold} {y0 + fold} {x1 - fold + r} {y0 + fold}H{x1}Z"));
        dc.DrawGeometry(new LinearGradientBrush(style.Light, style.Dark, new Point(0, 0), new Point(1, 1)), null, corner);
        if (big)
            foreach (var y in new[] { 0.40, 0.50, 0.60 })
                dc.DrawRoundedRectangle(new SolidColorBrush(PageLine), null, new Rect(s * 0.58, s * y, s * 0.2, s * 0.035), s * 0.017, s * 0.017);

        double bx = s * 0.06, by = s * (big ? 0.42 : 0.44), b = s * (big ? 0.46 : 0.5), br = s * 0.12;
        var badge = new Rect(bx, by, b, b);
        dc.DrawRoundedRectangle(new LinearGradientBrush(style.Light, style.Dark, new Point(0, 0), new Point(1, 1)), null, badge, br, br);
        var shine = new LinearGradientBrush(Color.FromArgb(0x73, 0xFF, 0xFF, 0xFF), Color.FromArgb(0, 0xFF, 0xFF, 0xFF), new Point(0, 0), new Point(0, 0.55));
        dc.DrawRoundedRectangle(shine, null, badge, br, br);

        var symbol = Symbol(style.Symbol).Clone();
        var k = b * 0.62 / 24;
        var transform = new TransformGroup();
        transform.Children.Add(new ScaleTransform(k, k));
        transform.Children.Add(new TranslateTransform(bx + b * 0.19, by + b * 0.19));
        symbol.Transform = transform;
        dc.DrawGeometry(null, new Pen(Brushes.White, Math.Max(1.3, b * 0.075)) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round, LineJoin = PenLineJoin.Round }, symbol);

        if (big)
        {
            var text = new FormattedText(label, CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                new Typeface(new FontFamily("Segoe UI"), FontStyles.Normal, FontWeights.Bold, FontStretches.Normal),
                s * (label.Length <= 3 ? 0.12 : 0.10), new SolidColorBrush(style.Dark), 1.0);
            dc.DrawText(text, new Point(s * 0.72 - text.Width / 2, s * 0.80 - text.Height / 2));
        }
    }

    private static void DrawFolder(DrawingContext dc, double s, Style style)
    {
        var back = new LinearGradientBrush(FolderBackTop, FolderBackBottom, 90);
        dc.DrawRoundedRectangle(back, null, new Rect(s * 0.08, s * 0.18, s * 0.36, s * 0.2), s * 0.06, s * 0.06);
        dc.DrawRoundedRectangle(back, null, new Rect(s * 0.08, s * 0.26, s * 0.84, s * 0.6), s * 0.07, s * 0.07);
        dc.DrawRoundedRectangle(new LinearGradientBrush(style.Light, style.Dark, 90), null, new Rect(s * 0.08, s * 0.34, s * 0.84, s * 0.52), s * 0.07, s * 0.07);
        dc.DrawRoundedRectangle(new SolidColorBrush(Color.FromArgb(0x73, 0xFF, 0xFF, 0xFF)), null, new Rect(s * 0.08, s * 0.34, s * 0.84, s * 0.04), s * 0.02, s * 0.02);
    }

    private static Geometry Symbol(string data)
    {
        lock (Symbols)
        {
            if (!Symbols.TryGetValue(data, out var geometry))
            {
                geometry = Geometry.Parse(data);
                geometry.Freeze();
                Symbols[data] = geometry;
            }
            return geometry;
        }
    }
}
