using System.Windows;
using System.Windows.Media;
using Forms = System.Windows.Forms;

namespace FastShare.Windows.Background;

/// <summary>Where corner cards go: the work area of the monitor the pointer is on, in WPF units.</summary>
public static class ScreenPlacement
{
    public static Rect WorkAreaFor(Visual window)
    {
        var screen = Forms.Screen.FromPoint(Forms.Cursor.Position).WorkingArea;
        // Convert from that monitor's pixels to WPF units, so scaling like 125% or 150% lines up.
        var toDip = PresentationSource.FromVisual(window)?.CompositionTarget?.TransformFromDevice ?? Matrix.Identity;
        var topLeft = toDip.Transform(new Point(screen.Left, screen.Top));
        var bottomRight = toDip.Transform(new Point(screen.Right, screen.Bottom));
        return new Rect(topLeft, bottomRight);
    }
}
