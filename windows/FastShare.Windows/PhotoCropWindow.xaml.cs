using System.Windows;
using System.Windows.Input;
using System.Windows.Media.Imaging;
using FastShare.Windows.Ui;

namespace FastShare.Windows;

/// <summary>Lets the person move and zoom a picture inside a circle, so they see how it will look and can line up their face.</summary>
public partial class PhotoCropWindow : Window
{
    private const double WindowSize = 360;
    private readonly BitmapSource _source;
    private double _zoom = 1, _moveX, _moveY;
    private Point _dragFrom;
    private bool _dragging;

    /// <summary>The square the person chose, in picture pixels, once they pressed Use photo.</summary>
    public CropRegion? Result { get; private set; }

    public BitmapSource Source => _source;

    public PhotoCropWindow(BitmapSource source)
    {
        InitializeComponent();
        _source = source;
        Picture.Source = source;
    }

    private void Apply()
    {
        // The slider reports its first value while the window is still being built, before the picture is set.
        if (_source is null) return;
        (_moveX, _moveY) = PhotoCrop.ClampMove(_source.PixelWidth, _source.PixelHeight, WindowSize, _zoom, _moveX, _moveY);
        ZoomTransform.ScaleX = ZoomTransform.ScaleY = _zoom;
        MoveTransform.X = _moveX;
        MoveTransform.Y = _moveY;
    }

    private void Window_MouseDown(object sender, MouseButtonEventArgs e)
    {
        _dragging = true;
        _dragFrom = e.GetPosition(Window);
        Window.CaptureMouse();
    }

    private void Window_MouseMove(object sender, MouseEventArgs e)
    {
        if (!_dragging) return;
        var at = e.GetPosition(Window);
        _moveX += at.X - _dragFrom.X;
        _moveY += at.Y - _dragFrom.Y;
        _dragFrom = at;
        Apply();
    }

    private void Window_MouseUp(object sender, MouseButtonEventArgs e)
    {
        _dragging = false;
        Window.ReleaseMouseCapture();
    }

    private void Window_MouseWheel(object sender, MouseWheelEventArgs e) =>
        ZoomSlider.Value = Math.Clamp(ZoomSlider.Value + e.Delta / 600.0, 1, PhotoCrop.MaxZoom);

    private void ZoomSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        _zoom = e.NewValue;
        Apply();
    }

    private void Use_Click(object sender, RoutedEventArgs e)
    {
        Result = PhotoCrop.Region(_source.PixelWidth, _source.PixelHeight, WindowSize, _zoom, _moveX, _moveY);
        DialogResult = true;
    }

    private void Cancel_Click(object sender, RoutedEventArgs e) => DialogResult = false;
}
