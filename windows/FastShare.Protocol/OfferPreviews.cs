using System.Text.Json;

namespace FastShare.Protocol;

/// <summary>A small JPEG of one offered photo or video, so the person sees what it is before Accept.</summary>
public sealed record OfferPreview(string Name, byte[] Jpeg);

/// <summary>
/// The optional "previews" field of an offer and of a link ask: <c>[{"name": &lt;offered file name&gt;, "jpeg": &lt;base64&gt;}]</c>.
/// Older devices ignore it, and an offer without it is fine. A preview is only a hint: anything odd about one drops that
/// preview and never fails the offer.
/// </summary>
public static class OfferPreviews
{
    public const int MaxCount = 3;
    public const int MaxBytes = 48 * 1024;
    public const int MaxSide = 256;
    private const int MaxBase64Chars = (MaxBytes + 2) / 3 * 4;

    public static JsonElement Write(IEnumerable<OfferPreview> previews) => JsonSerializer.SerializeToElement(
        previews.Select(preview => new Dictionary<string, string>
        {
            ["name"] = preview.Name,
            ["jpeg"] = Convert.ToBase64String(preview.Jpeg),
        }).ToList());

    /// <summary>The raw (name, base64) pairs. Missing, null, or anything that isn't a list reads as none.</summary>
    public static IReadOnlyList<(string? Name, string? Jpeg)> Read(JsonElement? field)
    {
        if (field is not { ValueKind: JsonValueKind.Array } list) return [];
        var entries = new List<(string?, string?)>();
        // The first three items of the list, as on the phone: junk in front is not skipped past.
        foreach (var item in list.EnumerateArray().Take(MaxCount))
        {
            if (item.ValueKind != JsonValueKind.Object) continue;
            entries.Add((StringOf(item, "name"), StringOf(item, "jpeg")));
        }
        return entries;
    }

    private static string? StringOf(JsonElement item, string name) =>
        item.TryGetProperty(name, out var value) && value.ValueKind == JsonValueKind.String ? value.GetString() : null;

    /// <summary>
    /// Keeps the previews that are safe to show: only the first three are looked at, and each must be base64 of a JPEG of at
    /// most 48 KB and 256 x 256 pixels, for a file that is in the offer. Pure: decoding happens later, with bounds.
    /// </summary>
    public static IReadOnlyList<OfferPreview> Accept(IReadOnlyList<(string? Name, string? Jpeg)> entries, IEnumerable<string> offeredNames)
    {
        var names = new HashSet<string>(offeredNames, StringComparer.Ordinal);
        var seen = new HashSet<string>(StringComparer.Ordinal);
        var kept = new List<OfferPreview>();
        foreach (var (name, text) in entries.Take(MaxCount))
        {
            if (name is null || text is null || !names.Contains(name) || text.Length > MaxBase64Chars) continue;
            // Written on one line; Convert would otherwise skip spaces and line breaks.
            if (text.Any(char.IsWhiteSpace)) continue;
            byte[] bytes;
            try { bytes = Convert.FromBase64String(text); }
            catch (FormatException) { continue; }
            if (bytes.Length is < 4 or > MaxBytes || bytes[0] != 0xFF || bytes[1] != 0xD8 || bytes[2] != 0xFF) continue;
            if (JpegSize(bytes) is not { } size || size.Width is < 1 or > MaxSide || size.Height is < 1 or > MaxSide) continue;
            if (!seen.Add(name)) continue;
            kept.Add(new OfferPreview(name, bytes));
        }
        return kept;
    }

    /// <summary>Width and height from the JPEG's frame header, or null if there is none before the picture data.</summary>
    public static (int Width, int Height)? JpegSize(ReadOnlySpan<byte> bytes)
    {
        var i = 2;
        while (i + 3 < bytes.Length)
        {
            if (bytes[i] != 0xFF) return null;
            var marker = bytes[i + 1];
            while (marker == 0xFF && i + 2 < bytes.Length) { i++; marker = bytes[i + 1]; }   // fill bytes
            i += 2;
            if (marker == 0x01 || marker is >= 0xD0 and <= 0xD7) continue;                      // markers with no length
            if (marker is 0xD9 or 0xDA || i + 1 >= bytes.Length) return null;                   // picture data before any size
            var length = (bytes[i] << 8) | bytes[i + 1];
            if (length < 2) return null;
            if (marker is >= 0xC0 and <= 0xCF && marker is not (0xC4 or 0xC8 or 0xCC))
            {
                if (i + 6 >= bytes.Length) return null;
                return ((bytes[i + 5] << 8) | bytes[i + 6], (bytes[i + 3] << 8) | bytes[i + 4]);
            }
            i += length;
        }
        return null;
    }
}
