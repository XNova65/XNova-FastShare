using System.Windows;

namespace FastShare.Windows;

public enum OfferAnswer { Decline, Accept, Block }

/// <summary>One tile of an offer prompt. <paramref name="Picture"/> is the sender's preview (frozen), or null for the type icon.</summary>
public sealed record OfferTile(string Name, System.Windows.Media.ImageSource? Picture, bool Video, string? Warning);

/// <summary>What the offer prompt shows. <paramref name="BlockLabel"/> is null for a paired device, which can't be blocked.</summary>
public sealed record OfferPrompt(string Title, string Body, IReadOnlyList<OfferTile> Tiles, string? Warning, string? BlockLabel);

/// <summary>A small prompt in the screen corner that works even when the main window is closed.</summary>
public partial class PromptWindow : Window
{
    private readonly TaskCompletionSource<bool> _answer = new(TaskCreationOptions.RunContinuationsAsynchronously);

    private PromptWindow(string title, string body, string? code, string yes, string no)
    {
        InitializeComponent();
        TitleText.Text = title;
        BodyText.Text = body;
        YesButton.Content = yes;
        NoButton.Content = no;
        if (code is not null)
        {
            CodeText.Text = $"{code[..3]} {code[3..]}";
            CodeText.Visibility = Visibility.Visible;
        }
        Loaded += (_, _) =>
        {
            // Bottom-right, above the receive card if it's showing, and above any other prompt.
            var area = FastShare.Windows.Background.ScreenPlacement.WorkAreaFor(this);
            var below = ReceiveCard.VisibleHeight + Application.Current.Windows.OfType<PromptWindow>()
                .Where(other => other != this && other.IsVisible).Sum(other => other.ActualHeight);
            Left = area.Right - ActualWidth - 8;
            Top = Math.Max(area.Top, area.Bottom - ActualHeight - 8 - below);
            var ease = new System.Windows.Media.Animation.CubicEase { EasingMode = System.Windows.Media.Animation.EasingMode.EaseOut };
            Card.BeginAnimation(OpacityProperty, new System.Windows.Media.Animation.DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(200)));
            Slide.BeginAnimation(System.Windows.Media.TranslateTransform.YProperty,
                new System.Windows.Media.Animation.DoubleAnimation(28, 0, TimeSpan.FromMilliseconds(300)) { EasingFunction = ease });
        };
        Closed += (_, _) => _answer.TrySetResult(false);
    }

    /// <summary>Shows the prompt on the UI thread. No answer within the time limit counts as no.</summary>
    public static async Task<bool> AskAsync(string title, string body, string? code, string yes, string no, CancellationToken cancellationToken)
    {
        var dispatcher = Application.Current.Dispatcher;
        var window = await dispatcher.InvokeAsync(() =>
        {
            var prompt = new PromptWindow(title, body, code, yes, no);
            prompt.Show();
            return prompt;
        });
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        limit.CancelAfter(TimeSpan.FromMinutes(2));
        using var closeOnCancel = limit.Token.Register(() => dispatcher.InvokeAsync(window.Close));
        var answer = await window._answer.Task.ConfigureAwait(false);
        await dispatcher.InvokeAsync(() => { if (window.IsVisible) window.Close(); });
        return answer;
    }

    /// <summary>Asks for a short number, such as the PIN another device shows. Null means cancelled.</summary>
    public static async Task<string?> AskForNumberAsync(string title, string body, string yes, CancellationToken cancellationToken)
    {
        var dispatcher = Application.Current.Dispatcher;
        var window = await dispatcher.InvokeAsync(() =>
        {
            var prompt = new PromptWindow(title, body, null, yes, "Cancel");
            prompt.PinFrame.Visibility = Visibility.Visible;
            prompt.Loaded += (_, _) => { prompt.Activate(); prompt.PinBox.Focus(); };
            prompt.Show();
            return prompt;
        });
        var answered = await AwaitAsync(window, cancellationToken).ConfigureAwait(false);
        return answered ? await dispatcher.InvokeAsync(() => window.PinBox.Text.Trim()) : null;
    }

    private static async Task<bool> AwaitAsync(PromptWindow window, CancellationToken cancellationToken)
    {
        var dispatcher = window.Dispatcher;
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        limit.CancelAfter(TimeSpan.FromMinutes(2));
        using var closeOnCancel = limit.Token.Register(() => dispatcher.InvokeAsync(window.Close));
        var answer = await window._answer.Task.ConfigureAwait(false);
        await dispatcher.InvokeAsync(() => { if (window.IsVisible) window.Close(); });
        return answer;
    }

    /// <summary>
    /// The "wants to share" prompt (Penpot 26 · 1): tiles with the sender's previews, a warning for apps and programs, Decline /
    /// Accept, and "Decline and block" when <see cref="OfferPrompt.BlockLabel"/> is set. No answer in time counts as Decline.
    /// </summary>
    public static async Task<OfferAnswer> AskOfferAsync(OfferPrompt offer, CancellationToken cancellationToken)
    {
        var dispatcher = Application.Current.Dispatcher;
        var window = await dispatcher.InvokeAsync(() =>
        {
            var prompt = new PromptWindow(offer.Title, offer.Body, null, "Accept", "Decline");
            prompt.ShowOffer(offer);
            prompt.Show();
            return prompt;
        });
        var accepted = await AwaitAsync(window, cancellationToken).ConfigureAwait(false);
        return accepted ? OfferAnswer.Accept : window._block ? OfferAnswer.Block : OfferAnswer.Decline;
    }

    private bool _block;

    private void ShowOffer(OfferPrompt offer)
    {
        foreach (var tile in offer.Tiles.Take(4)) TilesPanel.Children.Add(Tile(tile));
        // Four tiles and three gaps fill the card exactly.
        if (TilesPanel.Children.Count > 0 && TilesPanel.Children[^1] is FrameworkElement last) last.Margin = new Thickness(0);
        TilesPanel.Visibility = TilesPanel.Children.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (offer.Warning is { } warning)
        {
            WarningText.Text = warning;
            WarningFrame.Visibility = Visibility.Visible;
        }
        // Penpot 26 · 1: Accept first on this prompt.
        System.Windows.Controls.Grid.SetColumn(YesButton, 0);
        System.Windows.Controls.Grid.SetColumn(NoButton, 2);
        if (offer.BlockLabel is { } label)
        {
            BlockLink.Inlines.Add(label);
            BlockFrame.Visibility = Visibility.Visible;
        }
    }

    private static readonly System.Windows.Media.Brush Amber = Frozen(System.Windows.Media.Color.FromRgb(0xF5, 0xA5, 0x24));
    private static readonly System.Windows.Media.Brush TileBack = Frozen(System.Windows.Media.Color.FromArgb(0x26, 0xFF, 0xFF, 0xFF));

    private static System.Windows.Media.Brush Frozen(System.Windows.Media.Color color)
    {
        var brush = new System.Windows.Media.SolidColorBrush(color);
        brush.Freeze();
        return brush;
    }

    /// <summary>One 76 px tile (four fill the card): the preview, or the file's type icon; a play mark on a video; "⚠ App" / "⚠ Program" on files that run.</summary>
    private static UIElement Tile(OfferTile tile)
    {
        const double size = 76;
        var grid = new System.Windows.Controls.Grid { Width = size, Height = size };
        var image = new System.Windows.Controls.Image
        {
            Source = tile.Picture ?? Ui.FileIcons.Draw(tile.Name, 128),
            Stretch = tile.Picture is null ? System.Windows.Media.Stretch.Uniform : System.Windows.Media.Stretch.UniformToFill,
        };
        grid.Children.Add(image);
        if (tile.Picture is not null && tile.Video)
        {
            var mark = new System.Windows.Controls.Border
            {
                Width = 24, Height = 24, CornerRadius = new CornerRadius(12),
                Background = Frozen(System.Windows.Media.Color.FromArgb(0x8C, 0, 0, 0)),
                HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
                Child = new System.Windows.Shapes.Path
                {
                    Data = System.Windows.Media.Geometry.Parse("M0,0 L8,5 L0,10 Z"), Fill = System.Windows.Media.Brushes.White,
                    HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(2, 0, 0, 0),
                },
            };
            grid.Children.Add(mark);
        }
        if (tile.Warning is { } warning)
        {
            grid.Children.Add(new System.Windows.Controls.Border
            {
                Background = Amber, Height = 18, VerticalAlignment = VerticalAlignment.Bottom,
                Child = new System.Windows.Controls.TextBlock
                {
                    Text = "⚠ " + warning, FontSize = 10, FontWeight = FontWeights.Bold,
                    Foreground = Frozen(System.Windows.Media.Color.FromRgb(0x1A, 0x14, 0x05)),
                    HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
                },
            });
        }
        return new System.Windows.Controls.Border
        {
            Width = size, Height = size, CornerRadius = new CornerRadius(12), Background = TileBack, Margin = new Thickness(0, 0, 8, 0),
            ClipToBounds = true, Child = grid, ToolTip = tile.Name,
            // Rounded corners for the picture too.
            Clip = new System.Windows.Media.RectangleGeometry(new Rect(0, 0, size, size), 12, 12),
        };
    }

    private void Block_Click(object sender, RoutedEventArgs e)
    {
        _block = true;
        _answer.TrySetResult(false);
    }

    private void Yes_Click(object sender, RoutedEventArgs e) => _answer.TrySetResult(true);

    private void No_Click(object sender, RoutedEventArgs e) => _answer.TrySetResult(false);
}
