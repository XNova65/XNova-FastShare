using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

/// <summary>The corner receive pill stays up long enough to be seen before it turns into the saved card.</summary>
public sealed class PillHoldTests
{
    private static readonly DateTime Start = new(2026, 12, 5, 10, 0, 0, DateTimeKind.Utc);

    [Fact]
    public void AFastReceiveWaitsOutTheRestOfTheMinimumTime()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        var wait = hold.Finished(Start.AddMilliseconds(300));
        Assert.Equal(TimeSpan.FromMilliseconds(900), wait);
        Assert.True(hold.Finishing);
    }

    [Fact]
    public void TheMinimumIsAboutOnePointTwoSeconds() =>
        Assert.Equal(TimeSpan.FromSeconds(1.2), PillHold.Minimum);

    [Fact]
    public void ASlowReceiveShowsTheSavedCardAtOnce()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        Assert.Equal(TimeSpan.Zero, hold.Finished(Start.AddSeconds(5)));
        Assert.False(hold.Finishing);
    }

    [Fact]
    public void ExactlyAtTheMinimumThereIsNoWait()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        Assert.Equal(TimeSpan.Zero, hold.Finished(Start + PillHold.Minimum));
    }

    [Fact]
    public void WithNoPillOnScreenTheSavedCardIsNotHeldBack()
    {
        // The card was made just for the saved card (no pill was shown first).
        var hold = new PillHold();
        Assert.Equal(TimeSpan.Zero, hold.Finished(Start));
    }

    [Fact]
    public void ASecondFinishWithoutANewPillIsNotHeldBack()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        hold.Finished(Start.AddMilliseconds(100));
        hold.Settled(hold.Round);
        Assert.Equal(TimeSpan.Zero, hold.Finished(Start.AddMilliseconds(200)));
    }

    [Fact]
    public void TheHeldSavedCardShowsWhenItsRoundIsStillCurrent()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        hold.Finished(Start.AddMilliseconds(200));
        var round = hold.Round;
        Assert.True(hold.Settled(round));
        Assert.False(hold.Finishing);
    }

    [Fact]
    public void ASecondReceiveStartingMeanwhileDropsTheHeldSavedCardAndRestartsTheClock()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        hold.Finished(Start.AddMilliseconds(200));
        var firstRound = hold.Round;

        hold.Shown(Start.AddMilliseconds(500));
        Assert.False(hold.Finishing);
        Assert.False(hold.Settled(firstRound));
        // The new pill gets its own full minimum, counted from when it appeared.
        Assert.Equal(TimeSpan.FromMilliseconds(1000), hold.Finished(Start.AddMilliseconds(700)));
    }

    [Fact]
    public void AStopBeforeTheEndIsNotDelayedAndEndsTheHold()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        // The stop shows at once (there's nothing to wait for), and nothing is left pending.
        hold.Stopped();
        Assert.False(hold.Finishing);
        Assert.Equal(TimeSpan.Zero, hold.Finished(Start.AddMilliseconds(400)));
    }

    [Fact]
    public void PressingStopAfterTheFilesAreInDoesNotCancelTheSavedCard()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        hold.Finished(Start.AddMilliseconds(200));
        var round = hold.Round;
        Assert.False(hold.TryStop());
        Assert.True(hold.Finishing);
        Assert.True(hold.Settled(round));
    }

    [Fact]
    public void PressingStopWhileFilesAreStillArrivingStopsAndEndsTheHold()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        Assert.True(hold.TryStop());
        Assert.False(hold.CanStop);
        // A finish that still slips through afterwards isn't held back.
        Assert.Equal(TimeSpan.Zero, hold.Finished(Start.AddMilliseconds(300)));
    }

    [Fact]
    public void ASecondStopPressIsIgnored()
    {
        var hold = new PillHold();
        hold.Shown(Start);
        Assert.True(hold.TryStop());
        Assert.False(hold.TryStop());
    }

    [Theory]
    [InlineData(368, 432, 368)]
    [InlineData(0, 432, 368)]
    [InlineData(0, double.NaN, 64)]
    [InlineData(40, 432, 64)]
    public void TheFullLiquidUsesThePillWidthOrTheDesignWidthBeforeLayout(double pill, double window, double full) =>
        Assert.Equal(full, ReceiveCard.FullLiquidWidth(pill, window));

    [Theory]
    [InlineData(900, 600)]
    [InlineData(400, 240)]
    [InlineData(100, 100)]
    public void TheLiquidFillsUpBeforeTheHoldEndsSoTheFullPillIsSeen(int waitMs, int fillMs) =>
        Assert.Equal(TimeSpan.FromMilliseconds(fillMs), PillHold.FillTime(TimeSpan.FromMilliseconds(waitMs)));
}
