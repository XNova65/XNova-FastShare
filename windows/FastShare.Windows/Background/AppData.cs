using System.IO;

namespace FastShare.Windows.Background;

/// <summary>
/// Where FastShare keeps its own data (identity, paired devices, settings, history, partial files): its own folder,
/// "%LocalAppData%\FastShare Data". The installer owns "%LocalAppData%\FastShare" and replaces it on install and
/// uninstall, which once wiped the PC's identity and pairings; data from that folder is moved here at start.
/// </summary>
public static class AppData
{
    private static readonly string Local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);

    /// <summary>The data folder (created when needed).</summary>
    public static string Root { get; } = Path.Combine(Local, "FastShare Data");

    /// <summary>The installer's folder, where older versions kept their data.</summary>
    public static string InstallFolder => Path.Combine(Local, "FastShare");

    // The installer's own things in its folder: never data.
    private static readonly HashSet<string> InstallerItems = new(StringComparer.OrdinalIgnoreCase)
    {
        "current", "packages", "Update.exe", "FastShare.exe", "sq.version", ".betaId", ".velopack_lock",
    };

    /// <summary>Moves data left in the install folder by older versions. Runs once at start; never overwrites.</summary>
    public static void MoveFromInstallFolder() => MoveFromInstallFolder(InstallFolder, Root);

    public static void MoveFromInstallFolder(string installFolder, string dataFolder)
    {
        if (!Directory.Exists(installFolder)) return;
        foreach (var entry in new DirectoryInfo(installFolder).EnumerateFileSystemInfos())
        {
            if (InstallerItems.Contains(entry.Name)) continue;
            var target = Path.Combine(dataFolder, entry.Name);
            try
            {
                Directory.CreateDirectory(dataFolder);
                if (entry is DirectoryInfo folder)
                {
                    if (!Directory.Exists(target)) CopyFolder(folder.FullName, target);
                }
                else if (!File.Exists(target)) File.Copy(entry.FullName, target);
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                // A copy that fails leaves the original in place; the app still starts with what it has.
            }
        }
    }

    private static void CopyFolder(string from, string to)
    {
        Directory.CreateDirectory(to);
        foreach (var file in Directory.EnumerateFiles(from)) File.Copy(file, Path.Combine(to, Path.GetFileName(file)));
        foreach (var folder in Directory.EnumerateDirectories(from)) CopyFolder(folder, Path.Combine(to, Path.GetFileName(folder)));
    }
}
