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

    [Fact]
    public void NoTimePassedIsZero()
    {
        Assert.Equal(0, NetSpeed.Rate(0, 1_000, 0));
        Assert.Equal(0, NetSpeed.Rate(0, 1_000, -1));
    }
}
