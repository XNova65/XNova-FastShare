using System.Net;
using System.Diagnostics;
using System.Security.Cryptography;
using FastShare.Windows.Networking;

if (args.Length == 0)
{
    Console.Error.WriteLine("Usage: send <sessionId> <fingerprint> <comparisonCode> <sizeBytes> <fileName> [host] [port] [discover] | receive <sizeBytes> <privateRoot> <destination> [bindAddress]");
    return 2;
}

try
{
    return args[0].ToLowerInvariant() switch
    {
        "send" => await SendAsync(args),
        "receive" => await ReceiveAsync(args),
        "turbo-send" => await TurboSendAsync(args),
        "turbo-receive" => await TurboReceiveAsync(args),
        "tap-receive" => await TapReceiveAsync(args),
        "tap-send" => await TapSendAsync(args),
        "tap-send-folder" => await TapSendFolderAsync(),
        "my-send" => await MySendAsync(args),
        "ble-send" => await BleSendAsync(args),
        "link-up" => await LinkUpAsync(args),
        "ble-receive" => await BleReceiveAsync(args),
        "deep-folder" => await DeepFolderAsync(args),
        "deep-cancel" => await DeepCancelAsync(args),
        "deep-concurrent" => await DeepConcurrentAsync(),
        "p2p-scan" => await P2pScanAsync(),
        "p2p-connect" => await P2pConnectAsync(),
        _ => throw new ArgumentException("Expected send or receive")
    };
}
catch (Exception error)
{
    Console.Error.WriteLine($"INTEROP_ERROR|{error.GetType().Name}|{error.Message}");
    return 1;
}

// Sends as this PC, using the FastShare app's saved identity, to the first paired device.
static async Task<int> MySendAsync(string[] args)
{
    var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare");
    using var identity = DeviceIdentity.LoadOrCreate(root);
    var trust = new TrustStore(Path.Combine(root, "trusted-devices.json"));
    var device = trust.All.FirstOrDefault(item => item.Address is not null) ?? throw new InvalidOperationException("No paired device with an address");
    var size = long.Parse(args[1]);
    // Real files to send instead of random data: my-send 0 <path> [<path> ...]
    var given = args.Skip(2).Where(File.Exists).ToArray();
    var source = given.Length > 0 ? given[0] : Path.Combine(Path.GetTempPath(), $"fastshare-mine-{Guid.NewGuid():N}.bin");
    if (given.Length == 0)
    await using (var output = File.Create(source))
    {
        var block = new byte[4 * 1024 * 1024];
        for (long written = 0; written < size; written += block.Length)
        {
            RandomNumberGenerator.Fill(block);
            await output.WriteAsync(block.AsMemory(0, (int)Math.Min(block.Length, size - written)));
        }
    }
    try
    {
        var peer = new NearbyPeer(device.DeviceId, device.Name, device.Address!, device.Port, device.DeviceId, device.Fingerprint);
        // FS_ROUNDS=n sends n times in this one process, like the PC app does over a day (later sends are "warm").
        var rounds = int.TryParse(Environment.GetEnvironmentVariable("FS_ROUNDS"), out var r) ? Math.Max(1, r) : 1;
        for (var round = 1; round <= rounds; round++)
        {
            if (round > 1) await Task.Delay(TimeSpan.FromSeconds(6));
            Console.WriteLine($"MY_SEND|{device.Name}|{device.Address}|{Path.GetFileName(source)}");
            var clock = Stopwatch.StartNew();
            using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(10));
            string[] files = given.Length > 0 ? given : [source];
            var result = await TurboCoordinator.SendToPhoneAsync(peer, Environment.MachineName, files, files.Select(_ => Guid.NewGuid().ToString("N")).ToArray(),
                null, status => Console.WriteLine($"STATUS|{status}"), timeout.Token, null, identity, device);
            Console.WriteLine($"MY_SENT|{result.TotalBytes}|{clock.Elapsed.TotalSeconds:0.0}s|{result.TotalBytes / 1e6 / clock.Elapsed.TotalSeconds:0.0} MB/s");
        }
        return 0;
    }
    finally { if (given.Length == 0) File.Delete(source); }
}

// Starts the paired direct link alone, so a scan can show what's really on the air.
static async Task<int> LinkUpAsync(string[] args)
{
    var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare");
    var trust = new TrustStore(Path.Combine(root, "trusted-devices.json"));
    var secret = trust.All.First(item => item.LinkSecret is not null).LinkSecret!;
    var name = args.Length > 2 ? args[2] : LinkKeys.Ssid(secret);
    await using var hotspot = new TurboHotspot();
    var link = await hotspot.StartAsync(CancellationToken.None, name, LinkKeys.Passphrase(secret));
    Console.WriteLine($"LINK_UP|{link.Ssid}|{link.HostAddress}|{link.Band}");
    await Task.Delay(TimeSpan.FromSeconds(int.Parse(args[1])));
    return 0;
}

