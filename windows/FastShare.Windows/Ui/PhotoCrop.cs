namespace FastShare.Windows.Ui;

/// <summary>Which part of a picture the circle shows: a square [Side] wide with its top-left corner at ([Left], [Top]), in picture pixels.</summary>
public readonly record struct CropRegion(double Left, double Top, double Side);

/// <summary>
/// The maths behind the circle crop. The picture is first scaled so it just covers a square window of [window] pixels,
/// then zoomed by [zoom] (1 = just covers) and moved by ([moveX], [moveY]) pixels from the middle. Same rules as the phone.
/// </summary>
public static class PhotoCrop
{
    public const double MaxZoom = 6;

    /// <summary>How far the picture may move in each direction before the window would show empty space.</summary>
    public static (double X, double Y) MaxMove(int width, int height, double window, double zoom)
    {
        var scale = window / Math.Min(width, height) * zoom;
        return (Math.Max(0, (width * scale - window) / 2), Math.Max(0, (height * scale - window) / 2));
    }

    public static (double X, double Y) ClampMove(int width, int height, double window, double zoom, double moveX, double moveY)
    {
        var (limitX, limitY) = MaxMove(width, height, window, zoom);
        return (Math.Clamp(moveX, -limitX, limitX), Math.Clamp(moveY, -limitY, limitY));
    }

    /// <summary>The square of the picture that ends up in the window, in picture pixels.</summary>
    public static CropRegion Region(int width, int height, double window, double zoom, double moveX, double moveY)
    {
        var scale = window / Math.Min(width, height) * zoom;
        var side = window / scale;
        var centerX = width / 2.0 - moveX / scale;
        var centerY = height / 2.0 - moveY / scale;
        return new CropRegion(centerX - side / 2, centerY - side / 2, side);
    }
}
