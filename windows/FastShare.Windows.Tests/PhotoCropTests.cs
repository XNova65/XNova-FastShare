using FastShare.Windows.Ui;

namespace FastShare.Windows.Tests;

public class PhotoCropTests
{
    [Fact]
    public void WithoutZoomOrMoveTheMiddleSquareOfALandscapePictureIsShown()
    {
        // 400x200 picture in a 100 px window: the shorter side fills the window, so the square is 200 wide, centred.
        var region = PhotoCrop.Region(400, 200, 100, 1, 0, 0);
        Assert.Equal(200, region.Side, 3);
        Assert.Equal(100, region.Left, 3);
        Assert.Equal(0, region.Top, 3);
    }

    [Fact]
    public void ZoomingInShowsASmallerPartOfThePicture()
    {
        var region = PhotoCrop.Region(400, 200, 100, 2, 0, 0);
        Assert.Equal(100, region.Side, 3);
        Assert.Equal(150, region.Left, 3);
        Assert.Equal(50, region.Top, 3);
    }

    [Fact]
    public void DraggingThePictureRightRevealsMoreOfItsLeftSide()
    {
        var still = PhotoCrop.Region(400, 200, 100, 1, 0, 0);
        var dragged = PhotoCrop.Region(400, 200, 100, 1, 20, 0);
        Assert.True(dragged.Left < still.Left);
        Assert.Equal(still.Top, dragged.Top, 3);
    }

    [Fact]
    public void ALandscapePictureCanOnlyMoveSidewaysUntilItIsZoomed()
    {
        var (x, y) = PhotoCrop.MaxMove(400, 200, 100, 1);
        Assert.Equal(50, x, 3);
        Assert.Equal(0, y, 3);
        var (zoomedX, zoomedY) = PhotoCrop.MaxMove(400, 200, 100, 2);
        Assert.Equal(150, zoomedX, 3);
        Assert.Equal(50, zoomedY, 3);
    }

    [Fact]
    public void NoMoveOrZoomCanShowEmptySpaceOutsideThePicture()
    {
        var random = new Random(3);
        for (var i = 0; i < 2000; i++)
        {
            var width = 100 + random.Next(3000);
            var height = 100 + random.Next(3000);
            var window = 100 + random.Next(900);
            var zoom = 1 + random.NextDouble() * (PhotoCrop.MaxZoom - 1);
            var (moveX, moveY) = PhotoCrop.ClampMove(width, height, window, zoom, (random.NextDouble() - 0.5) * 20_000, (random.NextDouble() - 0.5) * 20_000);
            var region = PhotoCrop.Region(width, height, window, zoom, moveX, moveY);
            Assert.True(region.Left >= -0.01 && region.Top >= -0.01, $"corner for {width}x{height}");
            Assert.True(region.Left + region.Side <= width + 0.01 && region.Top + region.Side <= height + 0.01, $"far corner for {width}x{height}");
        }
    }
}
