using System.Net.NetworkInformation;
using FastShare.Windows.Background;
using Xunit;

namespace FastShare.Windows.Tests;

public class NetSpeedTests
{
    [Theory]
    [InlineData(0, "0 B/s")]
    [InlineData(512, "512 B/s")]
    [InlineData(999, "999 B/s")]
    [InlineData(1_000, "1.00 KB/s")]
    [InlineData(9_720, "9.72 KB/s")]
    [InlineData(19_200, "19.2 KB/s")]
    [InlineData(512_000, "512 KB/s")]
    [InlineData(1_250_000, "1.25 MB/s")]
    [InlineData(78_800_000, "78.8 MB/s")]
    [InlineData(125_000_000, "125 MB/s")]
    [InlineData(1_250_000_000, "1.25 GB/s")]
    // Rounding never shows four digits or "1000 KB/s": the next unit takes over after rounding.
    [InlineData(999.6, "1.00 KB/s")]
    [InlineData(9_996, "10.0 KB/s")]
    [InlineData(99_960, "100 KB/s")]
    [InlineData(999_600, "1.00 MB/s")]
    public void ShowsThreeSignificantDigitsInDecimalUnits(double bytesPerSecond, string text) =>
        Assert.Equal(text, NetSpeed.Format(bytesPerSecond));

    [Theory]
    [InlineData(-5)]
    [InlineData(double.NaN)]
    public void NothingUsefulReadsAsZero(double bytesPerSecond) => Assert.Equal("0 B/s", NetSpeed.Format(bytesPerSecond));

    [Fact]
    public void RateIsBytesMovedOverSeconds() => Assert.Equal(19_200, NetSpeed.Rate(1_000_000, 1_019_200, 1), 6);

    [Fact]
    public void RateScalesWithTheTimeBetweenSamples() => Assert.Equal(5_000, NetSpeed.Rate(0, 10_000, 2), 6);

    [Fact]
    public void ACounterThatWentBackwardsIsZero() => Assert.Equal(0, NetSpeed.Rate(5_000, 100, 1));

    private static AdapterReading Reading(string id, long sent, long received,
        OperationalStatus status = OperationalStatus.Up, NetworkInterfaceType type = NetworkInterfaceType.Ethernet,
        bool hasAddress = true) =>
        new(id, status, type, sent, received, hasAddress);

    [Fact]
    public void DriverLayersWithoutAnAddressAreNotCountedAgain()
    {
        // Seen on a Windows PC with .NET 10: the Wi-Fi adapter is listed six times, itself plus five filter layers
        // (QoS, WFP, VirtualBox...) with the same counters and no IP address. Only the adapter itself counts.
        var counted = NetSpeed.Counted([
            Reading("wifi", 10, 20, type: NetworkInterfaceType.Wireless80211),
            Reading("wifi-qos", 10, 20, type: NetworkInterfaceType.Wireless80211, hasAddress: false),
            Reading("wifi-wfp", 10, 20, type: NetworkInterfaceType.Wireless80211, hasAddress: false),
            Reading("wan-miniport", 5, 5, hasAddress: false),
        ]);
        Assert.Equal(["wifi"], counted.Keys);
    }

    [Fact]
    public void OnlyAdaptersThatAreUpAndNotLoopbackOrTunnelAreCounted()
    {
        var counted = NetSpeed.Counted([
            Reading("wifi", 10, 20, type: NetworkInterfaceType.Wireless80211),
            Reading("cable", 30, 40),
            Reading("down", 50, 60, OperationalStatus.Down),
            Reading("lowerlayer", 70, 80, OperationalStatus.LowerLayerDown),
            Reading("loop", 90, 100, type: NetworkInterfaceType.Loopback),
            Reading("tunnel", 110, 120, type: NetworkInterfaceType.Tunnel),
        ]);
        Assert.Equal(["cable", "wifi"], counted.Keys.Order(StringComparer.Ordinal));
        Assert.Equal((30L, 40L), counted["cable"]);
    }

    [Fact]
    public void SpeedsAddUpEveryAdapterThatWasThereBothTimes()
    {
        var before = NetSpeed.Counted([Reading("a", 1_000, 5_000), Reading("b", 0, 0), Reading("gone", 9, 9)]);
        var after = NetSpeed.Counted([Reading("a", 3_000, 9_000), Reading("b", 500, 1_000), Reading("new", 99_000_000, 99_000_000)]);
        // "new" appeared and "gone" vanished: neither looks like traffic.
        Assert.Equal((2_500.0, 5_000.0), NetSpeed.Speeds(before, after, 1));
    }

    [Fact]
    public void ACounterThatResetOnOneAdapterOnlyZeroesThatAdapter()
    {
        var before = NetSpeed.Counted([Reading("a", 8_000, 8_000), Reading("b", 0, 0)]);
        var after = NetSpeed.Counted([Reading("a", 100, 100), Reading("b", 400, 600)]);
        Assert.Equal((400.0, 600.0), NetSpeed.Speeds(before, after, 1));
    }

    [Fact]
    public void NoTimePassedIsZero()
    {
        Assert.Equal(0, NetSpeed.Rate(0, 1_000, 0));
        Assert.Equal(0, NetSpeed.Rate(0, 1_000, -1));
    }
}
