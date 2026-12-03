using System.IO;
using System.IO.Pipes;

namespace FastShare.Windows.Background;

/// <summary>
/// Files sent from the right-click menu: choose a device in the window, send now, add to the send already going to that
/// device, or wait for the send in progress (to another device) to finish first.
/// </summary>
public enum ShellPick { Choose, SendNow, AddToRunning, Hold }

/// <summary>
/// "Send with FastShare ›" in File Explorer's right-click menu, for files and folders: a submenu of your paired devices
/// (sent to most recently first), "Anyone nearby…" and "Open FastShare". Also FastShare in the "Send to" menu. Registered
/// for the current user only (no admin rights), refreshed at each start so it follows the app if it moves, and again when
/// pairing or the order changes.
/// </summary>
public static class ShellMenu
{
    private static readonly object WriteGate = new();
    private static string? _written;

    /// <summary>Brings the menus in line with the setting, the paired devices and History. Safe to call from any thread.</summary>
    public static void Update(BackgroundHost host)
    {
        lock (WriteGate)
        {
            var enabled = host.Settings.ShowInExplorerMenu;
            var exe = Environment.ProcessPath;
            try
            {
                if (!enabled || exe is null)
                {
                    RemoveAll();
                    return;
                }
                var devices = ShellMenuLayout.Recent(host.Trust.All, History.All);
                // Pairing saves a device's address often; only rewrite when what the menu shows changed.
                var shown = exe + "\n" + string.Join("\n", devices.Select(device => device.Fingerprint + " " + device.Name));
                if (shown == _written) return;
                Write(CurrentUserRegistry.Shared, ShellMenuLayout.Build(exe, devices));
                SendTo.Apply(SendTo.Folder, exe, enabled: true);
                _written = shown;
            }
            catch (Exception error) when (error is UnauthorizedAccessException or System.Security.SecurityException or IOException
                                              or System.Runtime.InteropServices.COMException)
            {
                _written = null;
                AppLog.Warn("Couldn't update the right-click menu", error);
            }
        }
    }

    /// <summary>Removes the right-click entry and the "Send to" shortcut: when the setting is off, and on uninstall.</summary>
    public static void RemoveAll()
    {
        lock (WriteGate)
        {
            _written = null;
            try { Remove(CurrentUserRegistry.Shared); }
            catch (Exception error) when (error is UnauthorizedAccessException or System.Security.SecurityException or IOException)
            {
                AppLog.Warn("Couldn't remove the right-click menu", error);
            }
            try { SendTo.Apply(SendTo.Folder, "", enabled: false); }
            catch (Exception error) when (error is UnauthorizedAccessException or IOException)
            {
                AppLog.Warn("Couldn't remove FastShare from Send to", error);
            }
        }
    }

    /// <summary>Writes the menu, replacing whatever FastShare wrote before (so removed devices go too).</summary>
    public static void Write(IShellRegistry registry, IReadOnlyList<ShellKey> layout)
    {
        Remove(registry);
        foreach (var key in layout)
        foreach (var value in key.Values)
            registry.Write(key.Path, value.Key, value.Value);
    }

    public static void Remove(IShellRegistry registry)
    {
        foreach (var root in ShellMenuLayout.Roots) registry.DeleteTree($@"{root}\{ShellMenuLayout.Verb}");
    }

    /// <summary>
    /// The device chosen in the menu (after "--to", only if it is a fingerprint) and the paths after "--send". Anything can
    /// start FastShare with any arguments, so the device is checked against the paired devices before use.
    /// </summary>
    public static (string? Target, string[] Paths) Parse(string[] args)
    {
        var at = Array.FindIndex(args, arg => arg.Equals("--to", StringComparison.OrdinalIgnoreCase));
        var target = at >= 0 && at + 1 < args.Length && ShellMenuLayout.IsDeviceId(args[at + 1]) ? args[at + 1] : null;
        return (target, PathsFrom(args));
    }

    /// <summary>
    /// What to do with files picked for [target] in the menu while the window is in a given state. Files picked for one
    /// device must never join a send going to another.
    /// </summary>
    public static ShellPick Decide(string? target, bool paired, bool busy, string? sendingTo, bool sendingToSeveral)
    {
        // No device picked ("Anyone nearby…"): ready to choose, or added to the send running, as before.
        if (target is null) return ShellPick.Choose;
        // A device was picked, so these never join a send unless it goes to that same paired device.
        if (busy) return paired && !sendingToSeveral && sendingTo == target ? ShellPick.AddToRunning : ShellPick.Hold;
        return paired ? ShellPick.SendNow : ShellPick.Choose;
    }

    /// <summary>The paths after "--send" on the command line.</summary>
    public static string[] PathsFrom(string[] args)
    {
        var at = Array.FindIndex(args, arg => arg.Equals("--send", StringComparison.OrdinalIgnoreCase));
        return at < 0 ? [] : args.Skip(at + 1).Where(path => File.Exists(path) || Directory.Exists(path)).ToArray();
    }

