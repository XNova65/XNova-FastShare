using System.IO;
using System.Text;

namespace FastShare.Windows.Storage;

/// <summary>
/// Text and links travel as small files named "FastShare text ....txt", so every device that can receive a file can
/// receive text too. The receiving PC copies such a file's text to the clipboard instead of leaving you to open it.
/// </summary>
public static class TextShare
{
    public const string Prefix = "FastShare text ";
    /// <summary>Longer text stays an ordinary file: it is not something to paste.</summary>
    public const int MaxBytes = 64 * 1024;

    /// <summary>Whether a received file is shared text (by its name and size).</summary>
    public static bool IsTextFile(string path)
    {
        var name = Path.GetFileName(path);
        if (!name.StartsWith(Prefix, StringComparison.Ordinal) || !name.EndsWith(".txt", StringComparison.OrdinalIgnoreCase)) return false;
        try { var info = new FileInfo(path); return info.Exists && info.Length is > 0 and <= MaxBytes; }
        catch (IOException) { return false; }
    }

    /// <summary>The text in a shared-text file, or null if it can't be read as text.</summary>
    public static string? Read(string path)
    {
        if (!IsTextFile(path)) return null;
        try
        {
            var bytes = File.ReadAllBytes(path);
            // Strict decoding: a file that merely has the right name but holds binary data is not text.
            return new UTF8Encoding(false, throwOnInvalidBytes: true).GetString(bytes).TrimStart('﻿');
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or DecoderFallbackException)
        {
            return null;
        }
    }

    /// <summary>
    /// What the notice for received text says: "Link from ..." when the whole text is one web address (which may then be
    /// opened), otherwise "Text from ...". Only http and https open: the text comes from another device.
    /// </summary>
    public static (string Title, string Body, Uri? Link) Notice(string text, string sender)
    {
        var trimmed = text.Trim();
        var link = !trimmed.Any(char.IsWhiteSpace) && Uri.TryCreate(trimmed, UriKind.Absolute, out var uri)
            && (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps) ? uri : null;
        return link is null
            ? ($"Text from {sender}", "Copied — paste it anywhere", null)
            : ($"Link from {sender}", "Copied — paste it anywhere. Click to open link.", link);
    }

    /// <summary>Writes [text] to a new shared-text file in [directory] and returns its path.</summary>
    public static string CreateFile(string text, string directory)
    {
        if (string.IsNullOrWhiteSpace(text)) throw new ArgumentException("There is no text to send", nameof(text));
        var bytes = new UTF8Encoding(false).GetBytes(text);
        if (bytes.Length > MaxBytes) throw new ArgumentException("That text is too long to send as text. Save it as a file instead.", nameof(text));
        Directory.CreateDirectory(directory);
        var path = Path.Combine(directory, $"{Prefix}{DateTime.Now:yyyy-MM-dd HH-mm-ss}.txt");
        File.WriteAllBytes(path, bytes);
        return path;
    }
}
