using System.Windows;

namespace FastShare.Windows;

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

    private void Yes_Click(object sender, RoutedEventArgs e) => _answer.TrySetResult(true);

    private void No_Click(object sender, RoutedEventArgs e) => _answer.TrySetResult(false);
}
