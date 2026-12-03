using System.Windows;

namespace FastShare.Windows.Ui;

/// <summary>How the main window is laid out at its current width.</summary>
public enum LayoutMode
{
    /// <summary>1000 and wider: the sidebar with labels, the preview beside the page (the original layout).</summary>
    Wide,
    /// <summary>640 to 999: a 72-wide icon rail; the preview panel is hidden.</summary>
    Medium,
    /// <summary>Under 640: one column, the four pages in a bar at the bottom.</summary>
    Narrow,
}

/// <summary>
/// The main window resizes freely, like a web browser. The layout follows the window's own width in WPF units
/// (device-independent, so it is the same at 100% and 300% display scaling).
/// </summary>
public static class WindowLayout
{
    public const double WideFrom = 1000, MediumFrom = 640;
    public const double MinWidth = 380, MinHeight = 420;

    /// <summary>Below this height the transfer screen scrolls instead of squeezing its picture to nothing.</summary>
    public const double TransferMinHeight = 440;

    public static LayoutMode ModeFor(double width) =>
        width >= WideFrom ? LayoutMode.Wide : width >= MediumFrom ? LayoutMode.Medium : LayoutMode.Narrow;

    /// <summary>The left column: the 242-wide sidebar or the 72-wide rail, each with its 14 margin; none when narrow.</summary>
    public static double SidebarColumn(LayoutMode mode) => mode switch { LayoutMode.Wide => 256, LayoutMode.Medium => 86, _ => 0 };

    public static bool ShowsNavLabels(LayoutMode mode) => mode == LayoutMode.Wide;

    /// <summary>The preview and the list of moving files sit beside the page only when there's room.</summary>
    public static bool SidePanelBeside(LayoutMode mode) => mode == LayoutMode.Wide;

    public static bool ShowsBottomBar(LayoutMode mode) => mode == LayoutMode.Narrow;

    /// <summary>Buttons beside a setting's text go under it, so neither is cut off.</summary>
    public static bool ButtonsBelow(LayoutMode mode) => mode == LayoutMode.Narrow;

    /// <summary>Space around each page's cards: today's in the wide and medium layouts, 12 all round when narrow.</summary>
    public static Thickness PageMargin(LayoutMode mode) => mode == LayoutMode.Narrow ? new Thickness(12) : new Thickness(14, 14, 16, 20);

    /// <summary>
    /// The transfer screen's height: free (NaN) when wide, as before; otherwise it fills the window, but never gets
    /// shorter than <see cref="TransferMinHeight"/>, so a short window scrolls to the Cancel button.
    /// </summary>
    public static double TransferHeight(LayoutMode mode, double viewport) =>
        mode == LayoutMode.Wide ? double.NaN : Math.Max(viewport, TransferMinHeight);

    /// <summary>The window's opening size: the usual size, made smaller to fit inside the screen, never below the minimum.</summary>
    public static Size FitToWorkArea(Size desired, Rect workArea)
    {
        if (workArea.IsEmpty || workArea.Width <= 0 || workArea.Height <= 0) return desired;
        return new Size(Math.Max(MinWidth, Math.Min(desired.Width, workArea.Width)), Math.Max(MinHeight, Math.Min(desired.Height, workArea.Height)));
    }
}
