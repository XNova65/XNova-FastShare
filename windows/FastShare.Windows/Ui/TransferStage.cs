using System.Windows;
using System.Windows.Media;

namespace FastShare.Windows.Ui;

/// <summary>
/// The phone's transfer effect on the PC (Penpot: "Effects · send and receive", board 30): grains of light in a circle
/// around the file, leaving the ring's edge when sending and coming in from every side when receiving, and a progress
/// ring around a file that has no picture of its own. How many grains appear each second follows the real speed, so
/// when the transfer stalls, so do they. The numbers match DevelopScreen.kt's Grains on the phone.
/// </summary>
internal sealed class TransferStage : FrameworkElement
{
    private sealed class Grain
    {
        public double Angle, Distance, Outward, Turn, Life = 1, Size;
    }

    private static readonly Color Accent = Color.FromRgb(0xC7, 0x9B, 0xFF);
    private static readonly Pen Track = Frozen(new Pen(new SolidColorBrush(Color.FromArgb(0x2E, 0xC7, 0x9B, 0xFF)), 6));
    private static readonly Pen Arc = Frozen(new Pen(new SolidColorBrush(Color.FromRgb(0xE9, 0xE4, 0xF7)), 6) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round });
    private static readonly Brush[] Alpha = Enumerable.Range(0, 11).Select(i => (Brush)Frozen(new SolidColorBrush(Color.FromArgb((byte)(i * 23), Accent.R, Accent.G, Accent.B)))).ToArray();

    private readonly List<Grain> _grains = new(220);
    private readonly Random _random = new();
    private TimeSpan _last;
    private double _owed;
    private bool _running;

    private double _progress;

    /// <summary>0..1: how much of the current file has moved. Redrawn at once when no animation is running.</summary>
    public double Progress
    {
        get => _progress;
        set { _progress = value; if (!_running) InvalidateVisual(); }
    }

    /// <summary>The live speed; it sets how many grains appear.</summary>
    public long BytesPerSecond { get; set; }

    public bool Receiving { get; set; }

    /// <summary>Draw the progress ring (a file shown as an icon), or only the grains (a file shown as its picture).</summary>
    public bool ShowRing { get; set; } = true;

    /// <summary>The ring's radius; grains start just outside it.</summary>
    public double RingRadius { get; set; } = 105;

    public void Start()
    {
        if (_running || !SystemParameters.ClientAreaAnimation) return;
        _running = true;
        _last = TimeSpan.Zero;
        CompositionTarget.Rendering += OnFrame;
    }

    public void Stop()
    {
        if (!_running) return;
        _running = false;
        CompositionTarget.Rendering -= OnFrame;
        _grains.Clear();
        InvalidateVisual();
    }

    private void OnFrame(object? sender, EventArgs e)
    {
        var now = ((RenderingEventArgs)e).RenderingTime;
        if (now == _last) return;
        var dt = _last == TimeSpan.Zero ? 0.016 : Math.Min(0.05, (now - _last).TotalSeconds);
        _last = now;
        var edge = RingRadius + 6;
        _owed += Math.Clamp(BytesPerSecond / 1e6 * 1.6, 0, 140) * dt;
        while (_owed >= 1 && _grains.Count < 220)
        {
            _owed -= 1;
            _grains.Add(Receiving
                ? new Grain { Angle = _random.NextDouble() * Math.PI * 2, Distance = edge + 90 + _random.NextDouble() * 50,
                              Outward = -(55 + _random.NextDouble() * 45), Turn = (_random.NextDouble() - 0.5) * 0.5, Size = 1.5 + _random.NextDouble() * 2.5 }
                : new Grain { Angle = _random.NextDouble() * Math.PI * 2, Distance = edge + _random.NextDouble() * 6,
                              Outward = 30 + _random.NextDouble() * 45, Turn = (_random.NextDouble() - 0.5) * 0.5, Size = 1.5 + _random.NextDouble() * 2.5 });
        }
        if (_owed > 1) _owed = 1;
        for (var i = _grains.Count - 1; i >= 0; i--)
        {
            var g = _grains[i];
            g.Distance += g.Outward * dt;
            g.Angle += g.Turn * dt;
            g.Life -= dt * (Receiving ? 0.55 : 0.75);
            if (g.Life <= 0 || (Receiving && g.Distance <= edge)) _grains.RemoveAt(i);
        }
        InvalidateVisual();
    }

    protected override void OnRender(DrawingContext dc)
    {
        var c = new Point(ActualWidth / 2, ActualHeight / 2);
        foreach (var g in _grains)
        {
            var brush = Alpha[(int)Math.Round(Math.Clamp(g.Life * 0.9, 0, 1) * 10)];
            dc.DrawEllipse(brush, null, new Point(c.X + Math.Cos(g.Angle) * g.Distance, c.Y + Math.Sin(g.Angle) * g.Distance), g.Size, g.Size);
        }
        if (!ShowRing) return;
        dc.DrawEllipse(null, Track, c, RingRadius, RingRadius);
        var p = Math.Clamp(Progress, 0, 1);
        if (p <= 0) return;
        if (p >= 0.999) { dc.DrawEllipse(null, Arc, c, RingRadius, RingRadius); return; }
        var start = -Math.PI / 2;
        var end = start + p * Math.PI * 2;
        var arc = new StreamGeometry();
        using (var g = arc.Open())
        {
            g.BeginFigure(new Point(c.X + RingRadius * Math.Cos(start), c.Y + RingRadius * Math.Sin(start)), false, false);
            g.ArcTo(new Point(c.X + RingRadius * Math.Cos(end), c.Y + RingRadius * Math.Sin(end)), new Size(RingRadius, RingRadius), 0, p > 0.5, SweepDirection.Clockwise, true, false);
        }
        arc.Freeze();
        dc.DrawGeometry(null, Arc, arc);
    }

    private static T Frozen<T>(T item) where T : Freezable { item.Freeze(); return item; }
}
