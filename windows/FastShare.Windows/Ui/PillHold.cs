namespace FastShare.Windows.Ui;

/// <summary>
/// When the corner receive pill may turn into the saved card. A small file arrives in well under a second, so without
/// this the pill only flashes: once it appears it stays for at least <see cref="Minimum"/>, its liquid filling up, and
/// only then does the saved card come. A stop or failure is never held back, and a new receive starting in the
/// meantime drops the held saved card and starts its own clock.
/// </summary>
internal sealed class PillHold
{
    /// <summary>The least time the pill stays on screen once it has appeared.</summary>
    public static readonly TimeSpan Minimum = TimeSpan.FromSeconds(1.2);

    private DateTime? _shownAt;

    /// <summary>Counts the pills shown; a held saved card belongs to the round it was held in.</summary>
    public int Round { get; private set; }

    /// <summary>True while the files are all in and the saved card is waiting for the pill's time to run out.</summary>
    public bool Finishing { get; private set; }

    /// <summary>The pill's X may stop the receive: false once the files are all in.</summary>
    public bool CanStop => _shownAt is not null && !Finishing;

    /// <summary>The pill appeared for a new receive at [now].</summary>
    public void Shown(DateTime now)
    {
        Round++;
        _shownAt = now;
        Finishing = false;
    }

    /// <summary>
    /// The files are all in at [now]: how long the saved card waits. Zero when no pill is up or it has been up long
    /// enough; otherwise the hold starts and <see cref="Settled"/> ends it.
    /// </summary>
    public TimeSpan Finished(DateTime now)
    {
        if (_shownAt is not { } shownAt) return TimeSpan.Zero;
        var wait = Minimum - (now - shownAt);
        if (wait <= TimeSpan.Zero)
        {
            _shownAt = null;
            Finishing = false;
            return TimeSpan.Zero;
        }
        Finishing = true;
        return wait;
    }

    /// <summary>The hold from [round] ran out: true when its saved card should show (no newer receive replaced it).</summary>
    public bool Settled(int round)
    {
        if (round != Round || !Finishing) return false;
        Finishing = false;
        _shownAt = null;
        return true;
    }

    /// <summary>
    /// The pill's X was pressed: true when the receive should be stopped (it then ends like <see cref="Stopped"/>);
    /// false once the files are all in, so the held saved card still comes.
    /// </summary>
    public bool TryStop()
    {
        if (!CanStop) return false;
        Stopped();
        return true;
    }

    /// <summary>The receive stopped or failed: it shows at once, and nothing is left held.</summary>
    public void Stopped()
    {
        _shownAt = null;
        Finishing = false;
    }

    /// <summary>How long the liquid takes to reach full during a hold of [wait], leaving the full pill a moment on screen.</summary>
    public static TimeSpan FillTime(TimeSpan wait)
    {
        var fill = wait - TimeSpan.FromMilliseconds(300);
        if (fill < TimeSpan.FromMilliseconds(240)) fill = TimeSpan.FromMilliseconds(240);
        return fill > wait ? wait : fill;
    }
}
