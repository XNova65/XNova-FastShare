using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>A link one phone holds "just in case" must not keep another phone's real transfer off the direct link.</summary>
public sealed class HeldLinkYieldTests
{
    private const string M35 = "m35", Redmi = "redmi";

    [Fact]
    public void AnIdleHeldLinkGivesWayToAnotherPhonesTransfer() =>
        Assert.True(TurboReceiveHost.YieldsHeldLink(requestHolds: false, active: true, holding: true, receiving: false, M35, Redmi));

    [Fact]
    public void ALinkThatIsCarryingFilesIsNeverTakenAway() =>
        Assert.False(TurboReceiveHost.YieldsHeldLink(false, true, true, receiving: true, M35, Redmi));

    [Fact]
    public void AnotherWarmUpRequestDoesNotTakeAnIdleLink() =>
        Assert.False(TurboReceiveHost.YieldsHeldLink(requestHolds: true, true, true, false, M35, Redmi));

    [Fact]
    public void ALinkForATransferIsNotEndedByAnyoneElse() =>
        Assert.False(TurboReceiveHost.YieldsHeldLink(false, true, holding: false, false, null, Redmi));

    [Fact]
    public void NothingRunningMeansNothingToEnd() =>
        Assert.False(TurboReceiveHost.YieldsHeldLink(false, active: false, true, false, M35, Redmi));

    [Fact]
    public void TheSamePhoneUsesItsOwnHeldLinkInstead() =>
        Assert.False(TurboReceiveHost.YieldsHeldLink(false, true, true, false, M35, "M35"));
}
