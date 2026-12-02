using System.Text;
using System.Text.Json;

namespace FastShare.Protocol.Tests;

/// <summary>A preview is only a hint: anything odd about one is dropped, and never fails the offer it came with.</summary>
public class OfferPreviewsTests
{
    private const string Session = "0123456789abcdef0123456789abcdef";
    private static readonly string[] Offered = ["IMG_1.jpg", "IMG_2.jpg", "clip.mp4", "IMG_4.jpg", "notes.txt"];

    /// <summary>The smallest thing that reads as a JPEG of width x height: start marker, a frame header, end marker.</summary>
    private static byte[] Jpeg(int width = 200, int height = 150, int padding = 0)
    {
        byte[] frame =
        [
            0xFF, 0xD8,
            0xFF, 0xE0, 0x00, 0x04, 0x00, 0x00,                          // a short APP0 segment, skipped
            0xFF, 0xC0, 0x00, 0x0B, 0x08,
            (byte)(height >> 8), (byte)height, (byte)(width >> 8), (byte)width,
            0x01, 0x01, 0x11, 0x00,
        ];
        return [.. frame, .. new byte[padding], 0xFF, 0xD9];
    }

    private static string B64(byte[] bytes) => Convert.ToBase64String(bytes);

    private static IReadOnlyList<OfferPreview> Accept(params (string? Name, string? Jpeg)[] entries) => OfferPreviews.Accept(entries, Offered);

    [Fact]
    public void AGoodPreviewIsKept()
    {
        var picture = Jpeg();
        var kept = Assert.Single(Accept(("IMG_1.jpg", B64(picture))));
        Assert.Equal("IMG_1.jpg", kept.Name);
        Assert.Equal(picture, kept.Jpeg);
    }

    [Fact]
    public void NotBase64IsDropped()
    {
        Assert.Empty(Accept(("IMG_1.jpg", "this is not base64!")));
        Assert.Empty(Accept(("IMG_1.jpg", Convert.ToBase64String(Jpeg(padding: 200), Base64FormattingOptions.InsertLineBreaks))));
    }

