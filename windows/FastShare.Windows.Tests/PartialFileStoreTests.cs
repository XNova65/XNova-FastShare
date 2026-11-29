using System.Security.Cryptography;
using System.Text;
using FastShare.Windows.Networking;
using FastShare.Windows.Storage;

namespace FastShare.Windows.Tests;

public class PartialFileStoreTests
{
    [Fact]
    public async Task WindowsSenderAndReceiverTransferEmptyAndLargeFilesOverPinnedTls()
    {
        using var folder = new TestFolder();
        var sendDirectory = Directory.CreateDirectory(Path.Combine(folder.Path, "send")).FullName;
        var receiveDirectory = Directory.CreateDirectory(Path.Combine(folder.Path, "received")).FullName;
        var privateDirectory = Path.Combine(folder.Path, "partial");
        var serverMessages = new System.Collections.Concurrent.ConcurrentQueue<string>();
        var largePath = Path.Combine(sendDirectory, "large.bin");
        var emptyPath = Path.Combine(sendDirectory, "empty.bin");
        var large = new byte[6 * 1024 * 1024 + 319];
        RandomNumberGenerator.Fill(large);
        await File.WriteAllBytesAsync(largePath, large);
        await File.WriteAllBytesAsync(emptyPath, []);
        var server = new LanTransferServer(privateDirectory, receiveDirectory,
            (offer, _) => Task.FromResult(offer.Files.Count == 2 && offer.SenderName == "test-sender"), status: serverMessages.Enqueue, port: 0);

        var session = await server.StartAsync();
        var largeId = Guid.NewGuid().ToString("N");
        var emptyId = Guid.NewGuid().ToString("N");
        const int resumeOffset = 2 * 1024 * 1024 + 11;
        var partialStore = new PartialFileStore(privateDirectory);
        await using (var partial = await partialStore.OpenForAppendAsync(Guid.ParseExact(session.SessionId, "N"),
                         Guid.ParseExact(largeId, "N"), 0, CancellationToken.None))
        {
            await partial.WriteAsync(large.AsMemory(0, resumeOffset));
        }
        try
        {
            TransferResult result;
            try
            {
                result = await new LanTransferClient().SendAsync(session.Address, session.Port, session.SessionId,
                    session.CertificateFingerprint, "test-sender", [largePath, emptyPath],
                    [largeId, emptyId],
                    (code, _) => Task.FromResult(code == session.ComparisonCode));
            }
            catch (Exception error)
            {
                await Task.Delay(100);
                throw new Exception($"{error.Message}; receiver: {string.Join(" | ", serverMessages)}", error);
            }
            Assert.Equal(2, result.FileCount);
            Assert.Equal((long)large.Length, result.TotalBytes);
            Assert.Equal(large, await File.ReadAllBytesAsync(Path.Combine(receiveDirectory, "large.bin")));
            Assert.Empty(await File.ReadAllBytesAsync(Path.Combine(receiveDirectory, "empty.bin")));
            Assert.Empty(Directory.GetFiles(privateDirectory, "*.part", SearchOption.AllDirectories));
            // This sender is not paired with the receiver, so what it sent is marked as coming from elsewhere (SmartScreen reads it).
            Assert.Contains("ZoneId=3", await File.ReadAllTextAsync(Path.Combine(receiveDirectory, "large.bin") + ":Zone.Identifier"));
            Assert.Contains("ZoneId=3", await File.ReadAllTextAsync(Path.Combine(receiveDirectory, "empty.bin") + ":Zone.Identifier"));
        }
        finally
        {
            await server.DisposeAsync();
        }
    }

