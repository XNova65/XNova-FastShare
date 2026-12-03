using System.Windows;
using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

public sealed class WindowLayoutTests
{
    [Theory]
    [InlineData(1920, LayoutMode.Wide)]
    [InlineData(1000, LayoutMode.Wide)]
    [InlineData(999.9, LayoutMode.Medium)]
    [InlineData(760, LayoutMode.Medium)]
    [InlineData(640, LayoutMode.Medium)]
    [InlineData(639.9, LayoutMode.Narrow)]
    [InlineData(420, LayoutMode.Narrow)]
    [InlineData(380, LayoutMode.Narrow)]
    [InlineData(0, LayoutMode.Narrow)]
    public void TheWindowsOwnWidthChoosesTheLayout(double width, LayoutMode expected) =>
        Assert.Equal(expected, WindowLayout.ModeFor(width));

    [Theory]
    [InlineData(LayoutMode.Wide, 256, true, true, false)]
    [InlineData(LayoutMode.Medium, 86, false, false, false)]
    [InlineData(LayoutMode.Narrow, 0, false, false, true)]
    public void EachLayoutPlacesTheNavigationAndSidePanel(LayoutMode mode, double sidebar, bool labels, bool sidePanel, bool bottomBar)
    {
        Assert.Equal(sidebar, WindowLayout.SidebarColumn(mode));
        Assert.Equal(labels, WindowLayout.ShowsNavLabels(mode));
        Assert.Equal(sidePanel, WindowLayout.SidePanelBeside(mode));
        Assert.Equal(bottomBar, WindowLayout.ShowsBottomBar(mode));
    }

    [Fact]
    public void NarrowCardsUseTwelvePixelMarginsAndTheOthersKeepTodays()
    {
        Assert.Equal(new Thickness(14, 14, 16, 20), WindowLayout.PageMargin(LayoutMode.Wide));
        Assert.Equal(new Thickness(14, 14, 16, 20), WindowLayout.PageMargin(LayoutMode.Medium));
        Assert.Equal(new Thickness(12), WindowLayout.PageMargin(LayoutMode.Narrow));
    }

    [Fact]
    public void OnlyTheWideLayoutKeepsTheTransferScreenFixed()
    {
        Assert.True(double.IsNaN(WindowLayout.TransferHeight(LayoutMode.Wide, 700)));
        // Narrower: the screen fills the window, and scrolls once the window is shorter than its smallest usable height.
        Assert.Equal(900, WindowLayout.TransferHeight(LayoutMode.Medium, 900));
        Assert.Equal(WindowLayout.TransferMinHeight, WindowLayout.TransferHeight(LayoutMode.Narrow, 300));
    }

    [Fact]
    public void ButtonsMoveBelowTheirTextOnlyWhenNarrow()
    {
        Assert.False(WindowLayout.ButtonsBelow(LayoutMode.Wide));
        Assert.False(WindowLayout.ButtonsBelow(LayoutMode.Medium));
        Assert.True(WindowLayout.ButtonsBelow(LayoutMode.Narrow));
    }

    [Fact]
    public void TheWindowCanBeMadeSmall() => Assert.Equal((380.0, 420.0), (WindowLayout.MinWidth, WindowLayout.MinHeight));

    [Fact]
    public void ABigScreenKeepsTheUsualSize() =>
        Assert.Equal(new Size(1280, 800), WindowLayout.FitToWorkArea(new Size(1280, 800), new Rect(0, 0, 1920, 1040)));

    [Fact]
    public void ASmallScreenShrinksTheWindowToFitInside() =>
        Assert.Equal(new Size(1024, 720), WindowLayout.FitToWorkArea(new Size(1280, 800), new Rect(0, 0, 1024, 720)));

    [Fact]
    public void ATinyScreenStillGetsTheSmallestWindow() =>
        Assert.Equal(new Size(380, 420), WindowLayout.FitToWorkArea(new Size(1280, 800), new Rect(0, 0, 300, 400)));

    [Fact]
    public void AnEmptyWorkAreaLeavesTheSizeAlone() =>
        Assert.Equal(new Size(1280, 800), WindowLayout.FitToWorkArea(new Size(1280, 800), Rect.Empty));
}
