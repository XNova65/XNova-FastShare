using FastShare.Windows.Networking;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>Files added to a running send go next, to the same devices, and never change what is already being sent.</summary>
public sealed class AddedFilesTests
{
    private readonly AddedFiles<string, string> _added = new(StringComparer.OrdinalIgnoreCase);

    private static void FollowsUp(AddedFiles<string, string>.Next? next, string[] files, string[] devices)
    {
        Assert.NotNull(next);
        Assert.True(next.IsFollowUp);
        Assert.Equal(files, next.Files);
        Assert.Equal(devices, next.Devices);
    }

    private static void Ends(AddedFiles<string, string>.Next? next, params string[] stillChosen)
    {
        Assert.NotNull(next);
        Assert.False(next.IsFollowUp);
        Assert.Equal(stillChosen, next.Files);
    }

    [Fact]
    public void FilesAddedWhileSendingAreQueuedAndHandedOverOnceInOrder()
    {
        _added.Begin(["a"], ["pc"]);
        Assert.Equal(["c", "b"], _added.Add(["c", "b"])!);
        Assert.Equal(["d"], _added.Add(["d"])!);
        Assert.Equal(3, _added.Waiting);
        FollowsUp(_added.Finish(["pc"], stopped: false), ["c", "b", "d"], ["pc"]);
        Assert.Equal(0, _added.Waiting);
        Ends(_added.Finish(["pc"], stopped: false));
        Assert.Null(_added.Finish(["pc"], stopped: false));
    }

    [Fact]
    public void AFileAlreadyInTheSendOrTheQueueIsIgnored()
    {
        _added.Begin(["a", "b"], ["pc"]);
        Assert.Equal(["c"], _added.Add(["A", "c", "C", "c"])!);
        Assert.Empty(_added.Add(["c", "b"])!);
        FollowsUp(_added.Finish(["pc"], stopped: false), ["c"], ["pc"]);
    }

    [Fact]
    public void FilesAddedDuringTheFollowUpGoAfterIt()
    {
        _added.Begin(["a"], ["pc"]);
        _added.Add(["b"]);
        _added.Finish(["pc"], stopped: false);
        _added.Add(["b", "c"]);
        FollowsUp(_added.Finish(["pc"], stopped: false), ["c"], ["pc"]);
    }

    [Fact]
    public void WithNothingRunningItIsANormalSelection()
    {
        Assert.False(_added.Running);
        Assert.Null(_added.Add(["a"]));
        _added.Begin(["a"], ["pc"]);
        Assert.True(_added.Running);
        Ends(_added.Finish(["pc"], stopped: false));
        Assert.Null(_added.Add(["b"]));
        Assert.Equal(0, _added.Waiting);
    }

    [Fact]
    public void AFailedSendKeepsEverythingChosenAndSendsNothingByItself()
    {
        _added.Begin(["a"], ["pc"]);
        _added.Add(["b"]);
        Ends(_added.Finish([], stopped: false), "a", "b");
        Assert.False(_added.Running);
    }

    [Fact]
    public void StopKeepsTheQueueChosen()
    {
        _added.Begin(["a"], ["pc"]);
        _added.Add(["b"]);
        Ends(_added.Finish([], stopped: true), "a", "b");
        // Stop pressed just as the send ended well: what arrived is done, the rest stays chosen.
        _added.Begin(["a"], ["pc"]);
        _added.Add(["b"]);
        Ends(_added.Finish(["pc"], stopped: true), "b");
    }

    [Fact]
    public void AFailedFollowUpKeepsOnlyWhatDidNotArrive()
    {
        _added.Begin(["a"], ["pc"]);
        _added.Add(["b"]);
        _added.Finish(["pc"], stopped: false);
        _added.Add(["c"]);
        Ends(_added.Finish([], stopped: false), "b", "c");
    }

    [Fact]
    public void TheFollowUpGoesOnlyToTheDevicesThatAreDone()
    {
        _added.Begin(["a"], ["pc", "pixel", "dell"]);
        _added.Add(["b"]);
        FollowsUp(_added.Finish(["dell", "pc"], stopped: false), ["b"], ["pc", "dell"]);
        // The device that did not finish still needs all of it, so it stays chosen at the end.
        Ends(_added.Finish(["pc", "dell"], stopped: false), "a", "b");
    }

    [Fact]
    public void NoDeviceDoneSendsNothingMore()
    {
        _added.Begin(["a"], ["pc", "pixel"]);
        _added.Add(["b"]);
        Ends(_added.Finish([], stopped: false), "a", "b");
    }

    [Fact]
    public void ANewSendForgetsTheOneBefore()
    {
        _added.Begin(["a"], ["pc", "pixel"]);
        _added.Add(["b"]);
        _added.Finish(["pc"], stopped: false);
        _added.Begin(["z"], ["pc"]);
        Assert.Equal(0, _added.Waiting);
        Ends(_added.Finish(["pc"], stopped: false));
    }

    [Fact]
    public void FilesLeftOutAreCounted()
    {
        Assert.Equal("", AddedFilesCopy.LeftOut(0));
        Assert.Equal("1 added file could not be read and was left out", AddedFilesCopy.LeftOut(1));
        Assert.Equal("2 added files could not be read and were left out", AddedFilesCopy.LeftOut(2));
    }

    [Fact]
    public void TheSubtitleSaysHowManyGoNext()
    {
        Assert.Equal("", AddedFilesCopy.Subtitle(0));
        Assert.Equal("1 just added · it goes next", AddedFilesCopy.Subtitle(1));
        Assert.Equal("2 just added · they go next", AddedFilesCopy.Subtitle(2));
    }
}
