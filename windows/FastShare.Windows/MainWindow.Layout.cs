using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using FastShare.Windows.Ui;

namespace FastShare.Windows;

/// <summary>
/// The window resizes freely: wide keeps the sidebar and the preview beside the page, medium turns the sidebar into
/// an icon rail, narrow puts the pages in a bar at the bottom (Ui/WindowLayout.cs decides which).
/// </summary>
public partial class MainWindow
{
    private LayoutMode _layout = LayoutMode.Wide;
    private readonly Dictionary<FrameworkElement, (Dock Dock, Thickness Margin, HorizontalAlignment Align)> _besideText = [];

    /// <summary>The layout the window is showing now.</summary>
    internal LayoutMode Layout => _layout;

    /// <summary>Opens no bigger than the screen, then follows the window's width while it's dragged or snapped.</summary>
    private void SetUpLayout()
    {
        var fit = WindowLayout.FitToWorkArea(new Size(Width, Height), SystemParameters.WorkArea);
        Width = fit.Width;
        Height = fit.Height;
        SizeChanged += (_, e) =>
        {
            var mode = WindowLayout.ModeFor(e.NewSize.Width);
            if (mode != _layout) ApplyLayout(mode);
        };
        TransferView.SizeChanged += (_, _) => FitTransfer();
    }

    private void ApplyLayout(LayoutMode mode)
    {
        _layout = mode;
        var wide = mode == LayoutMode.Wide;
        var narrow = mode == LayoutMode.Narrow;

        // Navigation: the sidebar, the icon rail, or the bottom bar.
        SidebarColumn.Width = new GridLength(WindowLayout.SidebarColumn(mode));
        Sidebar.Visibility = narrow ? Visibility.Collapsed : Visibility.Visible;
        BottomBar.Visibility = WindowLayout.ShowsBottomBar(mode) ? Visibility.Visible : Visibility.Collapsed;
        var labels = WindowLayout.ShowsNavLabels(mode);
        var shown = labels ? Visibility.Visible : Visibility.Collapsed;
        var align = labels ? HorizontalAlignment.Stretch : HorizontalAlignment.Center;
        Sidebar.Padding = labels ? new Thickness(12, 20, 12, 18) : new Thickness(10, 20, 10, 18);
        SidebarHeader.Margin = labels ? new Thickness(10, 0, 0, 22) : new Thickness(0, 0, 0, 22);
        SidebarHeader.HorizontalAlignment = align;
        SidebarLogo.Margin = labels ? new Thickness(0, 0, 10, 0) : new Thickness(0);
        SidebarTitle.Visibility = shown;
        SidebarFooter.Margin = labels ? new Thickness(10, 0, 0, 0) : new Thickness(0);
        SidebarFooter.HorizontalAlignment = align;
        ReadyText.Visibility = shown;
        VisibleAsText.Visibility = shown;
        foreach (var nav in new[] { SendNav, HistoryNav, DevicesNav, SettingsNav })
        {
            if (nav.Content is not StackPanel content) continue;
            content.HorizontalAlignment = align;
            content.Children[^1].Visibility = shown;
            nav.ToolTip = labels ? null : AutomationProperties.GetName(nav);
        }

        // Pages: today's margins, 12 all round when narrow.
        var margin = WindowLayout.PageMargin(mode);
        foreach (var page in new[] { SendPage, HistoryPage, DevicesPage, SettingsPage })
            if (page.Content is FrameworkElement content) content.Margin = margin;
        if (DoneView.Content is FrameworkElement done) done.Margin = narrow ? margin : new Thickness(14, 18, 16, 20);

        // The transfer screen: fixed as before when wide; otherwise its picture shrinks and a short window scrolls.
        TransferGrid.Margin = narrow ? margin : new Thickness(14, 14, 16, 14);
        TransferCard.Padding = narrow ? new Thickness(16, 20, 16, 20) : new Thickness(28, 24, 28, 24);
        TransferView.VerticalScrollBarVisibility = wide ? ScrollBarVisibility.Disabled : ScrollBarVisibility.Auto;
        NowStageBox.Stretch = wide ? System.Windows.Media.Stretch.None : System.Windows.Media.Stretch.Uniform;
        FitTransfer();

        // Buttons beside a setting's text go under it when narrow, so neither gets cut off.
        var below = WindowLayout.ButtonsBelow(mode);
        foreach (var element in new FrameworkElement[] { HistoryDownloadsButton, SaveFolderButtons, WallpaperButtons, UpdateButtons, RepoButton, OwnPhotoButtons, SaveNameButton, DeviceNameResetButton, AddFolderButton })
            Restack(element, below ? Dock.Bottom : null, new Thickness(0, 10, 0, 0));
        foreach (var code in new FrameworkElement[] { TurboSendQrFrame, TurboReceiveQrFrame })
        {
            Restack(code, below ? Dock.Top : null, new Thickness(0));
            if (code.Parent is DockPanel { Children.Count: > 1 } panel && panel.Children[1] is FrameworkElement text)
                text.Margin = below ? new Thickness(0, 12, 0, 0) : new Thickness(16, 0, 0, 0);
        }

        UpdatePreview();
    }

    /// <summary>Moves an element to another side of its DockPanel (null puts it back where the XAML has it).</summary>
    private void Restack(FrameworkElement element, Dock? dock, Thickness margin)
    {
        if (!_besideText.TryGetValue(element, out var original))
            _besideText[element] = original = (DockPanel.GetDock(element), element.Margin, element.HorizontalAlignment);
        DockPanel.SetDock(element, dock ?? original.Dock);
        element.Margin = dock is null ? original.Margin : margin;
        element.HorizontalAlignment = dock is null ? original.Align : HorizontalAlignment.Left;
    }

    /// <summary>Narrower than wide, the transfer screen fills the window, down to the height where it starts to scroll.</summary>
    private void FitTransfer()
    {
        var spare = TransferView.ActualHeight - TransferGrid.Margin.Top - TransferGrid.Margin.Bottom;
        TransferGrid.Height = WindowLayout.TransferHeight(_layout, Math.Max(0, spare));
    }

    /// <summary>A bottom-bar button opens its page by checking the matching sidebar item.</summary>
    private void BarButton_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is RadioButton nav) nav.IsChecked = true;
    }
}
