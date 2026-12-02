using System.Xml.Linq;
using FastShare.Windows.Background;
using Xunit;

namespace FastShare.Windows.Tests;

public sealed class ToastsTests
{
    [Fact]
    public void FileLineNamesTheFileBeingReceivedAndCountsTheRest()
    {
        string[] names = ["Venice trip.mp4", "beach.jpg", "map.pdf"];
        Assert.Equal("Venice trip.mp4 and 2 more", ToastCopy.FileLine(names, "Venice trip.mp4"));
        Assert.Equal("map.pdf and 2 more", ToastCopy.FileLine(names, "map.pdf"));
        Assert.Equal("Venice trip.mp4 and 2 more", ToastCopy.FileLine(names, null));
        Assert.Equal("beach.jpg", ToastCopy.FileLine(["beach.jpg"], "beach.jpg"));
        Assert.Equal("Venice trip.mp4 and 1 more", ToastCopy.FileLine(["Venice trip.mp4", "beach.jpg"], "something else"));
    }

    [Theory]
    [InlineData(1_200_000_000L, 1_800_000_000L, "1.2 of 1.8 GB")]
    [InlineData(0L, 1_800_000_000L, "0.0 of 1.8 GB")]
    [InlineData(5_000_000L, 120_000_000L, "5.0 of 120.0 MB")]
    [InlineData(300L, 900L, "300 of 900 B")]
    [InlineData(999_000L, 999_960_000L, "0.0 of 1.0 GB")]
    public void SizeLineUsesTheUnitOfTheTotalForBoth(long done, long total, string expected) =>
        Assert.Equal(expected, ToastCopy.SizeOfTotal(done, total));

    [Theory]
    [InlineData(72_000_000L, 600_000_000L, "72 MB/s · 9 s left")]
    [InlineData(4_500_000L, 900_000_000L, "4.5 MB/s · 4 min left")]
    [InlineData(800_000L, 4_000_000_000L, "800 KB/s · 1 h 24 min left")]
    [InlineData(72_000_000L, 0L, "72 MB/s")]
    [InlineData(0L, 600_000_000L, "")]
    public void SpeedAndTimeLeft(long bytesPerSecond, long remaining, string expected) =>
        Assert.Equal(expected, ToastCopy.SpeedAndTimeLeft(bytesPerSecond, remaining));

