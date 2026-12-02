namespace FastShare.Windows.Ui;

/// <summary>
/// Files that can run something when opened: the prompt marks them, so nobody runs a program from a stranger by accident.
/// The same list is in app/src/main/java/com/fastshare/android/model/RiskyFiles.kt; keep the two in step.
/// </summary>
public static class RiskyFiles
{
    private static readonly HashSet<string> Extensions = new(StringComparer.OrdinalIgnoreCase)
        { "apk", "exe", "msi", "bat", "cmd", "ps1", "js", "vbs", "scr", "jar" };

    public static bool IsRisky(string name) => Extensions.Contains(ExtensionOf(name));

    /// <summary>"App" for an Android app, "Program" for anything else that runs.</summary>
    public static string Label(string name) => IsApp(name) ? "App" : "Program";

    /// <summary>The warning under the tiles, naming the first risky file, or null when there is none.</summary>
    public static string? Note(IEnumerable<string> names)
    {
        var first = names.FirstOrDefault(IsRisky);
        if (first is null) return null;
        return IsApp(first)
            ? $"Includes an app ({first}). Only install apps from people you trust."
            : $"Includes a program ({first}). Only run programs from people you trust.";
    }

    private static bool IsApp(string name) => string.Equals(ExtensionOf(name), "apk", StringComparison.OrdinalIgnoreCase);

    // Windows drops trailing dots and spaces when it saves a file, so "setup.exe. " is saved as setup.exe.
    private static string ExtensionOf(string name)
    {
        var trimmed = name.TrimEnd('.', ' ');
        var dot = trimmed.LastIndexOf('.');
        return dot < 0 ? "" : trimmed[(dot + 1)..];
    }
}
