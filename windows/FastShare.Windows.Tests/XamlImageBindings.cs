using System.Text.RegularExpressions;

namespace FastShare.Windows.Tests;

/// <summary>
/// Finds every picture in XAML bound straight to data: an Image's Source or an ImageBrush's ImageSource set to a
/// {Binding}. Only the real attribute of each element counts (not an attribute that merely ends in "Source"), and
/// the path is read wherever the binding names it: first, after "Path=", or not at all (bound to the whole item: "").
/// </summary>
internal static class XamlImageBindings
{
    private static readonly Regex Bound = new(
        @"<(?<element>Image|ImageBrush)(?=[\s/>])(?:\s+[\w:.]+\s*=\s*""[^""]*"")*?\s+(?<attribute>Source|ImageSource)\s*=\s*""\{Binding(?<arguments>(?:[^""{}]|\{[^""{}]*\})*)\}""",
        RegexOptions.CultureInvariant);

    private static readonly Regex NamedPath = new(@"(?:^|,)\s*Path\s*=\s*(?<path>[\w.]+)\s*(?:,|$)", RegexOptions.CultureInvariant);
    private static readonly Regex FirstPath = new(@"^\s+(?<path>[\w.]+)\s*(?:,|$)", RegexOptions.CultureInvariant);

    public static IEnumerable<(string Element, string Path)> In(string xaml)
    {
        foreach (Match match in Bound.Matches(xaml))
        {
            var element = match.Groups["element"].Value;
            // Image has Source, ImageBrush has ImageSource; the other pairing isn't a picture.
            if (match.Groups["attribute"].Value != (element == "Image" ? "Source" : "ImageSource")) continue;
            var arguments = match.Groups["arguments"].Value;
            var path = NamedPath.Match(arguments) is { Success: true } named ? named.Groups["path"].Value
                : FirstPath.Match(arguments) is { Success: true } first ? first.Groups["path"].Value : "";
            yield return (element, path);
        }
    }
}
