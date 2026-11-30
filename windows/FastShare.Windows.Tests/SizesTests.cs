using FastShare.Windows.Ui;
using Xunit;

namespace FastShare.Windows.Tests;

public class SizesTests
{
    [Theory]
    [InlineData(999, "999 B")]
    [InlineData(1_500, "1.5 KB")]
    [InlineData(120L * 1024 * 1024, "125.8 MB")]
    [InlineData(1_048_576_000, "1.05 GB")]
    [InlineData(12_300_000_000, "12.3 GB")]
    [InlineData(999_999, "1.0 MB")]
    [InlineData(999_960_000, "1.00 GB")]
    [InlineData(9_999_000_000, "10.0 GB")]
    public void UsesTheSameMegabyteAsTheSpeed(long bytes, string text) => Assert.Equal(text, Sizes.Format(bytes));

    [Fact]
    public void AverageIsSizeOverTime() =>
        Assert.Equal(78.8, Sizes.AverageMegabytesPerSecond(totalBytes: 1_048_576_000, movedBytes: 1_040_000_000, seconds: 13.3), 1);

    [Fact]
    public void AResumedTransferCountsOnlyWhatMoved() =>
        Assert.Equal(39.4, Sizes.AverageMegabytesPerSecond(totalBytes: 1_048_576_000, movedBytes: 524_288_000, seconds: 13.3), 1);
}