// PC → paired phone with no shared network: only Bluetooth and the direct link are used.
static async Task<int> BleSendAsync(string[] args)
{
    var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare");
    using var identity = DeviceIdentity.LoadOrCreate(root);
    var trust = new TrustStore(Path.Combine(root, "trusted-devices.json"));
    var device = trust.All.First(item => item.LinkSecret is not null);
    var size = long.Parse(args[1]);
    var source = Path.Combine(Path.GetTempPath(), $"fastshare-ble-{Guid.NewGuid():N}.bin");
    await using (var output = File.Create(source))
    {
        var block = new byte[4 * 1024 * 1024];
        for (long written = 0; written < size; written += block.Length)
        {
            RandomNumberGenerator.Fill(block);
            await output.WriteAsync(block.AsMemory(0, (int)Math.Min(block.Length, size - written)));
        }
    }
    try
    {
        var clock = Stopwatch.StartNew();
        Console.WriteLine($"BLE_SEND|{device.Name}|{Path.GetFileName(source)}");
        double? firstByte = null;
        var progress = new Progress<TransferProgress>(_ => firstByte ??= clock.Elapsed.TotalSeconds);
        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(10));
        var result = await TurboCoordinator.SendOverBluetoothAsync(device, Environment.MachineName, [source], [Guid.NewGuid().ToString("N")],
            progress, status => Console.WriteLine($"{clock.Elapsed.TotalSeconds:0.0}s STATUS|{status}"), timeout.Token, null, identity);
        var moving = clock.Elapsed.TotalSeconds - (firstByte ?? 0);
        Console.WriteLine($"BLE_SENT|{result.TotalBytes}|total {clock.Elapsed.TotalSeconds:0.0}s|first byte {firstByte:0.0}s|{result.TotalBytes / 1e6 / moving:0.0} MB/s while moving");
        return 0;
    }
    finally { File.Delete(source); }
}

// Paired phone → PC with no shared network: listen on Bluetooth and open the direct link when asked.
static async Task<int> BleReceiveAsync(string[] args)
{
    var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare");
    using var identity = DeviceIdentity.LoadOrCreate(root);
    var trust = new TrustStore(Path.Combine(root, "trusted-devices.json"));
    var destination = Path.Combine(Path.GetTempPath(), "FastShareBle");
    Directory.CreateDirectory(destination);
    var done = new TaskCompletionSource<ReceivedSummary>(TaskCreationOptions.RunContinuationsAsynchronously);
    var clock = Stopwatch.StartNew();
    var host = new TurboReceiveHost(Path.Combine(root, "Partial"), destination,
        (_, _) => { Console.WriteLine("UNEXPECTED_PROMPT"); return Task.FromResult(false); }, null,
        status => Console.WriteLine($"{clock.Elapsed.TotalSeconds:0.0}s STATUS|{status}"), identity, trust, null, summary => done.TrySetResult(summary));
    using var ble = new BleLinkService(trust);
    ble.LinkRequested += device =>
    {
        Console.WriteLine($"{clock.Elapsed.TotalSeconds:0.0}s BLE_REQUEST|{device.Name}");
        var secret = device.LinkSecret!;
        _ = host.StartAsync(Environment.MachineName, CancellationToken.None, LinkKeys.Ssid(secret), LinkKeys.Passphrase(secret));
    };
    ble.StartListening();
    Console.WriteLine($"BLE_LISTENING|{ble.IsListening}");
    var finished = await Task.WhenAny(done.Task, Task.Delay(TimeSpan.FromSeconds(int.Parse(args.ElementAtOrDefault(1) ?? "180"))));
    if (finished != done.Task) { Console.WriteLine("BLE_TIMEOUT"); return 1; }
    var summary = await done.Task;
    Console.WriteLine($"{clock.Elapsed.TotalSeconds:0.0}s BLE_RECEIVED|{summary.FileCount}|{summary.TotalBytes}|fromMyDevice={summary.FromMyDevice}");
    foreach (var file in Directory.EnumerateFiles(destination))
    {
        await using var input = File.OpenRead(file);
        Console.WriteLine($"FILE|{Path.GetFileName(file)}|{new FileInfo(file).Length}|{Convert.ToHexString(await SHA256.HashDataAsync(input)).ToLowerInvariant()}");
    }
    await host.StopAsync();
    return 0;
}

// ---- Deep tests -------------------------------------------------------------------------------

static string AppRoot() => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastShare");

// The phone, found the way the app finds it: paired address, or a nearby beacon that isn't this PC.
static async Task<NearbyPeer> FindPhoneAsync(TrustStore trust)
{
    var device = trust.All.FirstOrDefault(item => item.Address is not null);
    if (device is not null)
        return new NearbyPeer(device.DeviceId, device.Name, device.Address!, device.Port, device.DeviceId, device.Fingerprint);
    await using var discovery = new LanDiscoveryService();
    var peers = await discovery.FindReceiversAsync(TimeSpan.FromSeconds(6), "", CancellationToken.None);
    return peers.First(peer => !peer.DisplayName.Equals(Environment.MachineName, StringComparison.OrdinalIgnoreCase));
}