    [Fact]
    public async Task TransfersFileLargerThanTwoGiBWithoutTruncatingLengthOrDigest()
    {
        using var folder = new TestFolder();
        var sendDirectory = Directory.CreateDirectory(Path.Combine(folder.Path, "send")).FullName;
        var receiveDirectory = Directory.CreateDirectory(Path.Combine(folder.Path, "received")).FullName;
        var sourcePath = Path.Combine(sendDirectory, "over-two-gib.bin");
        const long length = 2L * 1024 * 1024 * 1024 + 317;
        await using (var source = new FileStream(sourcePath, FileMode.CreateNew, FileAccess.Write, FileShare.Read))
            source.SetLength(length);

        var server = new LanTransferServer(Path.Combine(folder.Path, "partial"), receiveDirectory,
            (_, _) => Task.FromResult(true), port: 0);
        var session = await server.StartAsync();
        try
        {
            var result = await new LanTransferClient().SendAsync(
                session.Address, session.Port, session.SessionId, session.CertificateFingerprint,
                "large-file-test", [sourcePath], [Guid.NewGuid().ToString("N")],
                (code, _) => Task.FromResult(code == session.ComparisonCode));

            var receivedPath = Path.Combine(receiveDirectory, "over-two-gib.bin");
            Assert.Equal(length, result.TotalBytes);
            Assert.Equal(length, new FileInfo(receivedPath).Length);
            Assert.Equal(await Sha256Async(sourcePath), await Sha256Async(receivedPath));
        }
        finally
        {
            await server.DisposeAsync();
        }
    }

