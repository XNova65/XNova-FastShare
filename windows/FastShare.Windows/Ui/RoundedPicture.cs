using System.Windows;
using System.Windows.Media;

namespace FastShare.Windows.Ui;

/// <summary>
/// The one way the PC draws a file's picture in a rounded box: the saved card, the "Received" picture on the Send page,
/// the file lists, History and the Accept prompt all use it, so a fix here reaches every one of them.
/// A real picture fills the box edge to edge, cut to the box's rounded shape, and runs under the middle of the frame so
/// no gap or ring shows between them. A type icon (or an app's icon) is shown whole in the middle instead of being
/// cropped. A video's picture gets the phone's play mark (RealPreview.kt: a dark circle 38% of the box, a white
/// triangle) once the box is big enough to show it. Drawn in one pass, snapped to whole device pixels.
/// </summary>
public sealed class RoundedPicture : FrameworkElement
{
    public static readonly DependencyProperty SourceProperty = Register(nameof(Source), typeof(ImageSource), null);
    public static readonly DependencyProperty FileNameProperty = Register(nameof(FileName), typeof(string), null);
    public static readonly DependencyProperty CornerRadiusProperty = Register(nameof(CornerRadius), typeof(double), 11.0);
    public static readonly DependencyProperty FillProperty = Register(nameof(Fill), typeof(Brush), null);
    public static readonly DependencyProperty FrameBrushProperty = Register(nameof(FrameBrush), typeof(Brush), null);
    public static readonly DependencyProperty FrameThicknessProperty = Register(nameof(FrameThickness), typeof(double), 0.0);
    public static readonly DependencyProperty IconScaleProperty = Register(nameof(IconScale), typeof(double), 1.0);
    public static readonly DependencyProperty ShowsPlayMarkProperty = Register(nameof(ShowsPlayMark), typeof(bool), true);
    public static readonly DependencyProperty WholeProperty = Register(nameof(Whole), typeof(bool), false);
    public static readonly DependencyProperty VideoProperty = Register(nameof(Video), typeof(bool), false);

    /// <summary>A video even when its name has no video extension (the sender said so): the play mark shows.</summary>
    public bool Video { get => (bool)GetValue(VideoProperty); set => SetValue(VideoProperty, value); }

    private static DependencyProperty Register(string name, Type type, object? value) =>
        DependencyProperty.Register(name, type, typeof(RoundedPicture), new FrameworkPropertyMetadata(value, FrameworkPropertyMetadataOptions.AffectsRender));

    /// <summary>The picture, or an icon from <see cref="FileIcons"/>; null shows only the box.</summary>
    public ImageSource? Source { get => (ImageSource?)GetValue(SourceProperty); set => SetValue(SourceProperty, value); }

    /// <summary>The file's name, so a video's picture gets the play mark.</summary>
    public string? FileName { get => (string?)GetValue(FileNameProperty); set => SetValue(FileNameProperty, value); }

    public double CornerRadius { get => (double)GetValue(CornerRadiusProperty); set => SetValue(CornerRadiusProperty, value); }

    /// <summary>The box behind the picture.</summary>
    public Brush? Fill { get => (Brush?)GetValue(FillProperty); set => SetValue(FillProperty, value); }

    public Brush? FrameBrush { get => (Brush?)GetValue(FrameBrushProperty); set => SetValue(FrameBrushProperty, value); }

    public double FrameThickness { get => (double)GetValue(FrameThicknessProperty); set => SetValue(FrameThicknessProperty, value); }

    /// <summary>How much of the box an icon takes (1 = all of it); pictures always fill it.</summary>
    public double IconScale { get => (double)GetValue(IconScaleProperty); set => SetValue(IconScaleProperty, value); }

    public bool ShowsPlayMark { get => (bool)GetValue(ShowsPlayMarkProperty); set => SetValue(ShowsPlayMarkProperty, value); }

    /// <summary>Shows the whole picture with its own corners rounded, instead of filling the box (big previews).</summary>
    public bool Whole { get => (bool)GetValue(WholeProperty); set => SetValue(WholeProperty, value); }

    private static readonly Geometry Triangle = Frozen(Geometry.Parse("M0,0 L1,0.5 L0,1 Z"));
    private static readonly Brush MarkBack = Frozen(new SolidColorBrush(Color.FromArgb(0x99, 0, 0, 0)));

