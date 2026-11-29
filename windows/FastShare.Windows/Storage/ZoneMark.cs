using System.IO;

namespace FastShare.Windows.Storage;

/// <summary>
/// Marks a received file as coming from another computer. Windows keeps this as a hidden "Zone.Identifier" stream on the file; SmartScreen, Office
/// Protected View and the "this file came from another computer" prompt all read it. Browsers do the same for downloads.
/// </summary>
public static class ZoneMark
{
    /// <summary>The Internet zone. Written for files from devices that are not paired with this PC.</summary>
    public static void Apply(string path)
    {
        if (string.IsNullOrWhiteSpace(path) || !OperatingSystem.IsWindows()) return;
        try
        {
            if (!File.Exists(path)) return;
            File.WriteAllText(path + ":Zone.Identifier", "[ZoneTransfer]\r\nZoneId=3\r\n");
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or NotSupportedException or ArgumentException)
        {
            // FAT32 and exFAT cards have no hidden streams. The file is still saved; it just cannot carry the mark.
        }
    }
}
