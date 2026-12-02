using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FastShare.Protocol;

namespace FastShare.Windows.Networking;

public sealed record AvatarRequestMessage(string Type, string SessionId);

public sealed record AvatarResponseMessage(string Type, string SessionId, string? Tag = null, string? Data = null, string? Name = null);

/// <summary>
/// The photo shown in this PC's circle on other devices, and the photos of paired devices shown in theirs. A photo is
/// a small square, and only paired devices ever receive it: strangers on the same Wi-Fi see the plain device icon.
/// </summary>
public static class DeviceProfile
{
    private const int Size = 192;
    /// <summary>The most a received photo may weigh or measure: a paired device is trusted, but not without limits.</summary>
    public const int MaxBytes = 96 * 1024;
    private const int MaxSide = 512;

    private static string _root = Background.AppData.Root;

    /// <summary>Where photos are kept. Only tests change this.</summary>
    public static string Root { get => _root; set => _root = value; }

    public static event Action? Changed;

    private static string OwnPath => Path.Combine(Root, "profile.jpg");
    private static string PeerDirectory => Path.Combine(Root, "peer-avatars");

    private static bool IsFingerprint(string value) => value.Length == 64 && value.All(character => Uri.IsHexDigit(character) && !char.IsUpper(character));

    /// <summary>A short tag of the bytes: it changes when the photo does.</summary>
    public static string TagOf(byte[] bytes) => Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant()[..12];

    // ---- This PC's own photo

    public static bool HasOwn => File.Exists(OwnPath);

    public static byte[]? OwnBytes()
    {
        try { return File.Exists(OwnPath) ? File.ReadAllBytes(OwnPath) : null; }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
    }

    public static string? OwnTag() => OwnBytes() is { } bytes ? TagOf(bytes) : null;

    public static ImageSource? OwnImage() => Decode(OwnBytes());

    /// <summary>Makes [picturePath] this PC's photo: cropped to a square from the middle and shrunk. False if it can't be read.</summary>
    public static bool SetOwn(string picturePath)
    {
        try
        {
            var image = new BitmapImage();
            image.BeginInit();
            image.UriSource = new Uri(picturePath);
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.CreateOptions = BitmapCreateOptions.IgnoreImageCache;
            image.EndInit();
            image.Freeze();
            var side = Math.Min(image.PixelWidth, image.PixelHeight);
            var cropped = new CroppedBitmap(image, new System.Windows.Int32Rect((image.PixelWidth - side) / 2, (image.PixelHeight - side) / 2, side, side));
            var scaled = new TransformedBitmap(cropped, new ScaleTransform(Size / (double)side, Size / (double)side));
            var encoder = new JpegBitmapEncoder { QualityLevel = 85 };
            encoder.Frames.Add(BitmapFrame.Create(scaled));
            Directory.CreateDirectory(Root);
            var temporary = OwnPath + ".tmp";
            using (var output = File.Create(temporary)) encoder.Save(output);
            File.Move(temporary, OwnPath, overwrite: true);
            Changed?.Invoke();
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or NotSupportedException
            or InvalidOperationException or ArgumentException or FileFormatException or System.Runtime.InteropServices.COMException)
        {
            return false;
        }
    }

    /// <summary>Opens a picture for the circle editor: shrunk to a sensible size and turned upright the way the camera meant it.</summary>
    public static BitmapSource? LoadForCrop(string picturePath)
    {
        try
        {
            var frame = BitmapFrame.Create(new Uri(picturePath), BitmapCreateOptions.DelayCreation, BitmapCacheOption.None);
            var orientation = 1;
            try
            {
                if (frame.Metadata is BitmapMetadata metadata && metadata.ContainsQuery("System.Photo.Orientation") &&
                    metadata.GetQuery("System.Photo.Orientation") is ushort value) orientation = value;
            }
            catch (Exception error) when (error is NotSupportedException or InvalidOperationException or System.Runtime.InteropServices.COMException) { }
            var image = new BitmapImage();
            image.BeginInit();
            image.UriSource = new Uri(picturePath);
            if (Math.Max(frame.PixelWidth, frame.PixelHeight) > 2048)
            {
                if (frame.PixelWidth >= frame.PixelHeight) image.DecodePixelWidth = 2048; else image.DecodePixelHeight = 2048;
            }
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.CreateOptions = BitmapCreateOptions.IgnoreImageCache;
            image.EndInit();
            image.Freeze();
            Transform? turn = orientation switch
            {
                3 or 4 => new RotateTransform(180),
                6 or 5 => new RotateTransform(90),
                8 or 7 => new RotateTransform(270),
                _ => null,
            };
            if (turn is null) return image;
            var rotated = new TransformedBitmap(image, turn);
            rotated.Freeze();
            return rotated;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or NotSupportedException or InvalidOperationException
            or ArgumentException or UriFormatException or FileFormatException or System.Runtime.InteropServices.COMException)
        {
            return null;
        }
    }