    public RoundedPicture()
    {
        SnapsToDevicePixels = true;
        UseLayoutRounding = true;
        RenderOptions.SetBitmapScalingMode(this, BitmapScalingMode.HighQuality);
    }

    /// <summary>True when [image] is an icon to show whole rather than a picture to fill the box with.</summary>
    public static bool IsIcon(ImageSource image) => FileIcons.IsTypeIcon(image);

    /// <summary>True when [name] is a video, by the same list the file-type icons use.</summary>
    public static bool IsVideo(string? name) => name is { Length: > 0 } && FileIcons.StyleOf(name, folder: false) == "video";

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth, h = ActualHeight;
        if (w <= 0 || h <= 0) return;
        var box = new Rect(0, 0, w, h);
        var radius = Math.Min(CornerRadius, Math.Min(w, h) / 2);
        var frame = FrameBrush is null ? 0 : Math.Max(0, FrameThickness);
        if (Fill is { } fill) dc.DrawRoundedRectangle(fill, null, box, radius, radius);
        if (Source is { } source)
        {
            if (IsIcon(source))
            {
                // Whole, in the middle, never cropped.
                var side = Math.Min(w, h) * IconScale;
                var scale = Math.Min(side / Math.Max(1, source.Width), side / Math.Max(1, source.Height));
                double iw = source.Width * scale, ih = source.Height * scale;
                dc.DrawImage(source, new Rect((w - iw) / 2, (h - ih) / 2, iw, ih));
            }
            else if (Whole)
            {
                // The whole picture, as large as fits, with its own corners rounded (a big preview, nothing cropped).
                var scale = Math.Min(w / Math.Max(1, source.Width), h / Math.Max(1, source.Height));
                double iw = source.Width * scale, ih = source.Height * scale;
                var picture = new Rect((w - iw) / 2, (h - ih) / 2, iw, ih);
                var r = Math.Min(radius, Math.Min(iw, ih) / 2);
                dc.PushClip(new RectangleGeometry(picture, r, r));
                dc.DrawImage(source, picture);
                dc.Pop();
                if (ShowsPlayMark && (Video || IsVideo(FileName)) && Math.Min(iw, ih) >= 40) DrawPlayMark(dc, w, h, Math.Min(iw, ih));
            }
            else
            {
                // Fills the box, cut to its rounded shape, reaching under the middle of the frame.
                var inset = frame / 2;
                var inner = new Rect(inset, inset, Math.Max(0, w - frame), Math.Max(0, h - frame));
                var innerRadius = Math.Max(0, radius - inset);
                dc.PushClip(new RectangleGeometry(inner, innerRadius, innerRadius));
                var scale = Math.Max(inner.Width / Math.Max(1, source.Width), inner.Height / Math.Max(1, source.Height));
                double iw = source.Width * scale, ih = source.Height * scale;
                dc.DrawImage(source, new Rect(inner.X + (inner.Width - iw) / 2, inner.Y + (inner.Height - ih) / 2, iw, ih));
                dc.Pop();
                if (ShowsPlayMark && (Video || IsVideo(FileName)) && Math.Min(w, h) >= 40) DrawPlayMark(dc, w, h, Math.Min(w, h));
            }
        }
        if (frame > 0)
        {
            // The pen runs on the frame's middle line, so the frame lies exactly inside the box.
            var line = new Rect(frame / 2, frame / 2, Math.Max(0, w - frame), Math.Max(0, h - frame));
            var lineRadius = Math.Max(0, radius - frame / 2);
            dc.DrawRoundedRectangle(null, new Pen(FrameBrush, frame), line, lineRadius, lineRadius);
        }
    }

    /// <summary>The phone's play mark: a dark circle 38% of the box, a white triangle 38% of the circle, nudged right.</summary>
    private static void DrawPlayMark(DrawingContext dc, double w, double h, double side)
    {
        var d = side * 0.38;
        var centre = new Point(w / 2, h / 2);
        dc.DrawEllipse(MarkBack, null, centre, d / 2, d / 2);
        var t = d * 0.38;
        dc.PushTransform(new MatrixTransform(t, 0, 0, t, centre.X - t / 2 + d * 0.04, centre.Y - t / 2));
        dc.DrawGeometry(Brushes.White, null, Triangle);
        dc.Pop();
    }

    private static T Frozen<T>(T item) where T : Freezable
    {
        item.Freeze();
        return item;
    }
}