    [Fact]
    public void DoneCopyMatchesTheMockup()
    {
        Assert.Equal("3 files from Pixel 8", ToastCopy.DoneTitle(["a.mp4", "b.jpg", "c.pdf"], 3, "Pixel 8"));
        Assert.Equal("2 photos from Pixel 8", ToastCopy.DoneTitle(["a.jpg", "b.png"], 2, "Pixel 8"));
        Assert.Equal("Venice trip.mp4 from Pixel 8", ToastCopy.DoneTitle(["Venice trip.mp4"], 1, "Pixel 8"));
        Assert.Equal("1 file from Pixel 8", ToastCopy.DoneTitle([], 1, "Pixel 8"));
        Assert.Equal("Saved to Downloads · 1.8 GB · every file checked", ToastCopy.DoneDetail(@"C:\Users\someone\Downloads", 1_800_000_000, 3));
        Assert.Equal("Saved to Downloads · 512 B · checked", ToastCopy.DoneDetail(@"C:\Users\someone\Downloads", 512, 1));
        Assert.Equal("Saved to Pictures · 2.5 MB · checked", ToastCopy.DoneDetail(@"D:\Pictures\", 2_500_000, 1));
        Assert.Equal(@"Saved to D:\ · 2.5 MB · checked", ToastCopy.DoneDetail(@"D:\", 2_500_000, 1));
    }

    [Theory]
    [InlineData(ToastActionKind.ShowWindow, null)]
    [InlineData(ToastActionKind.CancelReceive, null)]
    [InlineData(ToastActionKind.RestartToUpdate, null)]
    [InlineData(ToastActionKind.Open, @"C:\Users\someone\Downloads\Tom & Jerry=1;x%20.mp4")]
    [InlineData(ToastActionKind.ShowInFolder, @"D:\Pictures\a b\c&d.jpg")]
    public void ActionArgumentsRoundTrip(ToastActionKind kind, string? path)
    {
        var action = new ToastAction(kind, path);
        Assert.Equal(action, ToastAction.Parse(action.Arguments));
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("action=format-disk")]
    [InlineData("hello")]
    [InlineData("action=open")]
    [InlineData("action=open&path=")]
    [InlineData("action=open&path=relative%5Cfile.txt")]
    [InlineData("action=show-in-folder&path=%5C%5Cserver%5Cshare%5Cx.exe")]
    public void UnknownOrIncompleteArgumentsAreIgnored(string? arguments) => Assert.Null(ToastAction.Parse(arguments));

    [Fact]
    public void ReceivingToastHasABoundProgressBarAndCancel()
    {
        var toast = XDocument.Parse(ToastXml.Receiving("Pixel <8> & \"co\""));
        Assert.Equal("Receiving from Pixel <8> & \"co\"", toast.Descendants("text").First().Value);
        var progress = Assert.Single(toast.Descendants("progress"));
        Assert.Equal("{progressValue}", progress.Attribute("value")?.Value);
        Assert.Equal("{progressTitle}", progress.Attribute("title")?.Value);
        Assert.Equal("{progressStatus}", progress.Attribute("status")?.Value);
        Assert.Equal("{progressValueString}", progress.Attribute("valueStringOverride")?.Value);
        var cancel = Assert.Single(toast.Descendants("action"));
        Assert.Equal("Cancel", cancel.Attribute("content")?.Value);
        Assert.Equal(ToastActionKind.CancelReceive, ToastAction.Parse(cancel.Attribute("arguments")?.Value)?.Kind);
        Assert.Equal(ToastActionKind.ShowWindow, ToastAction.Parse(toast.Root?.Attribute("launch")?.Value)?.Kind);
    }

    [Fact]
    public void ReceivingValuesFillTheBar()
    {
        var values = ToastXml.ReceivingValues(["Venice trip.mp4", "beach.jpg", "map.pdf"], "Venice trip.mp4", 1_200_000_000, 1_800_000_000, 72_000_000);
        Assert.Equal("0.6667", values["progressValue"]);
        Assert.Equal("Venice trip.mp4 and 2 more · 1.2 of 1.8 GB", values["progressTitle"]);
        Assert.Equal("72 MB/s · 9 s left", values["progressStatus"]);
        Assert.Equal("67%", values["progressValueString"]);
    }

    [Fact]
    public void DoneToastHasOpenShowInFolderAndUpToThreePictures()
    {
        var toast = XDocument.Parse(ToastXml.Done("3 files from Pixel", "Saved to Downloads · 1.80 GB · every file checked",
            [@"C:\Data\Notification pictures\a&1.jpg", @"C:\Data\Notification pictures\b.jpg", @"C:\Data\c.jpg", @"C:\Data\d.jpg"],
            new ToastAction(ToastActionKind.Open, @"C:\Downloads"), new ToastAction(ToastActionKind.ShowInFolder, @"C:\Downloads\a.mp4")));
        Assert.Equal(["3 files from Pixel", "Saved to Downloads · 1.80 GB · every file checked"], toast.Descendants("text").Select(text => text.Value));
        var images = toast.Descendants("image").Select(image => image.Attribute("src")?.Value).ToArray();
        Assert.Equal(3, images.Length);
        Assert.Equal(new Uri(@"C:\Data\Notification pictures\a&1.jpg").AbsoluteUri, images[0]);
        var buttons = toast.Descendants("action").ToArray();
        Assert.Equal(["Open", "Show in folder"], buttons.Select(button => button.Attribute("content")?.Value));
        Assert.Equal(new ToastAction(ToastActionKind.Open, @"C:\Downloads"), ToastAction.Parse(buttons[0].Attribute("arguments")?.Value));
        Assert.Equal(new ToastAction(ToastActionKind.ShowInFolder, @"C:\Downloads\a.mp4"), ToastAction.Parse(buttons[1].Attribute("arguments")?.Value));
        // Clicking the toast itself never runs a received file.
        Assert.Equal(ToastActionKind.ShowInFolder, ToastAction.Parse(toast.Root?.Attribute("launch")?.Value)?.Kind);
    }

    [Fact]
    public void DoneToastWithoutPicturesHasNoImages() =>
        Assert.Empty(XDocument.Parse(ToastXml.Done("a.pdf from Pixel", "Saved to Downloads · 2.5 MB · checked", [],
            new ToastAction(ToastActionKind.Open, @"C:\Downloads\a.pdf"), new ToastAction(ToastActionKind.ShowInFolder, @"C:\Downloads\a.pdf"))).Descendants("image"));

    [Fact]
    public void LinkNoticeOpensTheLinkDirectly()
    {
        var link = new Uri("https://example.com/a?b=1&c=2");
        var toast = XDocument.Parse(ToastXml.Notice("Link from Pixel", "Copied — paste it anywhere", ToastClick.Link(link), "Open link"));
        Assert.Equal(["Link from Pixel", "Copied — paste it anywhere"], toast.Descendants("text").Select(text => text.Value));
        var button = Assert.Single(toast.Descendants("action"));
        Assert.Equal("Open link", button.Attribute("content")?.Value);
        Assert.Equal("protocol", button.Attribute("activationType")?.Value);
        Assert.Equal(link.AbsoluteUri, button.Attribute("arguments")?.Value);
        Assert.Equal("protocol", toast.Root?.Attribute("activationType")?.Value);
        Assert.Equal(link.AbsoluteUri, toast.Root?.Attribute("launch")?.Value);
    }

    [Fact]
    public void OnlyWebLinksCanBeOpenedFromANotice()
    {
        Assert.NotNull(ToastClick.Link(new Uri("http://example.com")));
        Assert.Null(ToastClick.Link(new Uri("file:///C:/Windows/System32/calc.exe")));
        Assert.Null(ToastClick.Link(new Uri("ms-settings:privacy")));
    }

    [Fact]
    public void PlainNoticeHasNoButtonsAndNoClick()
    {
        var toast = XDocument.Parse(ToastXml.Notice("FastShare", "Copied text sent to Pixel", null, null));
        Assert.Empty(toast.Descendants("action"));
        Assert.Null(toast.Root?.Attribute("launch"));
    }

    [Fact]
    public void UpdateNoticeRestartsFromItsButton()
    {
        var toast = XDocument.Parse(ToastXml.Notice("FastShare 1.2.0 is ready", "Restart to update. It takes a second.",
            ToastClick.For(new ToastAction(ToastActionKind.RestartToUpdate)), "Restart"));
        var button = Assert.Single(toast.Descendants("action"));
        Assert.Equal("Restart", button.Attribute("content")?.Value);
        Assert.Equal("foreground", button.Attribute("activationType")?.Value);
        Assert.Equal(ToastActionKind.RestartToUpdate, ToastAction.Parse(button.Attribute("arguments")?.Value)?.Kind);
    }

    [Fact]
    public void TheAppIdIsTheOneOnVelopacksStartMenuShortcut()
    {
        Assert.Equal("velopack.FastShare", Toasts.AppUserModelId("FastShare"));
        Assert.Null(Toasts.AppUserModelId(null));
        Assert.Null(Toasts.AppUserModelId(""));
    }
}

public sealed class ReceiveSurfaceTests
{
    [Theory]
    [InlineData(true, false, false)]   // the card shows: no receiving toast
    [InlineData(true, true, false)]
    [InlineData(false, true, false)]   // the main window shows the transfer
    [InlineData(false, false, true)]   // the card couldn't be shown: the toast stands in
    public void TheReceivingToastOnlyStandsInForTheCard(bool cardShowing, bool mainWindowInFront, bool expected) =>
        Assert.Equal(expected, ReceiveSurface.UseReceivingToast(cardShowing, mainWindowInFront));

    [Theory]
    [InlineData(true, false, DoneToast.PopUp)]   // stood in for the card
    [InlineData(false, true, DoneToast.Quiet)]   // the card shows the saved files; the toast waits in the notification centre
    [InlineData(false, false, DoneToast.None)]   // main window in front, as the card
    public void TheDoneToastIsKeptButPopsUpOnlyInPlaceOfTheCard(bool receivingOnToast, bool cardShowing, DoneToast expected) =>
        Assert.Equal(expected, ReceiveSurface.Done(receivingOnToast, cardShowing));
}