    /// <summary>Keeps the part of [source] that the person framed in the circle editor as this PC's photo.</summary>
    public static bool SetOwnFromCrop(BitmapSource source, double left, double top, double side)
    {
        try
        {
            var size = (int)Math.Floor(Math.Min(side, Math.Min(source.PixelWidth, source.PixelHeight)));
            if (size < 1) return false;
            var x = (int)Math.Clamp(Math.Round(left), 0, source.PixelWidth - size);
            var y = (int)Math.Clamp(Math.Round(top), 0, source.PixelHeight - size);
            var cropped = new CroppedBitmap(source, new System.Windows.Int32Rect(x, y, size, size));
            var scaled = new TransformedBitmap(cropped, new ScaleTransform(Size / (double)size, Size / (double)size));
            var encoder = new JpegBitmapEncoder { QualityLevel = 85 };
            encoder.Frames.Add(BitmapFrame.Create(scaled));
            Directory.CreateDirectory(Root);
            var temporary = OwnPath + ".tmp";
            using (var output = File.Create(temporary)) encoder.Save(output);
            File.Move(temporary, OwnPath, overwrite: true);
            Changed?.Invoke();
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or NotSupportedException
            or InvalidOperationException or ArgumentException or System.Runtime.InteropServices.COMException)
        {
            return false;
        }
    }

    public static void ClearOwn()
    {
        try { File.Delete(OwnPath); } catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
        Changed?.Invoke();
    }

    // ---- Photos of paired devices

    // Decoded photos by file, kept while the file on disk is the same one, so refreshing the device tiles never decodes again.
    private static readonly System.Collections.Concurrent.ConcurrentDictionary<string, (DateTime Written, long Length, ImageSource? Image)> PeerImages =
        new(StringComparer.OrdinalIgnoreCase);

