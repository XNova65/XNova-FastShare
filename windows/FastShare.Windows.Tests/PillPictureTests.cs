using FastShare.Protocol;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>
/// The corner receive pill's picture: the offer's preview first, else the first photo or video saved, else the
/// placeholder box. A picture that comes back late, for an earlier receive, is never shown.
/// </summary>
public sealed class PillPictureTests
{
    private static OfferPreview Preview(string name) => new(name, [0xFF, 0xD8, 0xFF]);

    [Fact]
    public void TheOffersPreviewIsUsedFirst()
    {
        var pill = new PillPicture();
        var preview = pill.Begin(["a.jpg", "b.jpg"], [Preview("b.jpg"), Preview("a.jpg")]);
        // The first file in the offer's order that has a preview, not the first preview listed.
        Assert.Equal("a.jpg", preview?.Name);
        Assert.True(pill.Loaded(pill.Round, isPicture: true, out var next));
        Assert.Null(next);
        // Once shown, saved files don't replace it.
        Assert.Null(pill.Saved(@"C:\Downloads\a.jpg"));
    }

    [Fact]
    public void WithoutAPreviewTheFirstSavedPhotoIsUsed()
    {
        var pill = new PillPicture();
        Assert.Null(pill.Begin(["notes.pdf", "cat.jpg", "dog.png"], null));
        Assert.Null(pill.Saved(@"C:\Downloads\notes.pdf"));
        Assert.Equal(@"C:\Downloads\cat.jpg", pill.Saved(@"C:\Downloads\cat.jpg"));
        // While the first picture loads, the next file doesn't start another.
        Assert.Null(pill.Saved(@"C:\Downloads\dog.png"));
        Assert.True(pill.Loaded(pill.Round, isPicture: true, out _));
    }

    [Fact]
    public void AVideoIsUsedForItsFrame()
    {
        var pill = new PillPicture();
        pill.Begin(["clip.mp4"], []);
        Assert.Equal(@"C:\Videos\clip.mp4", pill.Saved(@"C:\Videos\clip.mp4"));
    }

    [Fact]
    public void FilesWithNoPictureKeepThePlaceholder()
    {
        var pill = new PillPicture();
        Assert.Null(pill.Begin(["report.pdf", "song.mp3", "app.apk"], null));
        Assert.Null(pill.Saved(@"C:\Downloads\report.pdf"));
        Assert.Null(pill.Saved(@"C:\Downloads\song.mp3"));
        Assert.Null(pill.Saved(@"C:\Downloads\app.apk"));
    }

    [Fact]
    public void APreviewThatWontDecodeFallsBackToTheSavedPhoto()
    {
        var pill = new PillPicture();
        Assert.NotNull(pill.Begin(["cat.jpg"], [Preview("cat.jpg")]));
        // The photo is saved before the preview finished decoding: kept for later.
        Assert.Null(pill.Saved(@"C:\Downloads\cat.jpg"));
        Assert.False(pill.Loaded(pill.Round, isPicture: false, out var next));
        Assert.Equal(@"C:\Downloads\cat.jpg", next);
        Assert.True(pill.Loaded(pill.Round, isPicture: true, out _));
    }

    [Fact]
    public void ASavedFileWithOnlyATypeIconLetsTheNextPhotoTry()
    {
        var pill = new PillPicture();
        pill.Begin(["a.heic", "b.jpg"], null);
        Assert.Equal(@"C:\D\a.heic", pill.Saved(@"C:\D\a.heic"));
        // Windows had no real picture for it (only its type badge): the placeholder stays, and the next photo may try.
        Assert.False(pill.Loaded(pill.Round, isPicture: false, out var next));
        Assert.Null(next);
        Assert.Equal(@"C:\D\b.jpg", pill.Saved(@"C:\D\b.jpg"));
    }

    [Fact]
    public void ALatePictureFromAnEarlierReceiveIsIgnored()
    {
        var pill = new PillPicture();
        pill.Begin(["old.jpg"], [Preview("old.jpg")]);
        var oldRound = pill.Round;
        pill.Begin(["new.pdf"], null);
        Assert.NotEqual(oldRound, pill.Round);
        Assert.False(pill.Loaded(oldRound, isPicture: true, out var next));
        Assert.Null(next);
        // The new receive still has nothing to show, and is still free to take a saved picture.
        Assert.Null(pill.Saved(@"C:\D\new.pdf"));
    }

    [Fact]
    public void ANewReceiveStartsOver()
    {
        var pill = new PillPicture();
        pill.Begin(["a.jpg"], null);
        pill.Saved(@"C:\D\a.jpg");
        pill.Loaded(pill.Round, isPicture: true, out _);
        pill.Begin(["b.jpg"], null);
        Assert.Equal(@"C:\D\b.jpg", pill.Saved(@"C:\D\b.jpg"));
    }
}
