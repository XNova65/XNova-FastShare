using System.IO;
using FastShare.Windows.Background;
using FastShare.Windows.Storage;

namespace FastShare.Windows.Tests;

public class SaveFolderTests
{
    private const string Downloads = @"C:\Users\someone\Downloads";
    private const string Pictures = @"C:\Users\someone\Pictures";
    private const string Videos = @"C:\Users\someone\Videos";

    [Theory]
    [InlineData("a.jpg")]
    [InlineData("a.jpeg")]
    [InlineData("a.png")]
    [InlineData("a.heic")]
    [InlineData("a.heif")]
    [InlineData("a.webp")]
    [InlineData("a.gif")]
    [InlineData("IMG_0001.JPG")]
    public void PhotosGoToPicturesFastShare(string name)
    {
        Assert.Equal(Path.Combine(Pictures, "FastShare"), SaveFolder.For(name, true, Downloads, null, Pictures, Videos));
    }

    [Theory]
    [InlineData("a.mp4")]
    [InlineData("a.mov")]
    [InlineData("a.mkv")]
    [InlineData("a.webm")]
    [InlineData("a.3gp")]
    [InlineData("CLIP.MP4")]
    public void VideosGoToVideosFastShare(string name)
    {
        Assert.Equal(Path.Combine(Videos, "FastShare"), SaveFolder.For(name, true, Downloads, null, Pictures, Videos));
    }

    [Theory]
    [InlineData("a.pdf")]
    [InlineData("a.apk")]
    [InlineData("a.zip")]
    [InlineData("a.mp3")]
    [InlineData("noextension")]
    [InlineData("photo.jpg.exe")]
    public void EverythingElseGoesToTheChosenFolder(string name)
    {
        Assert.Equal(Downloads, SaveFolder.For(name, true, Downloads, null, Pictures, Videos));
    }

    [Theory]
    [InlineData("a.jpg")]
    [InlineData("a.mp4")]
    public void WithTheSettingOffEverythingGoesToTheChosenFolder(string name)
    {
        Assert.Equal(Downloads, SaveFolder.For(name, false, Downloads, null, Pictures, Videos));
    }

    [Theory]
    [InlineData("Holiday")]
    [InlineData("Holiday/Day 1")]
    public void FilesFromAFolderKeepTheirStructureInTheChosenFolder(string folder)
    {
        Assert.Equal(Downloads, SaveFolder.For("a.jpg", true, Downloads, folder, Pictures, Videos));
        Assert.Equal(Downloads, SaveFolder.For("a.mp4", true, Downloads, folder, Pictures, Videos));
    }

    [Fact]
    public void ABlankFolderIsNotAFolderTransfer()
    {
        Assert.Equal(Path.Combine(Pictures, "FastShare"), SaveFolder.For("a.jpg", true, Downloads, "", Pictures, Videos));
        Assert.Equal(Path.Combine(Pictures, "FastShare"), SaveFolder.For("a.jpg", true, Downloads, null, Pictures, Videos));
    }

    [Fact]
    public void TheAcceptPromptSaysWhereFilesGo()
    {
        const string Chosen = @"D:\Received";
        Assert.Equal(Chosen, SaveFolder.Describe([("a.jpg", null)], false, Chosen));
        Assert.Equal(Chosen, SaveFolder.Describe([("a.pdf", null)], true, Chosen));
        Assert.Equal(Chosen, SaveFolder.Describe([("a.jpg", "Trip")], true, Chosen));
        Assert.Equal("your Pictures and Videos folders", SaveFolder.Describe([("a.jpg", null), ("b.mp4", null)], true, Chosen));
        Assert.Equal(Chosen + " and your Pictures and Videos folders", SaveFolder.Describe([("a.jpg", null), ("b.pdf", null)], true, Chosen));
    }

    [Fact]
    public void TheSavedFolderIsWhereTheFileIs()
    {
        var folder = Path.Combine(Path.GetTempPath(), "fs-savedfolder-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(folder);
        try
        {
            Assert.Equal(folder, SaveFolder.FolderOf(Path.Combine(folder, "a.jpg")));
            Assert.Null(SaveFolder.FolderOf(Path.Combine(folder, "gone", "a.jpg")));
            Assert.Null(SaveFolder.FolderOf(null));
            Assert.Null(SaveFolder.FolderOf(""));
        }
        finally { Directory.Delete(folder, true); }
    }

    [Fact]
    public void YourOwnPicturesAndVideosFoldersAreTheDefault()
    {
        Assert.StartsWith(Environment.GetFolderPath(Environment.SpecialFolder.MyPictures), SaveFolder.For("a.png", true, Downloads));
        Assert.StartsWith(Environment.GetFolderPath(Environment.SpecialFolder.MyVideos), SaveFolder.For("a.mkv", true, Downloads));
    }

    [Fact]
    public void ThePhotosAndVideosSettingIsOnByDefault()
    {
        Assert.True(new AppSettings().MediaToLibraries);
    }
}