static async Task<(string Root, List<string> Files, Dictionary<string, string> Folders)> MakeFolderAsync(long scale)
{
    var root = Path.Combine(Path.GetTempPath(), "FastShareDeep", Guid.NewGuid().ToString("N"));
    var top = Path.Combine(root, "Deep test " + DateTime.Now.ToString("HHmmss"));
    Directory.CreateDirectory(Path.Combine(top, "Photos", "Raw"));
    Directory.CreateDirectory(Path.Combine(top, "Docs"));
    var plan = new (string Path, long Size)[]
    {
        ("notes.txt", 1_500), ("Docs/report.pdf", 2_000_000), ("Docs/sheet.xlsx", 90_000), ("song.flac", 30_000_000),
        ("Photos/IMG_0001.jpg", 4_000_000), ("Photos/Raw/IMG_0001.dng", 25_000_000), ("app.apk", 12_000_000),
        ("video.mp4", 150_000_000 * scale), ("weird name (1) #&.bin", 3_000_000), ("no-extension", 777), ("empty.dat", 0),
        ("ünïcödé файл.txt", 4_096),
    };
    foreach (var (rel, size) in plan)
    {
        await using var output = File.Create(Path.Combine(top, rel));
        var block = new byte[1024 * 1024];
        for (long written = 0; written < size; written += block.Length)
        {
            RandomNumberGenerator.Fill(block);
            await output.WriteAsync(block.AsMemory(0, (int)Math.Min(block.Length, size - written)));
        }
    }
    var (files, folders) = LanTransferClient.ExpandSelection([top]);
    return (root, files, folders);
}

// Sends a mixed, nested folder. "paired" uses this PC's identity (no prompt, direct link when big);
// "stranger" sends with no identity, so the phone must ask.
static async Task<int> DeepFolderAsync(string[] args)
{
    var mode = args.ElementAtOrDefault(1) ?? "paired";
    var scale = long.Parse(args.ElementAtOrDefault(2) ?? "1");
    using var identity = DeviceIdentity.LoadOrCreate(AppRoot());
    var trust = new TrustStore(Path.Combine(AppRoot(), "trusted-devices.json"));
    var phone = await FindPhoneAsync(trust);
    var (root, files, folders) = await MakeFolderAsync(scale);
    try
    {
        foreach (var file in files)
        {
            await using var input = File.OpenRead(file);
            Console.WriteLine($"SHA|{folders[file]}/{Path.GetFileName(file)}|{Convert.ToHexString(await SHA256.HashDataAsync(input)).ToLowerInvariant()}");
        }
        var ids = files.Select(_ => Guid.NewGuid().ToString("N")).ToArray();
        var clock = Stopwatch.StartNew();
        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(10));
        TransferResult result = mode == "stranger"
            ? await new LanTransferClient().SendAsync(phone.Address, phone.Port, phone.SessionId, phone.CertificateFingerprint,
                "Stranger PC", files, ids, (_, _) => Task.FromResult(true), null, timeout.Token, folders)
            : await TurboCoordinator.SendToPhoneAsync(phone, Environment.MachineName, files, ids, null,
                status => Console.WriteLine($"{clock.Elapsed.TotalSeconds:0.0}s STATUS|{status}"), timeout.Token, folders, identity,
                trust.Get(phone.CertificateFingerprint));
        Console.WriteLine($"FOLDER_DONE|{result.FileCount}|{result.TotalBytes}|{clock.Elapsed.TotalSeconds:0.0}s|{result.TotalBytes / 1e6 / clock.Elapsed.TotalSeconds:0.0} MB/s");
        return 0;
    }
    catch (Exception error)
    {
        Console.WriteLine($"FOLDER_FAILED|{error.GetType().Name}|{error.Message}");
        return 1;
    }
    finally { Directory.Delete(root, true); }
}

// Starts a paired send and cancels it after N seconds, then checks the phone still receives.
static async Task<int> DeepCancelAsync(string[] args)
{
    var seconds = double.Parse(args.ElementAtOrDefault(1) ?? "4");
    using var identity = DeviceIdentity.LoadOrCreate(AppRoot());
    var trust = new TrustStore(Path.Combine(AppRoot(), "trusted-devices.json"));
    var phone = await FindPhoneAsync(trust);
    var big = Path.Combine(Path.GetTempPath(), "fastshare-cancel.bin");
    var small = Path.Combine(Path.GetTempPath(), "fastshare-after-cancel.bin");
    await File.WriteAllBytesAsync(small, RandomNumberGenerator.GetBytes(2_000_000));
    await using (var output = File.Create(big))
    {
        var block = RandomNumberGenerator.GetBytes(4 * 1024 * 1024);
        for (var i = 0; i < 100; i++) await output.WriteAsync(block);
    }
    try
    {
        using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(seconds));
        var clock = Stopwatch.StartNew();
        try
        {
            // Wi-Fi only, so the cancel lands mid-transfer rather than during link setup.
            await new LanTransferClient(identity).SendAsync(phone.Address, phone.Port, phone.SessionId, phone.CertificateFingerprint,
                Environment.MachineName, [big], [Guid.NewGuid().ToString("N")], (_, _) => Task.FromResult(true), null, stop.Token);
            Console.WriteLine("CANCEL|finished before the cancel");
        }
        catch (OperationCanceledException) { Console.WriteLine($"CANCEL|cancelled after {clock.Elapsed.TotalSeconds:0.0}s"); }
        await Task.Delay(2000);
        clock.Restart();
        var result = await new LanTransferClient(identity).SendAsync(phone.Address, phone.Port, phone.SessionId, phone.CertificateFingerprint,
            Environment.MachineName, [small], [Guid.NewGuid().ToString("N")], (_, _) => Task.FromResult(true), null, CancellationToken.None);
        Console.WriteLine($"AFTER_CANCEL|sent {result.TotalBytes} bytes in {clock.Elapsed.TotalSeconds:0.0}s");
        return 0;
    }
    catch (Exception error)
    {
        Console.WriteLine($"AFTER_CANCEL_FAILED|{error.GetType().Name}|{error.Message}");
        return 1;
    }
    finally { File.Delete(big); File.Delete(small); }
}

