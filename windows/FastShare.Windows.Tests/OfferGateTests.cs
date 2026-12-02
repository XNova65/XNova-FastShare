using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

/// <summary>One stranger must not be able to raise prompt after prompt, or hold the receiver's single transfer slot with a prompt nobody answers.</summary>
public class OfferGateTests
{
    private DateTimeOffset _now = new(2026, 11, 25, 12, 0, 0, TimeSpan.Zero);
    private readonly OfferGate _gate;

    public OfferGateTests() => _gate = new OfferGate(() => _now);

    [Fact]
    public void AFirstOfferFromAnyoneIsAskedAbout() => Assert.True(_gate.TryOpen("10.0.0.5"));

    [Fact]
    public void ASecondOfferWhileTheFirstPromptIsStillOpenIsTurnedAway()
    {
        Assert.True(_gate.TryOpen("10.0.0.5"));
        Assert.False(_gate.TryOpen("10.0.0.5"));
    }

    [Fact]
    public void ADeclinedSenderIsTurnedAwayForThirtySecondsThenAskedAgain()
    {
        Assert.True(_gate.TryOpen("10.0.0.5")); _gate.Close("10.0.0.5", accepted: false);
        _now += TimeSpan.FromSeconds(29);
        Assert.False(_gate.TryOpen("10.0.0.5"));
        _now += TimeSpan.FromSeconds(2);
        Assert.True(_gate.TryOpen("10.0.0.5"));
    }

    [Fact]
    public void TheCoolDownGrowsWithEveryDecline()
    {
        // 1st decline: 30 s. 2nd: 5 min. 3rd and later: 30 min.
        foreach (var wait in new[] { TimeSpan.FromSeconds(30), TimeSpan.FromMinutes(5), TimeSpan.FromMinutes(30) })
        {
            Assert.True(_gate.TryOpen("10.0.0.5")); _gate.Close("10.0.0.5", accepted: false);
            _now += wait - TimeSpan.FromSeconds(1);
            Assert.False(_gate.TryOpen("10.0.0.5"));
            _now += TimeSpan.FromSeconds(2);
        }
        Assert.True(_gate.TryOpen("10.0.0.5"));
    }

    [Fact]
    public void ASenderThatIsAcceptedStartsFromScratch()
    {
        Assert.True(_gate.TryOpen("10.0.0.5")); _gate.Close("10.0.0.5", accepted: false);
        _now += TimeSpan.FromSeconds(31);
        Assert.True(_gate.TryOpen("10.0.0.5")); _gate.Close("10.0.0.5", accepted: true);
        Assert.True(_gate.TryOpen("10.0.0.5"));
    }

    [Fact]
    public void OneSendersDeclinesDoNotAffectAnotherSender()
    {
        Assert.True(_gate.TryOpen("10.0.0.5")); _gate.Close("10.0.0.5", accepted: false);
        Assert.True(_gate.TryOpen("10.0.0.9"));
    }

    [Fact]
    public void NoMoreThanThreeOffersAMinuteFromOneSender()
    {
        for (var i = 0; i < 3; i++) { Assert.True(_gate.TryOpen("10.0.0.5")); _gate.Close("10.0.0.5", accepted: true); _now += TimeSpan.FromSeconds(5); }
        Assert.False(_gate.TryOpen("10.0.0.5"));
        _now += TimeSpan.FromSeconds(60);
        Assert.True(_gate.TryOpen("10.0.0.5"));
    }

    [Fact]
    public void ManyDifferentSendersDoNotGrowTheGateWithoutLimit()
    {
        for (var i = 0; i < 5_000; i++)
        {
            var key = $"10.1.{i / 250}.{i % 250}";
            Assert.True(_gate.TryOpen(key)); _gate.Close(key, accepted: false);
        }
        Assert.True(_gate.TryOpen("192.168.1.1"));
    }

    private static readonly string BlockedKey = new('b', 64);
    private static readonly string OtherKey = new('c', 64);

    [Fact]
    public void ABlockedSenderIsRefusedWithoutAPrompt()
    {
        var list = new BlockList();
        _gate.Blocked = list.IsBlocked;
        list.Block(BlockedKey, "Stranger's phone");
        Assert.True(_gate.IsBlocked(BlockedKey));
        Assert.False(_gate.TryOpen("10.0.0.5", BlockedKey));
        Assert.False(_gate.IsBlocked(OtherKey));
        Assert.True(_gate.TryOpen("10.0.0.5", OtherKey));
    }

    [Fact]
    public void ARemovedBlockLetsTheSenderAskAgain()
    {
        var list = new BlockList();
        _gate.Blocked = list.IsBlocked;
        list.Block(BlockedKey, "Stranger's phone");
        list.Unblock(BlockedKey);
        Assert.False(_gate.IsBlocked(BlockedKey));
        Assert.True(_gate.TryOpen("10.0.0.5", BlockedKey));
    }

    [Fact]
    public void ASenderWithNoKeyIsNeverTreatedAsBlocked()
    {
        _gate.Blocked = _ => true;
        Assert.False(_gate.IsBlocked(null));
    }
}