    private static async Task<string> Sha256Async(string path)
    {
        await using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read,
            1024 * 1024, FileOptions.Asynchronous | FileOptions.SequentialScan);
        return Convert.ToHexString(await SHA256.HashDataAsync(stream)).ToLowerInvariant();
    }

    [Fact]
    public async Task ExplicitSenderCancellationRemovesPrivatePartialFiles()
    {
        using var folder = new TestFolder();
        var sourceDirectory = Directory.CreateDirectory(Path.Combine(folder.Path, "send")).FullName;
        var receiveDirectory = Directory.CreateDirectory(Path.Combine(folder.Path, "received")).FullName;
        var privateDirectory = Path.Combine(folder.Path, "partial");
        var sourcePath = Path.Combine(sourceDirectory, "large.bin");
        await using (var source = new FileStream(sourcePath, FileMode.CreateNew, FileAccess.Write))
            source.SetLength(512L * 1024 * 1024);
        var cancellationObserved = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var serverMessages = new System.Collections.Concurrent.ConcurrentQueue<string>();
        var sendProgressMessages = new System.Collections.Concurrent.ConcurrentQueue<string>();
        var receiveProgressMessages = new System.Collections.Concurrent.ConcurrentQueue<string>();
        var server = new LanTransferServer(privateDirectory, receiveDirectory,
            (_, _) => Task.FromResult(true), new Progress<TransferProgress>(item => receiveProgressMessages.Enqueue($"{item.CompletedBytes}/{item.TotalBytes}")), message =>
            {
                serverMessages.Enqueue(message);
                if (message.Contains("cancelled", StringComparison.OrdinalIgnoreCase)) cancellationObserved.TrySetResult();
            }, port: 0);

        var session = await server.StartAsync();
        using var transferStop = new CancellationTokenSource();
        try
        {
            await Assert.ThrowsAnyAsync<OperationCanceledException>(() => new LanTransferClient().SendAsync(
                session.Address, session.Port, session.SessionId, session.CertificateFingerprint, "test-sender",
                [sourcePath], [Guid.NewGuid().ToString("N")], (code, _) => Task.FromResult(code == session.ComparisonCode),
                new CancelAfterProgress(transferStop, sendProgressMessages), transferStop.Token));

            try { await cancellationObserved.Task.WaitAsync(TimeSpan.FromSeconds(5)); }
            catch (TimeoutException error) { throw new Exception($"Receiver did not observe cancellation: {string.Join(" | ", serverMessages)}; receive progress: {string.Join(",", receiveProgressMessages)}; send progress: {string.Join(",", sendProgressMessages)}", error); }
            Assert.Empty(Directory.GetFiles(privateDirectory, "*.part", SearchOption.AllDirectories));
            Assert.Empty(Directory.GetFiles(receiveDirectory));
        }
        finally
        {
            await server.DisposeAsync();
        }
    }

    [Fact]
    public async Task OpensOnlyWithinVerifiedPartialLengthAndCanTruncateToResumeOffset()
    {
        using var folder = new TestFolder();
        var store = new PartialFileStore(Path.Combine(folder.Path, "private"));
        var session = Guid.NewGuid();
        var file = Guid.NewGuid();

        await using (var output = await store.OpenForAppendAsync(session, file, 0, CancellationToken.None))
            await output.WriteAsync("abcdef"u8.ToArray());

        await Assert.ThrowsAsync<InvalidDataException>(() =>
            store.OpenForAppendAsync(session, file, 7, CancellationToken.None));

        await using (var resumed = await store.OpenForAppendAsync(session, file, 3, CancellationToken.None))
            await resumed.WriteAsync("XYZ"u8.ToArray());

        var partial = await File.ReadAllBytesAsync(store.GetPartialPath(session, file));
        Assert.Equal("abcXYZ", Encoding.UTF8.GetString(partial));
    }

    [Fact]
    public async Task FinalizesOnlyAfterLengthAndHashMatchAndUsesSafeUniqueNames()
    {
        using var folder = new TestFolder();
        var store = new PartialFileStore(Path.Combine(folder.Path, "private"));
        var session = Guid.NewGuid();
        var file = Guid.NewGuid();
        var data = "verified payload"u8.ToArray();
        var digest = Convert.ToHexString(SHA256.HashData(data)).ToLowerInvariant();

        await using (var output = await store.OpenForAppendAsync(session, file, 0, CancellationToken.None))
            await output.WriteAsync(data);

        await Assert.ThrowsAsync<InvalidDataException>(() =>
            store.FinalizeAsync(session, file, data.Length + 1, digest, "../unsafe.txt", folder.Path, CancellationToken.None));
        // A copy that fails its check is removed, so the next attempt starts clean instead of failing again.
        Assert.Equal(0, await store.GetPartialLengthAsync(session, file, CancellationToken.None));
        await using (var output = await store.OpenForAppendAsync(session, file, 0, CancellationToken.None))
            await output.WriteAsync(data);
        await Assert.ThrowsAsync<InvalidDataException>(() =>
            store.FinalizeAsync(session, file, data.Length, new string('0', 64), "../unsafe.txt", folder.Path, CancellationToken.None));
        await using (var output = await store.OpenForAppendAsync(session, file, 0, CancellationToken.None))
            await output.WriteAsync(data);

        var first = await store.FinalizeAsync(session, file, data.Length, digest, "../unsafe.txt", folder.Path, CancellationToken.None);
        var secondSession = Guid.NewGuid();
        var secondFile = Guid.NewGuid();
        await using (var output = await store.OpenForAppendAsync(secondSession, secondFile, 0, CancellationToken.None))
            await output.WriteAsync(data);
        var second = await store.FinalizeAsync(secondSession, secondFile, data.Length, digest, "../unsafe.txt", folder.Path, CancellationToken.None);

        Assert.Equal("unsafe.txt", Path.GetFileName(first));
        Assert.Equal("unsafe (1).txt", Path.GetFileName(second));
        Assert.Equal(data, await File.ReadAllBytesAsync(first));
        Assert.Equal(data, await File.ReadAllBytesAsync(second));
        Assert.False(File.Exists(store.GetPartialPath(session, file)));
    }

    private sealed class TestFolder : IDisposable
    {
        public string Path { get; } = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "FastShareTests", Guid.NewGuid().ToString("N"));
        public void Dispose() { if (Directory.Exists(Path)) Directory.Delete(Path, recursive: true); }
    }

    private sealed class CancelAfterProgress(CancellationTokenSource cancellation, System.Collections.Concurrent.ConcurrentQueue<string> logs) : IProgress<TransferProgress>
    {
        public void Report(TransferProgress value)
        {
            logs.Enqueue($"{value.CompletedBytes}/{value.TotalBytes}");
            if (value.CompletedBytes > 0 && value.CompletedBytes < value.TotalBytes) cancellation.Cancel();
        }
    }
}
