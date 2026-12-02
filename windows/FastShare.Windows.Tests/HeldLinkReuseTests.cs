using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>
/// The same phone asking again for the link this PC already holds for it gets that link back. Tearing a live link down
/// and building a new one cost a whole send once: Windows then failed to reconnect three times (60 s).
/// </summary>
public sealed class HeldLinkReuseTests
{
    private const string M35 = "m35", Redmi = "redmi";

    [Fact]
    public void ALiveHeldLinkIsGivenBackToTheSamePhone() =>
        Assert.True(TurboReceiveHost.ReusesHeldLink(requestHolds: true, active: true, holding: true, linkAlive: true, M35, M35));

    [Fact]
    public void ADeadHeldLinkIsReplaced() =>
        Assert.False(TurboReceiveHost.ReusesHeldLink(true, true, true, linkAlive: false, M35, M35));

    [Fact]
    public void AnotherPhoneNeverGetsThisPhonesLink() =>
        Assert.False(TurboReceiveHost.ReusesHeldLink(true, true, true, true, M35, Redmi));

    [Fact]
    public void AOneOffTransferLinkIsNotHandedOutAsAHeldOne() =>
        Assert.False(TurboReceiveHost.ReusesHeldLink(true, true, holding: false, true, null, M35));
}