// Two senders at the same moment: the paired PC and a stranger. Both must finish or be asked; nothing may hang.
static async Task<int> DeepConcurrentAsync()
{
    using var identity = DeviceIdentity.LoadOrCreate(AppRoot());
    var trust = new TrustStore(Path.Combine(AppRoot(), "trusted-devices.json"));
    var phone = await FindPhoneAsync(trust);
    var a = Path.Combine(Path.GetTempPath(), "fastshare-concurrent-a.bin");
    var b = Path.Combine(Path.GetTempPath(), "fastshare-concurrent-b.bin");
    await File.WriteAllBytesAsync(a, RandomNumberGenerator.GetBytes(60_000_000));
    await File.WriteAllBytesAsync(b, RandomNumberGenerator.GetBytes(3_000_000));
    var clock = Stopwatch.StartNew();
    async Task<string> Send(string path, DeviceIdentity? who, string name)
    {
        try
        {
            var result = await new LanTransferClient(who).SendAsync(phone.Address, phone.Port, phone.SessionId, phone.CertificateFingerprint,
                name, [path], [Guid.NewGuid().ToString("N")], (_, _) => Task.FromResult(true), null,
                new CancellationTokenSource(TimeSpan.FromMinutes(4)).Token);
            return $"{name}: sent {result.TotalBytes} at {clock.Elapsed.TotalSeconds:0.0}s";
        }
        catch (Exception error) { return $"{name}: {error.GetType().Name} {error.Message} at {clock.Elapsed.TotalSeconds:0.0}s"; }
    }
    var results = await Task.WhenAll(Send(a, identity, Environment.MachineName), Send(b, identity, Environment.MachineName + " (second)"));
    foreach (var line in results) Console.WriteLine("CONCURRENT|" + line);
    File.Delete(a); File.Delete(b);
    return 0;
}

static async Task<int> TapSendFolderAsync()
{
    // Sends a nested folder of mixed file types, including an unknown extension and an empty file.
    var root = Path.Combine(Path.GetTempPath(), "FastShareInterop", Guid.NewGuid().ToString("N"));
    var trip = Path.Combine(root, "FastShare folder test");
    Directory.CreateDirectory(Path.Combine(trip, "Day 2", "Raw"));
    var plan = new (string Path, int Size)[]
    {
        ("notes.txt", 2_000), ("budget.xlsx", 90_000), ("song.mp3", 3_000_000), ("Day 2/clip.mp4", 400_000_000),
        ("Day 2/Raw/photo.dng", 25_000_000), ("Day 2/app.apk", 8_000_000), ("Day 2/model.blend", 6_000_000),
        ("archive.zip", 300_000_000), ("mystery.xyz", 500_000), ("no-extension", 1_000), ("empty.dat", 0),
    };
    foreach (var (rel, size) in plan)
    {
        var bytes = new byte[size];
        RandomNumberGenerator.Fill(bytes);
        await File.WriteAllBytesAsync(Path.Combine(trip, rel), bytes);
    }
    try
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(5));
        var (files, folders) = LanTransferClient.ExpandSelection([trip]);
        Console.WriteLine($"FOLDER_FILES|{files.Count}|{string.Join(",", folders.Values.Distinct())}");
        foreach (var file in files)
        {
            await using var input = File.OpenRead(file);
            Console.WriteLine($"FOLDER_SHA|{folders[file]}/{Path.GetFileName(file)}|{Convert.ToHexString(await SHA256.HashDataAsync(input)).ToLowerInvariant()}");
        }
        await using var discovery = new LanDiscoveryService();
        var peer = (await discovery.FindReceiversAsync(TimeSpan.FromSeconds(8), "", timeout.Token)).First();
        var result = await TurboCoordinator.SendToPhoneAsync(peer, Environment.MachineName, files,
            files.Select(_ => Guid.NewGuid().ToString("N")).ToArray(), null,
            status => Console.WriteLine("TAP_STATUS|" + status), timeout.Token, folders);
        Console.WriteLine($"FOLDER_RESULT|{result.FileCount}|{result.TotalBytes}");
        return 0;
    }
    finally
    {
        try { Directory.Delete(root, recursive: true); } catch (IOException) { }
    }
}

