using System.IO;
using System.Runtime.InteropServices;
using System.Windows.Media.Imaging;
using FastShare.Protocol;

namespace FastShare.Windows.Ui;

/// <summary>
/// Turns an offer's checked previews into pictures for the prompt. Call off the UI thread; the results are frozen. The size is
/// read first and anything over 256 x 256 is never decoded; a preview that won't decode is just not shown.
/// </summary>
internal static class OfferPictures
{
    public static BitmapSource? Decode(OfferPreview preview)
    {
        try
        {
            using (var header = new MemoryStream(preview.Jpeg, writable: false))
            {
                var frame = new JpegBitmapDecoder(header, BitmapCreateOptions.IgnoreColorProfile, BitmapCacheOption.None).Frames[0];
                if (frame.PixelWidth is < 1 or > OfferPreviews.MaxSide || frame.PixelHeight is < 1 or > OfferPreviews.MaxSide) return null;
            }
            var image = new BitmapImage();
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.CreateOptions = BitmapCreateOptions.IgnoreColorProfile;
            image.StreamSource = new MemoryStream(preview.Jpeg, writable: false);
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (Exception error) when (error is NotSupportedException or FileFormatException or IOException or ArgumentException
                                          or InvalidOperationException or COMException or OverflowException)
        {
            return null;
        }
    }

    /// <summary>File name to picture, for the previews that decode.</summary>
    public static IReadOnlyDictionary<string, BitmapSource> DecodeAll(IReadOnlyList<OfferPreview>? previews)
    {
        var pictures = new Dictionary<string, BitmapSource>(StringComparer.Ordinal);
        foreach (var preview in previews ?? [])
            if (Decode(preview) is { } picture) pictures.TryAdd(preview.Name, picture);
        return pictures;
    }
}
