using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Path = System.Windows.Shapes.Path;
using Ellipse = System.Windows.Shapes.Ellipse;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

/// <summary>The Nearby tiles draw a picked device's violet ring and check, and a sending device's own green ring.</summary>
// Windows are opened one test at a time: loading the same XAML on several threads at once can fail inside WPF.
[Collection("MainWindow")]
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

    /// <summary>Screen readers and UI automation hear "Send to (device)" for the tile's button, not an empty name.</summary>
    [Fact]
    public void TheTilesSendButtonSaysWhoItSendsTo() => OnUiThread(() =>
    {
        Tile(Row("fp1"), tile =>
        {
            var button = Find<Button>(tile).Single(b => b.Name == "Tile");
            var name = System.Windows.Automation.Peers.UIElementAutomationPeer.CreatePeerForElement(button).GetName();
            Assert.Equal($"Send to {((DeviceRow)button.Tag).Title}", name);
        });
    });

    [Fact]
    public void APickedTileShowsItsVioletRingAndCheck() => OnUiThread(() =>
    {
        Tile(Row("fp1") with { Look = new TileLook { Picked = true, Picking = true } }, tile =>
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
        Tile(Row("fp2") with { Look = new TileLook { Ring = 0.4, Label = "40%" } }, tile =>
        {
        Assert.Contains(Find<Path>(tile), arc => arc.IsVisible && arc.Stroke is SolidColorBrush { Color: var c } && c == Color.FromRgb(0x7E, 0xE2, 0xA8) && !arc.Data.IsEmpty());
        Assert.False(Find<Border>(tile).Single(border => border.Name == "Tick").IsVisible);
        });
    });

    [Fact]
    public void AnUnchosenTileFadesBackWhileSendingToSeveral() => OnUiThread(() =>
    {
        Tile(Row("fp3") with { Look = new TileLook { Dimmed = true } }, tile =>
        {
            var button = Find<Button>(tile).Single();
            button.BeginAnimation(UIElement.OpacityProperty, null); // the appear fade; it lets go of Opacity when it ends
            Assert.Equal(0.35, button.Opacity, 3);
        });
    });

    [Fact]
    public void ProgressUpdatesTheSameTileAndTheAppearAnimationRunsOnlyOnce() => OnUiThread(() =>
    {
        var main = new MainWindow();
        var peers = (ItemsControl)main.FindName("PeerDevices");
        main.ShowRows([Row("fp1"), Row("fp2")]);
        var list = new ItemsControl { ItemTemplate = peers.ItemTemplate, ItemsSource = peers.ItemsSource };
        var window = new Window { Resources = main.Resources, Content = list, Width = 300, Height = 300, Left = -10_000, Top = -10_000,
            ShowInTaskbar = false, ShowActivated = false, WindowStyle = WindowStyle.None };
        window.Show();
        Pump();
        try
        {
            var tiles = Find<Button>(list);
            var rows = list.Items.Cast<DeviceRow>().ToList();
            Assert.Equal(2, tiles.Count);
            Assert.All(tiles, tile => Assert.IsType<TranslateTransform>(tile.RenderTransform)); // each rose in

            // One of the two is sent to: its ring and label move, the other fades back, and no tile is rebuilt.
            main.ShowSeveralProgress("fp1", DeviceProgress.Sending(0.25));
            main.ShowSeveralProgress("fp1", DeviceProgress.Sending(0.5));
            main.ShowRows([Row("fp1"), Row("fp2")]);
            Pump();
            Assert.All(rows.Zip(list.Items.Cast<DeviceRow>()), pair => Assert.Same(pair.First, pair.Second));
            Assert.All(tiles.Zip(Find<Button>(list)), pair => Assert.Same(pair.First, pair.Second));
            Assert.Contains(Find<TextBlock>(tiles[0]), text => text.IsVisible && text.Text == "50%");
            Assert.DoesNotContain(Find<TextBlock>(tiles[0]), text => text.IsVisible && text.Text == "Nearby");
            Assert.Equal(0.5, rows[0].Look.Ring);
            Assert.True(rows[1].Look.Dimmed);

            // A device that changes place in the list has its tile loaded again: it must not rise in a second time.
            foreach (var tile in tiles) tile.RenderTransform = Transform.Identity;
            main.ShowRows([Row("fp2"), Row("fp1")]);
            Pump();
            Assert.Equal(["fp2", "fp1"], list.Items.Cast<DeviceRow>().Select(row => row.Peer.CertificateFingerprint));
            Assert.All(Find<Button>(list), tile => Assert.IsNotType<TranslateTransform>(tile.RenderTransform));
        }
        finally { window.Close(); }
    });

    /// <summary>Lets layout, bindings and Loaded handlers run.</summary>
    private static void Pump() => System.Windows.Threading.Dispatcher.CurrentDispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.ApplicationIdle);
}