    [Fact]
    public void AnythingThatIsNotAJpegIsDropped()
    {
        byte[] png = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, .. new byte[40]];
        Assert.Empty(Accept(("IMG_1.jpg", B64(png))));
        Assert.Empty(Accept(("IMG_1.jpg", "")));
    }

    [Fact]
    public void APreviewOverFortyEightKilobytesIsDropped()
    {
        var big = Jpeg(padding: OfferPreviews.MaxBytes);
        Assert.Empty(Accept(("IMG_1.jpg", B64(big))));
        var justFits = Jpeg(padding: OfferPreviews.MaxBytes - Jpeg().Length);
        Assert.Equal(OfferPreviews.MaxBytes, justFits.Length);
        Assert.Single(Accept(("IMG_1.jpg", B64(justFits))));
    }

    [Fact]
    public void APictureLargerThan256PixelsOrWithNoSizeIsDropped()
    {
        Assert.Empty(Accept(("IMG_1.jpg", B64(Jpeg(width: 257)))));
        Assert.Empty(Accept(("IMG_1.jpg", B64(Jpeg(height: 4000)))));
        Assert.Empty(Accept(("IMG_1.jpg", B64(Jpeg(width: 0)))));
        Assert.Empty(Accept(("IMG_1.jpg", B64([0xFF, 0xD8, 0xFF, 0xD9]))));
        Assert.Single(Accept(("IMG_1.jpg", B64(Jpeg(256, 256)))));
    }

    [Fact]
    public void APreviewForAFileThatIsNotOfferedIsDropped()
    {
        Assert.Empty(Accept(("secret.jpg", B64(Jpeg()))));
        Assert.Empty(Accept((null, B64(Jpeg()))));
    }

    [Fact]
    public void OnlyTheFirstThreeAreLookedAt()
    {
        var four = new[] { "IMG_1.jpg", "IMG_2.jpg", "clip.mp4", "IMG_4.jpg" }.Select(name => ((string?)name, (string?)B64(Jpeg()))).ToArray();
        Assert.Equal(["IMG_1.jpg", "IMG_2.jpg", "clip.mp4"], Accept(four).Select(preview => preview.Name));
    }

    [Fact]
    public void OneBadPreviewDoesNotLoseTheOthers()
    {
        var kept = Accept(("IMG_1.jpg", "%%%"), ("IMG_2.jpg", B64(Jpeg())), ("IMG_2.jpg", B64(Jpeg())));
        Assert.Equal(["IMG_2.jpg"], kept.Select(preview => preview.Name));
    }

    [Fact]
    public void AnOfferWithPreviewsRoundTrips()
    {
        var picture = Jpeg();
        var offer = new OfferMessage("offer", Session, [new TransferFile("11111111111111111111111111111111", "IMG_1.jpg", "image/jpeg", 10)],
            OfferPreviews.Write([new OfferPreview("IMG_1.jpg", picture)]));
        var bytes = ProtocolMessageCodec.Serialize(offer);
        Assert.Contains("\"previews\":[{\"name\":\"IMG_1.jpg\",\"jpeg\":\"", Encoding.UTF8.GetString(bytes));

        var again = ProtocolMessageCodec.Deserialize<OfferMessage>(bytes);
        var kept = OfferPreviews.Accept(OfferPreviews.Read(again.Previews), again.Files.Select(file => file.DisplayName));
        Assert.Equal(picture, Assert.Single(kept).Jpeg);
    }

    [Fact]
    public void AnOfferWithoutPreviewsIsWrittenAsBeforeAndStillReads()
    {
        var offer = new OfferMessage("offer", Session, [new TransferFile("11111111111111111111111111111111", "a.txt", "text/plain", 1)]);
        var json = Encoding.UTF8.GetString(ProtocolMessageCodec.Serialize(offer));
        Assert.DoesNotContain("previews", json);

        // What an older phone sends: no previews field at all.
        var old = ProtocolMessageCodec.Deserialize<OfferMessage>(Encoding.UTF8.GetBytes(
            $$"""{"type":"offer","sessionId":"{{Session}}","files":[{"type":"file","fileId":"11111111111111111111111111111111","displayName":"a.txt","mimeType":"text/plain","sizeBytes":1}]}"""));
        Assert.Null(old.Previews);
        Assert.Empty(OfferPreviews.Read(old.Previews));
    }

    [Theory]
    [InlineData("null")]
    [InlineData("\"not a list\"")]
    [InlineData("42")]
    [InlineData("[1, null, \"x\", {\"name\": 5, \"jpeg\": true}]")]
    public void AMalformedPreviewsFieldNeverFailsTheOffer(string previews)
    {
        var offer = ProtocolMessageCodec.Deserialize<OfferMessage>(Encoding.UTF8.GetBytes(
            $$"""{"type":"offer","sessionId":"{{Session}}","files":[{"type":"file","fileId":"11111111111111111111111111111111","displayName":"IMG_1.jpg","mimeType":"image/jpeg","sizeBytes":1}],"previews":{{previews}}}"""));
        Assert.Single(offer.Files);
        Assert.Empty(OfferPreviews.Accept(OfferPreviews.Read(offer.Previews), offer.Files.Select(file => file.DisplayName)));
    }

    [Fact]
    public void ALinkAskCarriesPreviewsToo()
    {
        var ask = new LinkAskMessage("linkAsk", Session, "Phone", [new TransferFile("11111111111111111111111111111111", "IMG_1.jpg", "image/jpeg", 10)],
            OfferPreviews.Write([new OfferPreview("IMG_1.jpg", Jpeg())]));
        var again = ProtocolMessageCodec.Deserialize<LinkAskMessage>(ProtocolMessageCodec.Serialize(ask));
        Assert.Single(OfferPreviews.Accept(OfferPreviews.Read(again.Previews), ["IMG_1.jpg"]));
    }

    [Fact]
    public void JpegSizeIsReadFromTheFrameHeader()
    {
        Assert.Equal((200, 150), OfferPreviews.JpegSize(Jpeg(200, 150)));
        Assert.Null(OfferPreviews.JpegSize(new byte[] { 0xFF, 0xD8, 0xFF }));
    }
}
