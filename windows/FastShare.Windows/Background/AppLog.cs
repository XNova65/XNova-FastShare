using System.IO;

namespace FastShare.Windows.Background;

/// <summary>
/// A small rolling log (about 1 MB) in %LocalAppData%\FastShare, so problems can be traced after
/// they happen. It records events and errors only: never file contents, codes or keys.
/// </summary>
public static class AppLog
{
    private const long Limit = 512 * 1024;
    private static readonly object Gate = new();
    // Tests and tools that borrow this code log beside themselves, never into the user's own log.
    private static readonly string Folder = IsFastShare()
        ? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare")
        : Path.Combine(Path.GetTempPath(), "FastShare-test-logs");

    private static bool IsFastShare() =>
        string.Equals(System.Diagnostics.Process.GetCurrentProcess().ProcessName, "FastShare.Windows", StringComparison.OrdinalIgnoreCase);

    public static void Info(string message) => Write("I", message, null);
    public static void Warn(string message, Exception? error = null) => Write("W", message, error);
    public static void Error(string message, Exception? error = null) => Write("E", message, error);

    private static void Write(string level, string message, Exception? error)
    {
        try
        {
            lock (Gate)
            {
                Directory.CreateDirectory(Folder);
                var path = Path.Combine(Folder, "log.txt");
                if (File.Exists(path) && new FileInfo(path).Length > Limit)
                    File.Move(path, Path.Combine(Folder, "log.1.txt"), overwrite: true);
                var line = $"{DateTime.Now:MM-dd HH:mm:ss.fff} {level} {message}";
                if (error is not null) line += $" | {error.GetType().Name} 0x{error.HResult:X8}: {error.Message} @ {error.StackTrace?.Split('\n').FirstOrDefault()?.Trim()}";
                File.AppendAllText(path, line + Environment.NewLine);
            }
        }
        catch (Exception logging) when (logging is IOException or UnauthorizedAccessException) { }
    }
}
