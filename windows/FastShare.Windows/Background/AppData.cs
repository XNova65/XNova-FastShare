using System.IO;

namespace FastShare.Windows.Background;

/// <summary>
/// Where FastShare keeps its own data (identity, paired devices, settings, history, partial files): its own folder,
/// "%LocalAppData%\FastShare Data". The installer owns "%LocalAppData%\FastShare" and replaces it on install and
/// uninstall, which once wiped the PC's identity and pairings; data from that folder is moved here once.
/// </summary>
public static class AppData
{
    private static readonly string Local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);

    /// <summary>The data folder (created when needed).</summary>
    public static string Root { get; } = Path.Combine(Local, "FastShare Data");

    /// <summary>The installer's folder, where older versions kept their data.</summary>
    public static string InstallFolder => Path.Combine(Local, "FastShare");

    // Written when every file was moved: later starts never copy again, so data the user deletes stays deleted.
    private const string Marker = ".moved-from-install-folder";

    // The installer's own things in its folder: never data.
    private static readonly HashSet<string> InstallerItems = new(StringComparer.OrdinalIgnoreCase)
    {
        "current", "packages", "Update.exe", "FastShare.exe", "sq.version", ".betaId", ".velopack_lock",
    };

    /// <summary>Moves data left in the install folder by older versions, once. Never overwrites.</summary>
    public static void MoveFromInstallFolder() => MoveFromInstallFolder(InstallFolder, Root);

    public static void MoveFromInstallFolder(string installFolder, string dataFolder)
    {
        if (File.Exists(Path.Combine(dataFolder, Marker))) return;
        var complete = true;
        if (Directory.Exists(installFolder))
        {
            foreach (var entry in new DirectoryInfo(installFolder).EnumerateFileSystemInfos())
            {
                if (InstallerItems.Contains(entry.Name)) continue;
                var target = Path.Combine(dataFolder, entry.Name);
                complete &= entry is DirectoryInfo folder ? CopyFolder(folder.FullName, target) : CopyFile(entry.FullName, target);
            }
        }
        // A failure leaves the marker unwritten: the next start finishes what is missing (merging file by file).
        if (!complete) return;
        try
        {
            Directory.CreateDirectory(dataFolder);
            File.WriteAllText(Path.Combine(dataFolder, Marker), DateTime.UtcNow.ToString("O"));
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
    }

    private static bool CopyFolder(string from, string to)
    {
        var ok = true;
        foreach (var file in Directory.EnumerateFiles(from)) ok &= CopyFile(file, Path.Combine(to, Path.GetFileName(file)));
        foreach (var folder in Directory.EnumerateDirectories(from)) ok &= CopyFolder(folder, Path.Combine(to, Path.GetFileName(folder)));
        return ok;
    }

    /// <summary>Copies under a temporary name, then renames: a failed copy never leaves a half file that looks finished.</summary>
    private static bool CopyFile(string from, string to)
    {
        if (File.Exists(to)) return true;
        var temporary = to + ".moving";
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(to)!);
            File.Copy(from, temporary, overwrite: true);
            File.Move(temporary, to);
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            try { File.Delete(temporary); } catch (IOException) { }
            return false;
        }
    }
}
