using System.Globalization;
using System.Text;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Background;

/// <summary>A paired device as the right-click menu shows it: its fingerprint (the only part put in a command) and its name.</summary>
public sealed record MenuDevice(string Fingerprint, string Name);

/// <summary>One registry key to write, relative to HKEY_CURRENT_USER, with its values (strings, or numbers as DWORDs).</summary>
public sealed record ShellKey(string Path, IReadOnlyList<KeyValuePair<string, object>> Values);

/// <summary>
/// What "Send with FastShare ›" looks like in the registry. Pure, so it is tested without touching the registry.
/// A classic cascading verb: works on Windows 10, and on Windows 11 under "Show more options", with no signing.
/// </summary>
public static class ShellMenuLayout
{
    public const string Verb = "FastShare.Send";
    public const int MaxDevices = 5;
    public static readonly string[] Roots = [@"Software\Classes\*\shell", @"Software\Classes\Directory\shell"];

    // ECF_SEPARATORBEFORE: a line above the item.
    private const int SeparatorBefore = 0x20;
    private const int MaxLabel = 40;

    public static IReadOnlyList<ShellKey> Build(string exe, IReadOnlyList<MenuDevice> devices)
    {
        var keys = new List<ShellKey>();
        var listed = devices.Where(device => IsDeviceId(device.Fingerprint)).Take(MaxDevices).ToList();
        foreach (var root in Roots)
        {
            var verb = $@"{root}\{Verb}";
            // An empty SubCommands makes Explorer read the items from the "shell" key below.
            keys.Add(Key(verb, ("MUIVerb", "Send with FastShare"), ("Icon", $"\"{exe}\",0"), ("SubCommands", ""),
                ("MultiSelectModel", "Player")));
            // Key names only set the order (Explorer sorts them); never a device name.
            for (var i = 0; i < listed.Count; i++)
                Item(keys, $@"{verb}\shell\{i + 1:00}", Label(listed[i].Name), $"\"{exe}\" --to {listed[i].Fingerprint} --send \"%1\"");
            Item(keys, $@"{verb}\shell\10nearby", "Anyone nearby…", $"\"{exe}\" --send \"%1\"", listed.Count > 0 ? SeparatorBefore : null);
            Item(keys, $@"{verb}\shell\11open", "Open FastShare", $"\"{exe}\"");
        }
        return keys;
    }

    private static void Item(List<ShellKey> keys, string path, string label, string command, int? flags = null)
    {
        var values = new List<(string, object)> { ("MUIVerb", label), ("MultiSelectModel", "Player") };
        if (flags is { } value) values.Add(("CommandFlags", value));
        keys.Add(Key(path, [.. values]));
        keys.Add(Key($@"{path}\command", ("", command)));
    }

    private static ShellKey Key(string path, params (string Name, object Value)[] values) =>
        new(path, values.Select(pair => new KeyValuePair<string, object>(pair.Name, pair.Value)).ToList());

    /// <summary>
    /// A device name made safe for a menu item: no control or invisible characters, no leading "@" (Explorer would load
    /// the text as a resource from a file), "&amp;" doubled (a single one marks a keyboard shortcut), and short.
    /// </summary>
    public static string Label(string? name)
    {
        var text = new StringBuilder();
        foreach (var character in name ?? "")
        {
            var category = CharUnicodeInfo.GetUnicodeCategory(character);
            if (category is UnicodeCategory.Control or UnicodeCategory.Format or UnicodeCategory.LineSeparator
                or UnicodeCategory.ParagraphSeparator or UnicodeCategory.PrivateUse) continue;
            text.Append(character);
        }
        // Every leading "@" and space goes, so "@ @file.dll,-1" can't leave an "@" first.
        var clean = text.ToString().TrimStart().TrimStart('@');
        while (clean.Length > 0 && (char.IsWhiteSpace(clean[0]) || clean[0] == '@')) clean = clean[1..];
        clean = clean.TrimEnd();
        if (clean.Length == 0) return "Device";
        // Shortened before "&" is doubled, so the doubling is never cut in half.
        var limit = MaxLabel - clean.Count(character => character == '&');
        if (clean.Length > limit)
        {
            var cut = Math.Max(1, limit - 1);
            if (char.IsHighSurrogate(clean[cut - 1])) cut--;
            clean = clean[..cut].TrimEnd() + "…";
        }
        return clean.Replace("&", "&&");
    }

    /// <summary>A certificate fingerprint: 64 hex digits, nothing that could change a command line.</summary>
    public static bool IsDeviceId(string? value) => value is { Length: 64 } && value.All(Uri.IsHexDigit);

    /// <summary>
    /// Paired devices for the menu: the ones sent to most recently first (History keeps names, as for Send clipboard),
    /// then the rest in their usual order.
    /// </summary>
    public static IReadOnlyList<MenuDevice> Recent(IReadOnlyList<TrustedDevice> trusted, IEnumerable<HistoryEntry> history, int max = MaxDevices)
    {
        var order = new List<TrustedDevice>();
        foreach (var entry in history.Where(item => !item.Received).OrderByDescending(item => item.Time))
        {
            var device = trusted.FirstOrDefault(item => string.Equals(item.Name, entry.Peer, StringComparison.CurrentCultureIgnoreCase));
            if (device is not null && !order.Contains(device)) order.Add(device);
        }
        order.AddRange(trusted.Where(device => !order.Contains(device)));
        return order.Take(max).Select(device => new MenuDevice(device.Fingerprint, device.Name)).ToList();
    }
}
