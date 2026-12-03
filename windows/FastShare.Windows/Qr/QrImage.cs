using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastShare.Windows.Qr;

/// <summary>Draws a QR symbol as a black-on-white bitmap with the standard 4-module quiet zone.</summary>
public static class QrImage
{
    public const int QuietZone = 4;

    /// <summary>One byte per pixel, 0 = black, 255 = white, rows of width = (size + 8) * pixelsPerModule.</summary>
    public static byte[] Pixels(QrCode code, int pixelsPerModule, out int width)
    {
        var modules = code.Size + 2 * QuietZone;
        width = modules * pixelsPerModule;
        var pixels = new byte[width * width];
        Array.Fill(pixels, (byte)255);
        for (var y = 0; y < code.Size; y++)
            for (var x = 0; x < code.Size; x++)
            {
                if (!code.Modules[y, x]) continue;
                var top = (y + QuietZone) * pixelsPerModule;
                var left = (x + QuietZone) * pixelsPerModule;
                for (var py = 0; py < pixelsPerModule; py++)
                    Array.Fill(pixels, (byte)0, (top + py) * width + left, pixelsPerModule);
            }
        return pixels;
    }

    public static BitmapSource Render(string text, QrLevel level = QrLevel.M, int pixelsPerModule = 8)
    {
        var pixels = Pixels(QrEncoder.Encode(text, level), pixelsPerModule, out var width);
        var bitmap = BitmapSource.Create(width, width, 96, 96, PixelFormats.Gray8, null, pixels, width);
        bitmap.Freeze();
        return bitmap;
    }
}
