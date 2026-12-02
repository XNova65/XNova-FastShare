using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Path = System.Windows.Shapes.Path;
using Ellipse = System.Windows.Shapes.Ellipse;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

/// <summary>The Nearby tiles draw a picked device's violet ring and check, and a sending device's own green ring.</summary>
public sealed class MultiSendTileTests
{
    private static DeviceRow Row(string fingerprint) =>
        new(new NearbyPeer("id-" + fingerprint, "Pixel", "192.168.1.20", 39770, new string('a', 32), fingerprint), "Pixel", "Nearby", Brushes.White);

    private static void OnUiThread(Action action)
    {
        Exception? failure = null;
        var thread = new Thread(() => { try { action(); } catch (Exception error) { failure = error; } });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
    }

    private static List<T> Find<T>(DependencyObject root) where T : DependencyObject
    {
        var found = new List<T>();
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
        {
            var child = VisualTreeHelper.GetChild(root, i);
            if (child is T match) found.Add(match);
            found.AddRange(Find<T>(child));
        }
        return found;
    }

    /// <summary>The real tile template, with the window's theme, shown off screen.</summary>
    private static void Tile(DeviceRow row, Action<FrameworkElement> check)
    {
        var main = new MainWindow();
        var list = new ItemsControl { ItemTemplate = ((ItemsControl)main.FindName("PeerDevices")).ItemTemplate, ItemsSource = new[] { row } };
        var window = new Window { Resources = main.Resources, Content = list, Width = 300, Height = 300, Left = -10_000, Top = -10_000,
            ShowInTaskbar = false, ShowActivated = false, WindowStyle = WindowStyle.None };
        window.Show();
        window.UpdateLayout();
        try { check(list); }
        finally { window.Close(); }
    }

    [Fact]
    public void APickedTileShowsItsVioletRingAndCheck() => OnUiThread(() =>
    {
        Tile(Row("fp1") with { Picked = true, Picking = true }, tile =>
        {
        Assert.Contains(Find<Ellipse>(tile), ring => ring.IsVisible && ring.Stroke is SolidColorBrush { Color: var c } && c == Color.FromRgb(0xB9, 0xA7, 0xFF));
        var tick = Find<Border>(tile).Single(border => border.Name == "Tick");
        Assert.Equal(1, tick.Opacity);
        Assert.True(Find<Path>(tick).Single().IsVisible);
        });
    });

    [Fact]
    public void ASendingTileFillsItsGreenRingAndHidesTheTick() => OnUiThread(() =>
    {
        Tile(Row("fp2") with { Ring = 0.4, Subtitle = "40%" }, tile =>
        {
        Assert.Contains(Find<Path>(tile), arc => arc.IsVisible && arc.Stroke is SolidColorBrush { Color: var c } && c == Color.FromRgb(0x7E, 0xE2, 0xA8) && !arc.Data.IsEmpty());
        Assert.False(Find<Border>(tile).Single(border => border.Name == "Tick").IsVisible);
        });
    });

    [Fact]
    public void AnUnchosenTileFadesBackWhileSendingToSeveral() => OnUiThread(() =>
    {
        Tile(Row("fp3") with { Dimmed = true }, tile =>
        {
            var button = Find<Button>(tile).Single();
            button.BeginAnimation(UIElement.OpacityProperty, null); // the appear fade; it lets go of Opacity when it ends
            Assert.Equal(0.35, button.Opacity, 3);
        });
    });
}
