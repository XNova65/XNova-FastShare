using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.IO;

namespace FastShare.Windows.Storage;

/// <summary>Stores interrupted receives privately and publishes only verified files.</summary>
public sealed class PartialFileStore
{
    private const int IoBufferSize = 1024 * 1024;
    private readonly string _root;

    public PartialFileStore(string privateRoot)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(privateRoot);
        _root = Path.GetFullPath(privateRoot);
    }

    public string GetPartialPath(Guid sessionId, Guid fileId)
    {
        ValidateIds(sessionId, fileId);
        return Path.Combine(_root, sessionId.ToString("N"), fileId.ToString("N") + ".part");
    }

    public Task<long> GetPartialLengthAsync(Guid sessionId, Guid fileId, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var path = GetPartialPath(sessionId, fileId);
        return Task.FromResult(File.Exists(path) ? new FileInfo(path).Length : 0L);
    }

    public async Task<FileStream> OpenForAppendAsync(Guid sessionId, Guid fileId, long offsetBytes, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (offsetBytes < 0)
            throw new ArgumentOutOfRangeException(nameof(offsetBytes));

        var path = GetPartialPath(sessionId, fileId);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var currentLength = File.Exists(path) ? new FileInfo(path).Length : 0L;
        if (offsetBytes > currentLength)
            throw new InvalidDataException("Resume offset exceeds the verified partial length");

        // When a sender moves from Wi-Fi to the direct link, the new connection can arrive a moment before
        // the old one has closed the file. Wait briefly for it instead of failing the whole transfer.
        FileStream stream;
        for (var attempt = 0; ; attempt++)
        {
            try
            {
                stream = new FileStream(path, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.Read,
                    IoBufferSize, FileOptions.Asynchronous | FileOptions.SequentialScan);
                break;
            }
            catch (IOException) when (attempt < 50 && File.Exists(path))
            {
                await Task.Delay(100, cancellationToken).ConfigureAwait(false);
            }
        }
        if (stream.Length > offsetBytes)
            stream.SetLength(offsetBytes);
        stream.Position = offsetBytes;
        return stream;
    }

    public async Task<string> FinalizeAsync(
        Guid sessionId,
        Guid fileId,
        long expectedLength,
        string expectedSha256,
        string displayName,
        string destinationDirectory,
        CancellationToken cancellationToken,
        string? folder = null)
    {
        if (expectedLength < 0)
            throw new ArgumentOutOfRangeException(nameof(expectedLength));
        if (!IsSha256(expectedSha256))
            throw new InvalidDataException("Invalid SHA-256 digest");

        var partialPath = GetPartialPath(sessionId, fileId);
        if (!File.Exists(partialPath))
            throw new FileNotFoundException("The private partial file is missing", partialPath);

        await using (var input = new FileStream(partialPath, FileMode.Open, FileAccess.Read, FileShare.Read,
                         IoBufferSize, FileOptions.Asynchronous | FileOptions.SequentialScan))
        {
            var lengthMatches = input.Length == expectedLength;
            var actualHash = lengthMatches ? await SHA256.HashDataAsync(input, cancellationToken).ConfigureAwait(false) : [];
            var hashMatches = lengthMatches && CryptographicOperations.FixedTimeEquals(actualHash, Convert.FromHexString(expectedSha256));
            if (!hashMatches)
            {
                // A damaged copy must not be resumed from next time, or the file would fail forever.
                await input.DisposeAsync().ConfigureAwait(false);
                try { File.Delete(partialPath); } catch (IOException) { }
                throw new InvalidDataException(lengthMatches
                    ? "Received file failed SHA-256 verification"
                    : "Received byte count does not match the manifest");
            }
        }

        var baseRoot = Path.GetFullPath(destinationDirectory);
        var safeFolder = SanitizeFolder(folder);
        var destinationRoot = safeFolder is null ? baseRoot : Path.GetFullPath(Path.Combine(baseRoot, safeFolder));
        if (!destinationRoot.StartsWith(baseRoot, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Destination folder is unsafe");
        Directory.CreateDirectory(destinationRoot);
        var safeName = SanitizeFileName(displayName);
        for (var index = 0; ; index++)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var candidateName = AddSuffix(safeName, index);
            var candidatePath = Path.GetFullPath(Path.Combine(destinationRoot, candidateName));
            if (!string.Equals(Path.GetDirectoryName(candidatePath), destinationRoot, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("Destination filename is unsafe");
            if (File.Exists(candidatePath))
                continue;

            var temporaryPath = Path.Combine(destinationRoot, $".{candidateName}.{Guid.NewGuid():N}.fastshare-tmp");
            if (string.Equals(Path.GetPathRoot(partialPath), Path.GetPathRoot(candidatePath), StringComparison.OrdinalIgnoreCase))
            {
                // Same drive: a rename publishes the verified file instantly, with no second copy.
                try
                {
                    File.Move(partialPath, candidatePath, overwrite: false);
                    MarkCompleted(sessionId, fileId, expectedLength, expectedSha256, candidatePath);
                    TryDeleteEmptyDirectory(Path.GetDirectoryName(partialPath)!);
                    return candidatePath;
                }
                catch (IOException) when (File.Exists(candidatePath))
                {
                    continue;
                }
            }
            try
            {
                await using (var source = new FileStream(partialPath, FileMode.Open, FileAccess.Read, FileShare.Read,
                                 IoBufferSize, FileOptions.Asynchronous | FileOptions.SequentialScan))
                await using (var target = new FileStream(temporaryPath, FileMode.CreateNew, FileAccess.Write, FileShare.None,
                                 IoBufferSize, FileOptions.Asynchronous | FileOptions.SequentialScan))
                {
                    await source.CopyToAsync(target, IoBufferSize, cancellationToken).ConfigureAwait(false);
                    await target.FlushAsync(cancellationToken).ConfigureAwait(false);
                    target.Flush(flushToDisk: true);
                }

                File.Move(temporaryPath, candidatePath, overwrite: false);
                File.Delete(partialPath);
                MarkCompleted(sessionId, fileId, expectedLength, expectedSha256, candidatePath);
                TryDeleteEmptyDirectory(Path.GetDirectoryName(partialPath)!);
                return candidatePath;
            }
            catch (IOException) when (File.Exists(candidatePath))
            {
                TryDeleteFile(temporaryPath);
            }
            catch
            {
                TryDeleteFile(temporaryPath);
                throw;
            }
        }
    }

    private string DonePath(Guid sessionId, Guid fileId) =>
        Path.Combine(_root, sessionId.ToString("N"), fileId.ToString("N") + ".done");

    /// <summary>
    /// Remembers that a file arrived whole and where it was saved, so a retry of the same batch doesn't send it again
    /// (and doesn't save a second copy as "name (1)").
    /// </summary>
    private void MarkCompleted(Guid sessionId, Guid fileId, long size, string sha256, string savedPath)
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(DonePath(sessionId, fileId))!);
            File.WriteAllText(DonePath(sessionId, fileId), $"{size}|{sha256.ToLowerInvariant()}|{savedPath}");
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { /* a retry just sends it again */ }
    }

    /// <summary>
    /// The SHA-256 and saved path of a file that already arrived whole in this session, or null. Only counts while the
    /// saved file is still there with the same size: if it was moved or deleted, it is received again.
    /// </summary>
    public (string Sha256, string Path)? GetCompleted(Guid sessionId, Guid fileId, long expectedSize)
    {
        try
        {
            var path = DonePath(sessionId, fileId);
            if (!File.Exists(path)) return null;
            var parts = File.ReadAllText(path).Split('|', 3);
            if (parts.Length != 3 || !long.TryParse(parts[0], out var size) || size != expectedSize || !IsSha256(parts[1])) return null;
            var saved = new FileInfo(parts[2]);
            return saved.Exists && saved.Length == size ? (parts[1], parts[2]) : null;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return null; }
    }

    /// <summary>Forgets that a file arrived (its content changed since, or the person wants it again).</summary>
    public void ForgetCompleted(Guid sessionId, Guid fileId)
    {
        try { File.Delete(DonePath(sessionId, fileId)); } catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
    }

    public void CancelSession(Guid sessionId)
    {
        if (sessionId == Guid.Empty)
            throw new ArgumentException("Session ID must not be empty", nameof(sessionId));
        var directory = Path.Combine(_root, sessionId.ToString("N"));
        if (Directory.Exists(directory))
            Directory.Delete(directory, recursive: true);
    }

    /// <summary>Turns a sender's folder path into safe nested folder names, or null for none.</summary>
    public static string? SanitizeFolder(string? folder)
    {
        if (string.IsNullOrWhiteSpace(folder)) return null;
        var parts = folder.Replace('\\', '/').Split('/', StringSplitOptions.RemoveEmptyEntries)
            .Where(part => part.Trim() is not ("." or ".."))
            .Take(16)
            .Select(SanitizeFileName)
            .ToArray();
        return parts.Length == 0 ? null : Path.Combine(parts);
    }

    public static string SanitizeFileName(string name)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(name);
        var leaf = name.Replace('\\', '/').Split('/').Last();
        var invalid = new string(Path.GetInvalidFileNameChars()) + "<>:\"/\\|?*";
        var builder = new StringBuilder(leaf.Length);
        for (var i = 0; i < leaf.Length; i++)
        {
            var character = leaf[i];
            // A complete pair (most emoji) is kept as it is; half of one cannot be written, so it becomes "_".
            if (char.IsHighSurrogate(character) && i + 1 < leaf.Length && char.IsLowSurrogate(leaf[i + 1]))
            {
                builder.Append(character).Append(leaf[++i]);
                continue;
            }
            if (char.IsSurrogate(character)) { builder.Append('_'); continue; }
            if (IsInvisible(character)) continue;
            builder.Append(char.IsControl(character) || IsDirectionControl(character) || invalid.Contains(character) ? '_' : character);
        }
        var result = builder.ToString().Trim().TrimEnd('.', ' ');
        if (result.Length > 180)
            result = result[..180];
        if (string.IsNullOrWhiteSpace(result) || result is "." or "..")
            result = "shared-file";
        var stem = result.Split('.')[0];
        if (Regex.IsMatch(stem, @"^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])$", RegexOptions.IgnoreCase))
            result = $"_{result}";
        return result;
    }

    /// <summary>Right-to-left and other direction controls redraw a name ("invoice" + U+202E + "fdp.exe" reads "invoiceexe.pdf").</summary>
    private static bool IsDirectionControl(char c) =>
        c is >= '‪' and <= '‮' or >= '⁦' and <= '⁩' or '‎' or '‏' or '؜';

    /// <summary>No width, so they can hide where an extension starts. The zero-width joiner stays: emoji and some scripts need it.</summary>
    private static bool IsInvisible(char c) => c is '​' or '⁠' or '﻿' or '­' or '᠎';

    private static string AddSuffix(string name, int index)
    {
        if (index == 0)
            return name;
        var dot = name.LastIndexOf('.');
        var stem = dot > 0 ? name[..dot] : name;
        var extension = dot > 0 ? name[dot..] : string.Empty;
        return $"{stem} ({index}){extension}";
    }

    private static bool IsSha256(string value) =>
        value.Length == 64 && value.All(Uri.IsHexDigit);

    private static void ValidateIds(Guid sessionId, Guid fileId)
    {
        if (sessionId == Guid.Empty || fileId == Guid.Empty)
            throw new ArgumentException("Session and file IDs must be non-empty");
    }

    private static void TryDeleteFile(string path)
    {
        try { File.Delete(path); } catch (IOException) { }
    }

    private static void TryDeleteEmptyDirectory(string path)
    {
        try { Directory.Delete(path, recursive: false); } catch (IOException) { }
    }
}