static async Task<int> TapSendAsync(string[] arguments)
{
    // No QR code: finds the phone on the shared Wi-Fi, then upgrades to Turbo by itself.
    var sizeBytes = long.Parse(arguments[1]);
    var directory = Path.Combine(Path.GetTempPath(), "FastShareInterop", Guid.NewGuid().ToString("N"));
    Directory.CreateDirectory(directory);
    var path = Path.Combine(directory, $"fastshare-turbo-{Guid.NewGuid():N}.bin");
    try
    {
        await using (var output = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None, 1 << 20))
        {
            var block = new byte[1 << 20];
            for (long written = 0; written < sizeBytes; written += block.Length)
            {
                RandomNumberGenerator.Fill(block);
                await output.WriteAsync(block.AsMemory(0, (int)Math.Min(block.Length, sizeBytes - written)));
            }
        }
        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(6));
        await using var discovery = new LanDiscoveryService();
        var peers = await discovery.FindReceiversAsync(TimeSpan.FromSeconds(8), "", timeout.Token);
        Console.WriteLine($"TAP_PEERS|{string.Join(",", peers.Select(peer => peer.DisplayName))}");
        var peer = peers.First();
        var timer = new Stopwatch();
        var tapped = Stopwatch.StartNew();
        var progress = new Progress<TransferProgress>(_ => { if (!timer.IsRunning) { timer.Start(); Console.WriteLine($"TAP_FIRST_BYTE|{tapped.Elapsed.TotalSeconds:F1}s after tap"); } });
        var result = await TurboCoordinator.SendToPhoneAsync(peer, Environment.MachineName, [path],
            [Guid.NewGuid().ToString("N")], progress, status => Console.WriteLine("TAP_STATUS|" + status), timeout.Token);
        timer.Stop();
        Console.WriteLine($"TURBO_RESULT|PCToPhone|{result.TotalBytes}|{timer.Elapsed.TotalSeconds:F1}s|{result.TotalBytes / 1e6 / timer.Elapsed.TotalSeconds:F1} MB/s");
        return 0;
    }
    finally
    {
        try { Directory.Delete(directory, recursive: true); } catch (IOException) { }
    }
}

static async Task<int> TapReceiveAsync(string[] arguments)
{
    // No QR code: visible on the shared Wi-Fi, and opens a Turbo link when the phone asks.
    var root = Path.Combine(Path.GetTempPath(), "FastShareInterop", Guid.NewGuid().ToString("N"));
    var destination = Path.Combine(root, "out");
    Directory.CreateDirectory(destination);
    var done = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
    var timer = new Stopwatch();
    long size = 0;
    Func<IncomingOffer, CancellationToken, Task<bool>> approve = (offer, _) =>
    {
        size = offer.Files.Sum(file => file.SizeBytes);
        timer.Start();
        return Task.FromResult(true);
    };
    Action<string> onStatus = status =>
    {
        Console.WriteLine("TAP_STATUS|" + status);
        if (status.StartsWith("Received ", StringComparison.Ordinal)) { timer.Stop(); done.TrySetResult(); }
        else if (status.StartsWith("Transfer stopped:", StringComparison.Ordinal)) done.TrySetException(new IOException(status));
    };
    var host = new TurboReceiveHost(Path.Combine(root, "partial"), destination, approve, null, onStatus);
    var server = new LanTransferServer(Path.Combine(root, "partial"), destination, approve, null, onStatus,
        turboRequested: (_, _, token) => { Console.WriteLine("TAP_TURBO_REQUESTED"); return host.StartAsync(Environment.MachineName, token); });
    try
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(int.Parse(arguments[1])));
        var session = await server.StartAsync(timeout.Token);
        await using var discovery = new LanDiscoveryService();
        discovery.StartAdvertising(session);
        Console.WriteLine($"TAP_READY|{session.Address}");
        await done.Task.WaitAsync(timeout.Token);
        var file = new FileInfo(Directory.GetFiles(destination).Single());
        if (file.Length != size) throw new InvalidDataException("Received size does not match the offer");
        Console.WriteLine($"TURBO_RESULT|PhoneToPC|{file.Length}|{timer.Elapsed.TotalSeconds:F1}s|{file.Length / 1e6 / timer.Elapsed.TotalSeconds:F1} MB/s");
        return 0;
    }
    finally
    {
        await host.StopAsync();
        await server.DisposeAsync();
        try { Directory.Delete(root, recursive: true); } catch (IOException) { }
    }
}

