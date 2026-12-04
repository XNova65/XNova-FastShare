using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>The finished transfer's speed and time, by the phone's rule (DoneSummary.kt).</summary>
public sealed class DoneNumbersTests
{
    [Fact]
    public void ASmallSendToAStrangerIsTimedFromItsFirstByteNotFromTheWaitForAccept()
    {
        // 620 KB: 14.7 s from pressing Send (most of it waiting for the phone's Accept), 0.03 s of bytes.
        var (speed, time) = DoneNumbers.For(620_000, 14.7, (0.03, 620_000, 620_000));
        Assert.Equal(DoneNumbers.UnderASecond, time);
        Assert.Null(speed);
    }

    [Fact]
    public void AnOnlyFinalReportStillCountsAsTheBytesWindow()
    {
        // The whole file went in one go, so the only progress report was the last one: a window of zero.
        var (speed, time) = DoneNumbers.For(620_000, 14.7, (0, 620_000, 620_000));
        Assert.Equal(DoneNumbers.UnderASecond, time);
        Assert.Null(speed);
    }

    [Fact]
    public void ASpeedThatRoundsToNothingIsNeverShown()
    {
        var (speed, time) = DoneNumbers.For(20_000, 3.0, null);
        Assert.Null(speed);
        Assert.Equal("3.0 s", time);
    }

    [Fact]
    public void ALongTransferShowsItsAverageAndTime()
    {
        var (speed, time) = DoneNumbers.For(85_000_000, 30, (2.0, 85_000_000, 85_000_000));
        Assert.Equal("42.5 MB/s", speed);
        Assert.Equal("2.0 s", time);
    }

    [Fact]
    public void ABigSubSecondTransferKeepsItsSpeed()
    {
        var (speed, time) = DoneNumbers.For(64_000_000, 5, (0.5, 64_000_000, 64_000_000));
        Assert.Equal("128.0 MB/s", speed);
        Assert.Equal(DoneNumbers.UnderASecond, time);
    }

    [Fact]
    public void WithoutAWindowForTheWholeTransferTheWholeTimeIsUsed()
    {
        // The window saw another batch's total: it doesn't describe this one.
        var (_, time) = DoneNumbers.For(10_000_000, 4.0, (0.5, 3_000_000, 3_000_000));
        Assert.Equal("4.0 s", time);
        Assert.Equal((null, "–"), DoneNumbers.For(10_000_000, null, null));
    }
}