    public static ImageSource? PeerImage(string fingerprint)
    {
        if (!IsFingerprint(fingerprint)) return null;
        try
        {
            var file = new FileInfo(Path.Combine(PeerDirectory, fingerprint + ".jpg"));
            if (!file.Exists)
            {
                PeerImages.TryRemove(file.FullName, out _);
                return null;
            }
            if (PeerImages.TryGetValue(file.FullName, out var kept) && kept.Written == file.LastWriteTimeUtc && kept.Length == file.Length) return kept.Image;
            var image = Decode(File.ReadAllBytes(file.FullName));
            PeerImages[file.FullName] = (file.LastWriteTimeUtc, file.Length, image);
            return image;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
    }

    public static string? PeerTag(string fingerprint)
    {
        if (!IsFingerprint(fingerprint)) return null;
        try
        {
            var path = Path.Combine(PeerDirectory, fingerprint + ".tag");
            return File.Exists(path) ? File.ReadAllText(path).Trim() : null;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
    }

    /// <summary>Whether [bytes] is a reasonable photo: a real image, not huge in size or dimensions.</summary>
    public static bool IsAcceptable(byte[] bytes)
    {
        if (bytes.Length is 0 or > MaxBytes) return false;
        try
        {
            using var stream = new MemoryStream(bytes);
            var frame = BitmapDecoder.Create(stream, BitmapCreateOptions.DelayCreation, BitmapCacheOption.None).Frames[0];
            return frame.PixelWidth is > 0 and <= MaxSide && frame.PixelHeight is > 0 and <= MaxSide;
        }
        catch (Exception error) when (error is NotSupportedException or FileFormatException or InvalidOperationException or ArgumentException
            or System.Runtime.InteropServices.COMException) { return false; }
    }

    /// <summary>Keeps a paired device's photo. Returns false (keeping nothing) if it isn't an acceptable image.</summary>
    public static bool SavePeer(string fingerprint, string tag, byte[] bytes)
    {
        if (!IsFingerprint(fingerprint) || !IsAcceptable(bytes)) return false;
        try
        {
            Directory.CreateDirectory(PeerDirectory);
            File.WriteAllBytes(Path.Combine(PeerDirectory, fingerprint + ".jpg"), bytes);
            File.WriteAllText(Path.Combine(PeerDirectory, fingerprint + ".tag"), tag);
            PrunePeers();
            Changed?.Invoke();
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return false; }
    }

    /// <summary>Photos of devices that shared theirs publicly could pile up, so only the most recent ones are kept.</summary>
    private static void PrunePeers(int keep = 60)
    {
        try
        {
            foreach (var photo in new DirectoryInfo(PeerDirectory).GetFiles("*.jpg").OrderByDescending(file => file.LastWriteTimeUtc).Skip(keep))
            {
                photo.Delete();
                File.Delete(Path.ChangeExtension(photo.FullName, ".tag"));
            }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
    }

    public static void ForgetPeer(string fingerprint)
    {
        if (!IsFingerprint(fingerprint)) return;
        try
        {
            File.Delete(Path.Combine(PeerDirectory, fingerprint + ".jpg"));
            File.Delete(Path.Combine(PeerDirectory, fingerprint + ".tag"));
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
        Changed?.Invoke();
    }

    private static ImageSource? Decode(byte[]? bytes)
    {
        if (bytes is null) return null;
        try
        {
            var image = new BitmapImage();
            image.BeginInit();
            image.StreamSource = new MemoryStream(bytes);
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (Exception error) when (error is NotSupportedException or FileFormatException or InvalidOperationException or ArgumentException
            or System.Runtime.InteropServices.COMException) { return null; }
    }
}

/// <summary>Asks a paired device for the photo it shows in its circle. Unpaired devices answer "no".</summary>
public static class AvatarClient
{
    /// <summary>
    /// The name a paired device calls itself now, asked over the secure link that is pinned to its key, so another device
    /// cannot answer in its place. Null if it doesn't answer.
    /// </summary>
    public static async Task<string?> NameAsync(NearbyPeer peer, DeviceIdentity identity, CancellationToken cancellationToken)
    {
        using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        window.CancelAfter(TimeSpan.FromSeconds(10));
        using var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
        await client.ConnectAsync(IPAddress.Parse(peer.Address), peer.Port, window.Token).ConfigureAwait(false);
        await using var tls = await Pairing.AuthenticateAsync(client, peer.CertificateFingerprint, identity, window.Token).ConfigureAwait(false);
        await ProtocolFrameCodec.WriteAsync(tls, ProtocolMessageCodec.Serialize(new AvatarRequestMessage("avatarRequest", new string('0', 32))), window.Token)
            .ConfigureAwait(false);
        var reply = ProtocolMessageCodec.Deserialize<AvatarResponseMessage>(
            await ProtocolFrameCodec.ReadAsync(tls, window.Token).ConfigureAwait(false));
        return CleanName(reply.Name);
    }

    /// <summary>A name that is safe to show: no control characters, trimmed, not absurdly long. Null if nothing is left.</summary>
    public static string? CleanName(string? name)
    {
        if (name is null) return null;
        var cleaned = new string(name.Where(c => !char.IsControl(c)).ToArray()).Trim();
        if (cleaned.Length > 60) cleaned = cleaned[..60].TrimEnd();
        return cleaned.Length == 0 ? null : cleaned;
    }

    public sealed record Photo(string Tag, byte[] Bytes);

    public static async Task<Photo?> FetchAsync(NearbyPeer peer, DeviceIdentity identity, CancellationToken cancellationToken)
    {
        using var window = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        window.CancelAfter(TimeSpan.FromSeconds(10));
        using var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
        await client.ConnectAsync(IPAddress.Parse(peer.Address), peer.Port, window.Token).ConfigureAwait(false);
        await using var tls = await Pairing.AuthenticateAsync(client, peer.CertificateFingerprint, identity, window.Token).ConfigureAwait(false);
        await ProtocolFrameCodec.WriteAsync(tls, ProtocolMessageCodec.Serialize(new AvatarRequestMessage("avatarRequest", new string('0', 32))), window.Token)
            .ConfigureAwait(false);
        var reply = ProtocolMessageCodec.Deserialize<AvatarResponseMessage>(
            await ProtocolFrameCodec.ReadAsync(tls, window.Token).ConfigureAwait(false));
        if (reply.Type != "avatarResponse" || reply.Tag is not { Length: 12 } tag || reply.Data is null) return null;
        try { return new Photo(tag, Convert.FromBase64String(reply.Data)); }
        catch (FormatException) { return null; }
    }
}