static async Task<int> TurboReceiveAsync(string[] arguments)
{
    // Real-radio test: hosts the Turbo link and receives one file from the phone.
    var root = Path.Combine(Path.GetTempPath(), "FastShareInterop", Guid.NewGuid().ToString("N"));
    var destination = Path.Combine(root, "out");
    Directory.CreateDirectory(destination);
    var done = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
    var timer = new Stopwatch();
    long size = 0;
    await using var hotspot = new TurboHotspot();
    var server = new LanTransferServer(Path.Combine(root, "partial"), destination, (offer, _) =>
    {
        size = offer.Files.Sum(file => file.SizeBytes);
        timer.Start();
        return Task.FromResult(true);
    }, status: status =>
    {
        if (status.StartsWith("Received ", StringComparison.Ordinal)) { timer.Stop(); done.TrySetResult(); }
        else if (status.StartsWith("Transfer stopped:", StringComparison.Ordinal)) done.TrySetException(new IOException(status));
    }, bindAddressOverride: IPAddress.Any);
    try
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(int.Parse(arguments[1])));
        var link = await hotspot.StartAsync(timeout.Token);
        var session = await server.StartAsync(timeout.Token);
        Console.WriteLine($"TURBO_LINK|{link.Band}|{link.HostAddress}");
        Console.WriteLine("TURBO_URI|" + TurboOffer.BuildUri(TurboOffer.ModeReceive, link, session.Port,
            session.SessionId, session.CertificateFingerprint, Environment.MachineName));
        await done.Task.WaitAsync(timeout.Token);
        var file = new FileInfo(Directory.GetFiles(destination).Single());
        if (file.Length != size) throw new InvalidDataException("Received size does not match the offer");
        await using (var hashInput = file.OpenRead())
            Console.WriteLine("TURBO_RECEIVED_SHA256|" + Convert.ToHexString(await SHA256.HashDataAsync(hashInput)).ToLowerInvariant());
        Console.WriteLine($"TURBO_RESULT|PhoneToPC|{file.Length}|{timer.Elapsed.TotalSeconds:F1}s|{file.Length / 1e6 / timer.Elapsed.TotalSeconds:F1} MB/s");
        return 0;
    }
    finally
    {
        await server.DisposeAsync();
        try { Directory.Delete(root, recursive: true); } catch (IOException) { }
    }
}

static async Task<int> TurboSendAsync(string[] arguments)
{
    // Real-radio test: hosts the Turbo link, waits for the phone, then sends incompressible data.
    var sizeBytes = long.Parse(arguments[1]);
    var directory = Path.Combine(Path.GetTempPath(), "FastShareInterop", Guid.NewGuid().ToString("N"));
    Directory.CreateDirectory(directory);
    var path = Path.Combine(directory, $"fastshare-turbo-{Guid.NewGuid():N}.bin");
    await using var hotspot = new TurboHotspot();
    await using var rendezvous = new TurboRendezvous();
    try
    {
        await using (var output = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None, 1 << 20))
        {
            var block = new byte[1 << 20];
            for (long written = 0; written < sizeBytes; written += block.Length)
            {
                RandomNumberGenerator.Fill(block);
                await output.WriteAsync(block.AsMemory(0, (int)Math.Min(block.Length, sizeBytes - written)));
            }
        }
        await using (var hashInput = File.OpenRead(path))
            Console.WriteLine("TURBO_SOURCE_SHA256|" + Convert.ToHexString(await SHA256.HashDataAsync(hashInput)).ToLowerInvariant() + "|" + Path.GetFileName(path));
        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(6));
        var link = await hotspot.StartAsync(timeout.Token);
        rendezvous.Start();
        Console.WriteLine($"TURBO_LINK|{link.Band}|{link.HostAddress}");
        Console.WriteLine("TURBO_URI|" + TurboOffer.BuildUri(TurboOffer.ModeSend, link, TurboRendezvous.Port,
            rendezvous.SessionId, rendezvous.Fingerprint, Environment.MachineName));
        var joinTimer = Stopwatch.StartNew();
        var phone = await rendezvous.WaitForPhoneAsync(timeout.Token);
        Console.WriteLine($"TURBO_PHONE|{phone.Name}|{phone.Address}|{phone.Port}|joined after {joinTimer.Elapsed.TotalSeconds:F1}s");
        // The clock starts at the first file byte, so time spent on the Accept prompt is not counted.
        var timer = new Stopwatch();
        var lastByteSeconds = 0.0;
        var progress = new Progress<TransferProgress>(update =>
        {
            if (!timer.IsRunning) timer.Start();
            lastByteSeconds = timer.Elapsed.TotalSeconds;
        });
        var result = await new LanTransferClient().SendAsync(phone.Address, phone.Port, phone.ReceiverSessionId,
            phone.Fingerprint, "FastShare Turbo test", [path], [Guid.NewGuid().ToString("N")],
            (_, _) => Task.FromResult(true), progress, timeout.Token);
        timer.Stop();
        Console.WriteLine($"TURBO_RESULT|PCToPhone|{result.TotalBytes}|{timer.Elapsed.TotalSeconds:F1}s total, last progress at {lastByteSeconds:F1}s|{result.TotalBytes / 1e6 / timer.Elapsed.TotalSeconds:F1} MB/s");
        return 0;
    }
    finally
    {
        try { Directory.Delete(directory, recursive: true); } catch (IOException) { }
    }
}

