namespace FastShare.Windows.Networking;

/// <summary>
/// Files added while a send is running. They wait here and go to the same devices as a new send right after the current one
/// ends well; the files already being sent are never touched. This only decides what goes next, the sending is done elsewhere.
/// </summary>
public sealed class AddedFiles<TFile, TDevice>(IEqualityComparer<TFile> comparer)
{
    /// <summary>
    /// A follow-up: send Files to Devices now, and that send is the running one from here on. Otherwise nothing more is
    /// sent, and Files is what did not reach every device, to try again (empty when all of it did).
    /// </summary>
    public sealed record Next(bool IsFollowUp, IReadOnlyList<TFile> Files, IReadOnlyList<TDevice> Devices);

    private readonly object _gate = new();
    private IReadOnlyList<TDevice>? _devices;
    private IReadOnlyList<TFile> _running = [];
    private List<TFile> _queue = [];
    // Files of earlier parts of this send that a device did not get.
    private IReadOnlyList<TFile> _owed = [];

    public bool Running { get { lock (_gate) return _devices is not null; } }

    /// <summary>How many files go next.</summary>
    public int Waiting { get { lock (_gate) return _queue.Count; } }

    public void Begin(IReadOnlyList<TFile> files, IReadOnlyList<TDevice> to)
    {
        lock (_gate)
        {
            _devices = to;
            _running = files;
            _queue = [];
            _owed = [];
        }
    }

    /// <summary>Queues the files that are not yet in the send or the queue, and says which. Null when no send is running: a normal selection.</summary>
    public IReadOnlyList<TFile>? Add(IEnumerable<TFile> files)
    {
        lock (_gate)
        {
            if (_devices is null) return null;
            var known = new HashSet<TFile>(_running.Concat(_queue), comparer);
            var queued = files.Where(known.Add).ToList();
            _queue.AddRange(queued);
            return queued;
        }
    }

    /// <summary>The running send ended: <paramref name="done"/> are the devices that have all of it. Null when none was running.</summary>
    public Next? Finish(IReadOnlyCollection<TDevice> done, bool stopped)
    {
        lock (_gate)
        {
            if (_devices is not { } targets) return null;
            var reached = targets.Where(done.Contains).ToList();
            var all = reached.Count == targets.Count;
            var next = _queue;
            _queue = [];
            if (next.Count > 0 && reached.Count > 0 && !stopped)
            {
                if (!all) _owed = _owed.Concat(_running).Concat(next).Distinct(comparer).ToList();
                _devices = reached;
                _running = next;
                return new Next(true, next, reached);
            }
            var left = _owed.Concat(all ? [] : _running).Concat(next).Distinct(comparer).ToList();
            _devices = null;
            _running = [];
            _owed = [];
            return new Next(false, left, []);
        }
    }
}
