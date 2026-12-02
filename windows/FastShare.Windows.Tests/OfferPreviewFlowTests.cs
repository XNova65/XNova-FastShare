using System.IO;
using System.Net;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FastShare.Protocol;
using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>Previews and "Decline and block", over real TLS connections to a real receiver.</summary>
public sealed class OfferPreviewFlowTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "fs-preview-" + Guid.NewGuid().ToString("N"));
    private int _prompts;
    private IncomingOffer? _asked;
    private bool _answer;

    public OfferPreviewFlowTests() => Directory.CreateDirectory(_root);

    public void Dispose()
    {
        try { Directory.Delete(_root, true); } catch (IOException) { }
    }

    private LanTransferServer Receiver(OfferGate gate) => new(Path.Combine(_root, "partial"), Path.Combine(_root, "out"),
        (offer, _) => { Interlocked.Increment(ref _prompts); _asked = offer; return Task.FromResult(_answer); },
        bindAddressOverride: IPAddress.Loopback, port: 0, trust: new TrustStore(), offerGate: gate,
        turboRequested: (_, _, _) => Task.FromResult<string?>("fastshare://link"));

    private string Photo(string name)
    {
        var path = Path.Combine(_root, name);
        var pixels = new byte[640 * 480 * 3];
        for (var i = 0; i < pixels.Length; i++) pixels[i] = (byte)(i * 7);
        var encoder = new JpegBitmapEncoder { QualityLevel = 90 };
        encoder.Frames.Add(BitmapFrame.Create(BitmapSource.Create(640, 480, 96, 96, PixelFormats.Rgb24, null, pixels, 640 * 3)));
        using (var stream = File.Create(path)) encoder.Save(stream);
        return path;
    }

    private static Task<bool> Yes(string _, CancellationToken __) => Task.FromResult(true);

    [Fact]
    public async Task ABlockedSenderIsRefusedWithoutAPrompt()
    {
        using var stranger = DeviceIdentity.CreateEphemeral();
        var gate = new OfferGate { Blocked = fingerprint => fingerprint == stranger.Fingerprint };
        await using var server = Receiver(gate);
        var session = await server.StartAsync();
        string[] files = [Photo("a.jpg")];
        string[] ids = [Guid.NewGuid().ToString("N")];

        var answer = await new LanTransferClient(stranger).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Stranger", files, ids);
        Assert.Equal(LinkAnswer.Declined, answer);

        await Assert.ThrowsAnyAsync<Exception>(() => new LanTransferClient(stranger).SendAsync("127.0.0.1", session.Port,
            session.SessionId, session.CertificateFingerprint, "Stranger", files, ids, Yes));
        Assert.Equal(0, _prompts);

        // Someone else is still asked.
        using var other = DeviceIdentity.CreateEphemeral();
        await new LanTransferClient(other).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
            session.CertificateFingerprint, "Other", files, ids);
        Assert.Equal(1, _prompts);
    }

    [Fact]
    public async Task ThePromptGetsTheSendersPreviewOfAPhoto()
    {
        _answer = true;     // a yes clears the cool-down, so the same files can be asked about again
        await using var server = Receiver(new OfferGate());
        var session = await server.StartAsync();
        using var stranger = DeviceIdentity.CreateEphemeral();
        string[] files = [Photo("holiday.jpg")];

        // Made in the background; the first ask may go before it is ready, so the same files are asked about until it is.
        for (var i = 0; i < 3 && _asked?.Previews is not { Count: > 0 }; i++)
        {
            await new LanTransferClient(stranger).AskFirstAsync("127.0.0.1", session.Port, session.SessionId,
                session.CertificateFingerprint, "Stranger", files, [Guid.NewGuid().ToString("N")]);
            await Task.Delay(1_000);
        }

        var preview = Assert.Single(_asked!.Previews!);
        Assert.Equal("holiday.jpg", preview.Name);
        Assert.InRange(preview.Jpeg.Length, 4, OfferPreviews.MaxBytes);
        var size = OfferPreviews.JpegSize(preview.Jpeg)!.Value;
        Assert.InRange(Math.Max(size.Width, size.Height), 1, OfferPreviews.MaxSide);

        // The prompt decodes it off the UI thread, as here, and must get a picture it can show on another thread.
        var picture = Ui.OfferPictures.Decode(preview);
        Assert.NotNull(picture);
        Assert.True(picture.IsFrozen);
        Assert.InRange(Math.Max(picture.PixelWidth, picture.PixelHeight), 1, OfferPreviews.MaxSide);
    }
}