static async Task<int> SendAsync(string[] arguments)
{
    if (arguments.Length is < 6 or > 9) throw new ArgumentException("send requires sessionId, fingerprint, comparisonCode, sizeBytes, and fileName, with optional host, port, and discovery flag");
    var sessionId = arguments[1];
    var fingerprint = arguments[2];
    var expectedCode = arguments[3];
    var sizeBytes = long.Parse(arguments[4]);
    var fileName = arguments[5];
    var host = arguments.Length > 6 ? arguments[6] : "127.0.0.1";
    var port = arguments.Length > 7 ? int.Parse(arguments[7]) : LanTransferServer.DefaultPort;
    var discover = arguments.Length > 8 && bool.Parse(arguments[8]);
    if (sizeBytes <= 0) throw new ArgumentOutOfRangeException(nameof(sizeBytes));
    if (Path.GetFileName(fileName) != fileName || string.IsNullOrWhiteSpace(fileName))
        throw new ArgumentException("File name must be a simple name");

    var sourceDirectory = Path.Combine(Path.GetTempPath(), "FastShareInterop", Guid.NewGuid().ToString("N"));
    Directory.CreateDirectory(sourceDirectory);
    var sourcePath = Path.Combine(sourceDirectory, fileName);
    try
    {
        await using (var source = new FileStream(sourcePath, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            source.SetLength(sizeBytes);

        using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(5));
        var transferTimer = Stopwatch.StartNew();
        if (discover)
        {
            await using var discovery = new LanDiscoveryService();
            var peers = await discovery.FindReceiversAsync(TimeSpan.FromSeconds(8), "", timeout.Token);
            var peer = peers.SingleOrDefault(item => item.SessionId == sessionId &&
                                                    item.CertificateFingerprint == fingerprint)
                ?? throw new IOException("Android phone did not appear in Wi-Fi discovery");
            host = peer.Address;
            port = peer.Port;
        }
        var result = await new LanTransferClient().SendAsync(
            host, port, sessionId, fingerprint,
            "FastShare Windows test", [sourcePath], [Guid.NewGuid().ToString("N")],
            (code, _) => Task.FromResult(string.Equals(code, expectedCode, StringComparison.Ordinal)),
            cancellationToken: timeout.Token);
        if (result.TotalBytes != sizeBytes || result.FileCount != 1)
            throw new InvalidDataException("Windows sender reported an unexpected transfer result");
        transferTimer.Stop();
        var mebibytesPerSecond = sizeBytes / transferTimer.Elapsed.TotalSeconds / (1024 * 1024);
        Console.WriteLine($"SENT|{result.FileCount}|{result.TotalBytes}|{result.ComparisonCode}");
        Console.WriteLine($"THROUGHPUT|WindowsToAndroid|{sizeBytes}|{transferTimer.Elapsed.TotalSeconds:F3}|{mebibytesPerSecond:F2}");
        return 0;
    }
    finally
    {
        try { Directory.Delete(sourceDirectory, recursive: true); } catch (IOException) { }
    }
}

static async Task<int> ReceiveAsync(string[] arguments)
{
    if (arguments.Length is < 4 or > 5) throw new ArgumentException("receive requires sizeBytes, privateRoot, and destination, with optional bind address");
    var sizeBytes = long.Parse(arguments[1]);
    var privateRoot = Path.GetFullPath(arguments[2]);
    var destination = Path.GetFullPath(arguments[3]);
    var bindAddress = arguments.Length > 4 ? IPAddress.Parse(arguments[4]) : IPAddress.Loopback;
    Directory.CreateDirectory(privateRoot);
    Directory.CreateDirectory(destination);
    var received = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
    var transferTimer = new Stopwatch();
    string? failure = null;
    var server = new LanTransferServer(privateRoot, destination, (offer, _) =>
    {
        var allowed = offer.Files.Count == 1 && offer.Files[0].SizeBytes == sizeBytes &&
                      offer.Files[0].DisplayName.StartsWith("fastshare-from-android-", StringComparison.Ordinal);
        return Task.FromResult(allowed);
    }, status: status =>
    {
        Console.WriteLine($"STATUS|{status}");
        if (status.StartsWith("Receiving fastshare-from-android-", StringComparison.Ordinal) && !transferTimer.IsRunning)
            transferTimer.Start();
        if (status.StartsWith("Received 1 verified file", StringComparison.Ordinal))
        {
            transferTimer.Stop();
            received.TrySetResult();
        }
        else if (status.StartsWith("Transfer stopped:", StringComparison.Ordinal))
        {
            failure = status;
            received.TrySetException(new InvalidOperationException(status));
        }
    }, bindAddressOverride: bindAddress);

    try
    {
        var session = await server.StartAsync();
        await using var discovery = new LanDiscoveryService();
        if (!IPAddress.IsLoopback(bindAddress)) discovery.StartAdvertising(session);
        Console.WriteLine($"INTEROP_SESSION|{session.SessionId}|{session.CertificateFingerprint}|{session.ComparisonCode}|{session.Address}|{session.Port}");
        await received.Task.WaitAsync(TimeSpan.FromMinutes(5));
        if (failure is not null) throw new InvalidOperationException(failure);
        var files = Directory.GetFiles(destination);
        if (files.Length != 1) throw new InvalidDataException($"Expected exactly one received file, found {files.Length}");
        var file = new FileInfo(files[0]);
        if (file.Length != sizeBytes) throw new InvalidDataException($"Received {file.Length} bytes; expected {sizeBytes}");
        await using var input = File.OpenRead(file.FullName);
        var digest = Convert.ToHexString(await SHA256.HashDataAsync(input)).ToLowerInvariant();
        Console.WriteLine($"RECEIVED|{file.Length}|{digest}|{file.Name}");
        var mebibytesPerSecond = file.Length / transferTimer.Elapsed.TotalSeconds / (1024 * 1024);
        Console.WriteLine($"THROUGHPUT|AndroidToWindows|{file.Length}|{transferTimer.Elapsed.TotalSeconds:F3}|{mebibytesPerSecond:F2}");
        return 0;
    }
    finally
    {
        await server.DisposeAsync();
    }
}


// Feasibility check: lists Wi-Fi Direct devices this PC can see, without leaving its Wi-Fi.
static async Task<int> P2pScanAsync()
{
    var selector = global::Windows.Devices.WiFiDirect.WiFiDirectDevice.GetDeviceSelector(
        global::Windows.Devices.WiFiDirect.WiFiDirectDeviceSelectorType.AssociationEndpoint);
    for (var round = 0; round < 6; round++)
    {
        var found = await global::Windows.Devices.Enumeration.DeviceInformation.FindAllAsync(selector);
        Console.WriteLine($"round {round}: {found.Count} device(s)");
        foreach (var device in found) Console.WriteLine($"  {device.Name} | paired={device.Pairing.IsPaired} canPair={device.Pairing.CanPair} | {device.Id}");
        if (found.Count > 0) return 0;
        await Task.Delay(4000);
    }
    return 3;
}


// Feasibility check: joins the phone over Wi-Fi Direct and reports the link addresses.
static async Task<int> P2pConnectAsync()
{
    var selector = global::Windows.Devices.WiFiDirect.WiFiDirectDevice.GetDeviceSelector(
        global::Windows.Devices.WiFiDirect.WiFiDirectDeviceSelectorType.AssociationEndpoint);
    var found = await global::Windows.Devices.Enumeration.DeviceInformation.FindAllAsync(selector);
    for (var tries = 0; found.Count == 0 && tries < 10; tries++)
    {
        await Task.Delay(3000);
        found = await global::Windows.Devices.Enumeration.DeviceInformation.FindAllAsync(selector);
    }
    if (found.Count == 0) { Console.WriteLine("no device"); return 3; }
    var info = found[0];
    var parameters = new global::Windows.Devices.WiFiDirect.WiFiDirectConnectionParameters { GroupOwnerIntent = 0 };
    if (!info.Pairing.IsPaired)
    {
        var custom = info.Pairing.Custom;
        custom.PairingRequested += (_, request) =>
        {
            Console.WriteLine($"pairing kind {request.PairingKind} pin={request.Pin}");
            if (request.PairingKind != global::Windows.Devices.Enumeration.DevicePairingKinds.ProvidePin) { request.Accept(); return; }
            var deferral = request.GetDeferral();
            var pinFile = Path.Combine(Path.GetTempPath(), "p2p.pin");
            while (!File.Exists(pinFile)) Thread.Sleep(200);
            request.Accept(File.ReadAllText(pinFile).Trim());
            File.Delete(pinFile);
            deferral.Complete();
        };
        var watch = Stopwatch.StartNew();
        var result = await custom.PairAsync(
            global::Windows.Devices.Enumeration.DevicePairingKinds.ConfirmOnly | global::Windows.Devices.Enumeration.DevicePairingKinds.DisplayPin | global::Windows.Devices.Enumeration.DevicePairingKinds.ProvidePin,
            global::Windows.Devices.Enumeration.DevicePairingProtectionLevel.Default, parameters);
        Console.WriteLine($"pair: {result.Status} in {watch.Elapsed.TotalSeconds:0.0}s");
    }
    var t = Stopwatch.StartNew();
    var device = await global::Windows.Devices.WiFiDirect.WiFiDirectDevice.FromIdAsync(info.Id, parameters);
    Console.WriteLine($"connect: {device?.ConnectionStatus} in {t.Elapsed.TotalSeconds:0.0}s");
    if (device is null) return 4;
    foreach (var pair in device.GetConnectionEndpointPairs())
        Console.WriteLine($"  local {pair.LocalHostName} remote {pair.RemoteHostName}");
    await Task.Delay(TimeSpan.FromSeconds(150));
    device.Dispose();
    return 0;
}
