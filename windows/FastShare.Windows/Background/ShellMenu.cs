using System.IO;
using System.IO.Pipes;
using Microsoft.Win32;

namespace FastShare.Windows.Background;

/// <summary>
/// "Send with FastShare" in File Explorer's right-click menu, for files and folders. Registered for the
/// current user only (no admin rights), and refreshed at each start so it follows the app if it moves.
/// </summary>
public static class ShellMenu
{
    private const string Verb = "FastShare.Send";
    private static readonly string[] Roots = [@"Software\Classes\*\shell", @"Software\Classes\Directory\shell"];

    public static void Apply(bool enabled)
    {
        try
        {
            if (enabled) Register();
            else Unregister();
        }
        catch (Exception error) when (error is UnauthorizedAccessException or System.Security.SecurityException or IOException)
        {
            AppLog.Warn("Couldn't update the right-click menu", error);
        }
    }

    private static void Register()
    {
        var exe = Environment.ProcessPath;
        if (exe is null) return;
        foreach (var root in Roots)
        {
            using var key = Registry.CurrentUser.CreateSubKey($@"{root}\{Verb}");
            key.SetValue("MUIVerb", "Send with FastShare");
            key.SetValue("Icon", $"\"{exe}\",0");
            // One verb for many selected items (Explorer otherwise hides it past 15).
            key.SetValue("MultiSelectModel", "Player");
            using var command = key.CreateSubKey("command");
            command.SetValue("", $"\"{exe}\" --send \"%1\"");
        }
    }

    private static void Unregister()
    {
        foreach (var root in Roots) Registry.CurrentUser.DeleteSubKeyTree($@"{root}\{Verb}", throwOnMissingSubKey: false);
    }

    /// <summary>The paths after "--send" on the command line.</summary>
    public static string[] PathsFrom(string[] args)
    {
        var at = Array.FindIndex(args, arg => arg.Equals("--send", StringComparison.OrdinalIgnoreCase));
        return at < 0 ? [] : args.Skip(at + 1).Where(path => File.Exists(path) || Directory.Exists(path)).ToArray();
    }

    private static string PipeName => $"FastShare.Send.{Environment.UserName}";

    /// <summary>A second copy started from the menu hands its paths to the running FastShare.</summary>
    [System.Runtime.InteropServices.DllImport("user32.dll")]
    private static extern bool AllowSetForegroundWindow(int processId);

    /// <summary>
    /// Lets the running FastShare bring its window to the front. Windows only allows the program the user just
    /// started (this copy, launched from the menu) to do that, so it passes the permission on.
    /// </summary>
    public static void LetRunningCopyComeForward() => AllowSetForegroundWindow(-1 /* ASFW_ANY */);

    public static bool HandOff(string[] paths)
    {
        LetRunningCopyComeForward();
        try
        {
            using var pipe = new NamedPipeClientStream(".", PipeName, PipeDirection.Out);
            pipe.Connect(3000);
            using var writer = new StreamWriter(pipe);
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
    private static readonly List<string> Pending = [];
    private static CancellationTokenSource? _settle;
    private static Action<string[]>? _deliver;

    /// <summary>
    /// Adds paths to the selection being gathered. Explorer starts one copy per selected item, so paths arriving
    /// within a moment of each other are delivered together as one selection.
    /// </summary>
    public static void Queue(IEnumerable<string> paths)
    {
        CancellationTokenSource mine;
        lock (Gate)
        {
            Pending.AddRange(paths);
            _settle?.Cancel();
            _settle = mine = new CancellationTokenSource();
        }
        _ = Task.Delay(450, mine.Token).ContinueWith(task =>
        {
            if (task.IsCanceled) return;
            string[] batch;
            lock (Gate) { batch = Pending.Distinct(StringComparer.OrdinalIgnoreCase).ToArray(); Pending.Clear(); }
            AppLog.Info($"Right-click: {batch.Length} item(s) to send");
            if (batch.Length > 0) _deliver?.Invoke(batch);
        }, TaskScheduler.Default);
    }

    /// <summary>Listens for paths from copies started by the menu and hands each gathered selection to [deliver].</summary>
    public static void Listen(Action<string[]> deliver)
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
                    while (await reader.ReadLineAsync().ConfigureAwait(false) is { } line)
                        if (File.Exists(line) || Directory.Exists(line)) got.Add(line);
                            AppLog.Info($"Right-click hand-off: {got.Count} item(s)");
            if (got.Count > 0) Queue(got);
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