    // "?" can't appear in a Windows path, so no path line is ever read as a device. Older copies skip this line.
    private const string TargetPrefix = "?to=";

    public static string TargetLine(string fingerprint) => TargetPrefix + fingerprint;

    public static string? TargetFrom(string line) =>
        line.StartsWith(TargetPrefix, StringComparison.Ordinal) && ShellMenuLayout.IsDeviceId(line[TargetPrefix.Length..]) ? line[TargetPrefix.Length..] : null;

    private static string PipeName => $"FastShare.Send.{Environment.UserName}";

    /// <summary>A second copy started from the menu hands its paths to the running FastShare.</summary>
    [System.Runtime.InteropServices.DllImport("user32.dll")]
    private static extern bool AllowSetForegroundWindow(int processId);

    /// <summary>
    /// Lets the running FastShare bring its window to the front. Windows only allows the program the user just
    /// started (this copy, launched from the menu) to do that, so it passes the permission on.
    /// </summary>
    public static void LetRunningCopyComeForward() => AllowSetForegroundWindow(-1 /* ASFW_ANY */);

    public static bool HandOff(string[] paths, string? target = null)
    {
        LetRunningCopyComeForward();
        try
        {
            using var pipe = new NamedPipeClientStream(".", PipeName, PipeDirection.Out);
            pipe.Connect(3000);
            using var writer = new StreamWriter(pipe);
            if (target is not null) writer.WriteLine(TargetLine(target));
            foreach (var path in paths) writer.WriteLine(path);
            writer.Flush();
            return true;
        }
        catch (Exception error) when (error is IOException or TimeoutException or UnauthorizedAccessException)
        {
            AppLog.Warn("Couldn't hand files to the running FastShare", error);
            return false;
        }
    }

    private static readonly object Gate = new();
    // Paths gathered per chosen device ("" for none), so two picks a moment apart don't merge.
    private static readonly Dictionary<string, List<string>> Pending = new(StringComparer.Ordinal);
    private static CancellationTokenSource? _settle;
    private static Action<string[], string?>? _deliver;

    /// <summary>
    /// Adds paths to the selection being gathered. Explorer starts one copy per selected item, so paths arriving
    /// within a moment of each other are delivered together as one selection, to the device chosen if any.
    /// </summary>
    public static void Queue(IEnumerable<string> paths, string? target = null)
    {
        CancellationTokenSource mine;
        lock (Gate)
        {
            if (!Pending.TryGetValue(target ?? "", out var list)) Pending[target ?? ""] = list = [];
            list.AddRange(paths);
            _settle?.Cancel();
            _settle = mine = new CancellationTokenSource();
        }
        _ = Task.Delay(450, mine.Token).ContinueWith(task =>
        {
            if (task.IsCanceled) return;
            List<(string? Target, string[] Paths)> batches;
            lock (Gate)
            {
                batches = Pending.Select(pair => (pair.Key.Length == 0 ? null : (string?)pair.Key,
                    pair.Value.Distinct(StringComparer.OrdinalIgnoreCase).ToArray())).ToList();
                Pending.Clear();
            }
            foreach (var (to, batch) in batches)
            {
                AppLog.Info($"Right-click: {batch.Length} item(s) to send{(to is null ? "" : " to a paired device")}");
                if (batch.Length > 0) _deliver?.Invoke(batch, to);
            }
        }, TaskScheduler.Default);
    }

    /// <summary>Listens for paths from copies started by the menu and hands each gathered selection to [deliver].</summary>
    public static void Listen(Action<string[], string?> deliver)
    {
        _deliver = deliver;
        _ = Task.Run(async () =>
        {
            while (true)
            {
                try
                {
                    await using var pipe = new NamedPipeServerStream(PipeName, PipeDirection.In, NamedPipeServerStream.MaxAllowedServerInstances,
                        PipeTransmissionMode.Byte, PipeOptions.Asynchronous | PipeOptions.CurrentUserOnly);
                    await pipe.WaitForConnectionAsync().ConfigureAwait(false);
                    using var reader = new StreamReader(pipe);
                    var got = new List<string>();
                    string? target = null;
                    while (await reader.ReadLineAsync().ConfigureAwait(false) is { } line)
                    {
                        if (TargetFrom(line) is { } to) target = to;
                        else if (File.Exists(line) || Directory.Exists(line)) got.Add(line);
                    }
                    AppLog.Info($"Right-click hand-off: {got.Count} item(s)");
                    if (got.Count > 0) Queue(got, target);
                }
                catch (Exception error) when (error is IOException or UnauthorizedAccessException)
                {
                    AppLog.Warn("Right-click hand-off listener", error);
                    await Task.Delay(1000).ConfigureAwait(false);
                }
            }
        });
    }
}
