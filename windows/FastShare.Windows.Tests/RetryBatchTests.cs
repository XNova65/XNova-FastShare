using System.IO;
using System.Net;
using System.Security.Cryptography;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

/// <summary>A real server and client over loopback with real TLS: a retried batch must not send or save files twice.</summary>
public sealed class RetryBatchTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "fs-retry-" + Guid.NewGuid().ToString("N"));
    private readonly string _source;
    private readonly string _out;

    public RetryBatchTests()
    {
        _source = Path.Combine(_root, "src");
        _out = Path.Combine(_root, "out");
        Directory.CreateDirectory(_source);
    }

    public void Dispose()
    {
        for (var attempt = 0; attempt < 5; attempt++)
        {
            try { Directory.Delete(_root, recursive: true); return; }
            catch (IOException) { Thread.Sleep(100); }
        }
    }

    private string MakeFile(string name, int size)
    {
        var path = Path.Combine(_source, name);
        File.WriteAllBytes(path, RandomNumberGenerator.GetBytes(size));
        return path;
    }

    private async Task<(LanTransferServer Server, ReceiverSession Session, List<string> Status)> StartServerAsync()
    {
        var status = new List<string>();
        var server = new LanTransferServer(Path.Combine(_root, "partial"), _out,
            (_, _) => Task.FromResult(true), status: message => { lock (status) status.Add(message); },
            bindAddressOverride: IPAddress.Loopback, port: 0);
        return (server, await server.StartAsync(), status);
    }

    private static Task SendAsync(ReceiverSession session, DeviceIdentity identity, IReadOnlyList<string> files, IReadOnlyList<string> ids) =>
        new LanTransferClient(identity).SendAsync("127.0.0.1", session.Port, session.SessionId, session.CertificateFingerprint,
            "test sender", files, ids, (_, _) => Task.FromResult(true));

    [Fact]
    public async Task RetryingTheSameBatchDoesNotSaveFinishedFilesAgain()
    {
        var files = new[] { MakeFile("a.bin", 300_000), MakeFile("b.bin", 200_000), MakeFile("c.bin", 100_000) };
        var ids = files.Select(_ => Guid.NewGuid().ToString("N")).ToArray();
        var (server, session, status) = await StartServerAsync();
        await using (server)
        using (var identity = DeviceIdentity.CreateEphemeral())
        {
            await SendAsync(session, identity, files, ids);
            await SendAsync(session, identity, files, ids);

            var saved = Directory.GetFiles(_out).Select(path => Path.GetFileName(path)!).OrderBy(name => name).ToArray();
            Assert.Equal(["a.bin", "b.bin", "c.bin"], saved);
            foreach (var file in files)
                Assert.Equal(File.ReadAllBytes(file), File.ReadAllBytes(Path.Combine(_out, Path.GetFileName(file))));
            Assert.Contains(status, message => message.Contains("was already received", StringComparison.Ordinal));
        }
    }

    [Fact]
    public async Task OnlyTheUnfinishedFilesAreSentWhenABatchGrows()
    {
        var first = new[] { MakeFile("one.bin", 150_000), MakeFile("two.bin", 150_000) };
        var third = MakeFile("three.bin", 150_000);
        var ids = Enumerable.Range(0, 3).Select(_ => Guid.NewGuid().ToString("N")).ToArray();
        var (server, session, status) = await StartServerAsync();
        await using (server)
        using (var identity = DeviceIdentity.CreateEphemeral())
        {
            await SendAsync(session, identity, first, ids[..2]);
            await SendAsync(session, identity, [.. first, third], ids);

            Assert.Equal(3, Directory.GetFiles(_out).Length);
            Assert.Equal(2, status.Count(message => message.Contains("was already received", StringComparison.Ordinal)));
        }
    }

    [Fact]
    public async Task AFileEditedAfterItWasReceivedIsNotSkipped()
    {
        var file = MakeFile("edit.bin", 120_000);
        var ids = new[] { Guid.NewGuid().ToString("N") };
        var (server, session, _) = await StartServerAsync();
        await using (server)
        using (var identity = DeviceIdentity.CreateEphemeral())
        {
            await SendAsync(session, identity, [file], ids);
            // Same name and size, different content: the receiver must not trust its earlier copy.
            File.WriteAllBytes(file, RandomNumberGenerator.GetBytes(120_000));

            await Assert.ThrowsAnyAsync<Exception>(() => SendAsync(session, identity, [file], ids));
            // The refusal made it forget the old copy, so the next try sends the new content.
            await SendAsync(session, identity, [file], ids);

            var contents = Directory.GetFiles(_out).Select(File.ReadAllBytes).ToList();
            Assert.Contains(contents, bytes => bytes.SequenceEqual(File.ReadAllBytes(file)));
        }
    }
}
