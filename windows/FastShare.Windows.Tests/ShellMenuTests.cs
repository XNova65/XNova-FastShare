using System.IO;
using System.Threading;
using FastShare.Windows.Background;
using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>
/// "Send with FastShare ›" in Explorer's right-click menu. Everything is checked against a fake registry: tests never
/// write to the real HKCU.
/// </summary>
public sealed class ShellMenuTests : IDisposable
{
    private const string Exe = @"C:\Apps\FastShare\current\FastShare.exe";
    private static readonly string Phone = new('a', 64);
    private static readonly string Laptop = new('b', 64);
    private readonly string _root = Directory.CreateTempSubdirectory("fastshare-shell-").FullName;

    public void Dispose()
    {
        try { Directory.Delete(_root, recursive: true); } catch (IOException) { }
    }

    /// <summary>A registry in memory: key path to its values. Keys are made as values are written, as the real one does.</summary>
    private sealed class FakeRegistry : IShellRegistry
    {
        public readonly Dictionary<string, Dictionary<string, object>> Keys = new(StringComparer.OrdinalIgnoreCase);

        public void Write(string key, string name, object value)
        {
            if (!Keys.TryGetValue(key, out var values)) Keys[key] = values = new Dictionary<string, object>(StringComparer.OrdinalIgnoreCase);
            values[name] = value;
        }

        public void DeleteTree(string key)
        {
            foreach (var path in Keys.Keys.Where(path => path.Equals(key, StringComparison.OrdinalIgnoreCase) ||
                                                         path.StartsWith(key + @"\", StringComparison.OrdinalIgnoreCase)).ToList())
                Keys.Remove(path);
        }

        public object? Value(string key, string name = "") =>
            Keys.TryGetValue(key, out var values) && values.TryGetValue(name, out var value) ? value : null;
    }

    private const string FilesVerb = @"Software\Classes\*\shell\FastShare.Send";
    private const string FoldersVerb = @"Software\Classes\Directory\shell\FastShare.Send";

    private static FakeRegistry Written(params MenuDevice[] devices)
    {
        var registry = new FakeRegistry();
        ShellMenu.Write(registry, ShellMenuLayout.Build(Exe, devices));
        return registry;
    }

    [Fact]
    public void TheVerbIsACascadingSubmenuForFilesAndFolders()
    {
        var registry = Written(new MenuDevice(Phone, "Galaxy M35"));
        foreach (var verb in new[] { FilesVerb, FoldersVerb })
        {
            Assert.Equal("Send with FastShare", registry.Value(verb, "MUIVerb"));
            Assert.Equal("", registry.Value(verb, "SubCommands"));
            Assert.Equal("Player", registry.Value(verb, "MultiSelectModel"));
            Assert.Equal($"\"{Exe}\",0", registry.Value(verb, "Icon"));
            // A command on the parent itself would stop it opening as a submenu.
            Assert.False(registry.Keys.ContainsKey($@"{verb}\command"));
        }
    }

    [Fact]
    public void DevicesComeFirstInOrderThenAnyoneNearbyThenOpen()
    {
        var registry = Written(new MenuDevice(Phone, "Galaxy M35"), new MenuDevice(Laptop, "Redmi Note"));
        var items = registry.Keys.Keys
            .Where(path => path.StartsWith(FilesVerb + @"\shell\", StringComparison.OrdinalIgnoreCase) && !path.EndsWith(@"\command", StringComparison.OrdinalIgnoreCase))
            .Order(StringComparer.OrdinalIgnoreCase)
            .Select(path => registry.Value(path, "MUIVerb"))
            .ToList();
        Assert.Equal(["Galaxy M35", "Redmi Note", "Anyone nearby…", "Open FastShare"], items);
    }

    [Fact]
    public void ChoosingADeviceRunsFastShareWithItsIdNeverItsName()
    {
        var registry = Written(new MenuDevice(Phone, "Galaxy M35"));
        Assert.Equal($"\"{Exe}\" --to {Phone} --send \"%1\"", registry.Value($@"{FilesVerb}\shell\01\command"));
        Assert.Equal($"\"{Exe}\" --send \"%1\"", registry.Value($@"{FilesVerb}\shell\10nearby\command"));
        Assert.Equal($"\"{Exe}\"", registry.Value($@"{FilesVerb}\shell\11open\command"));
        Assert.Equal("Player", registry.Value($@"{FilesVerb}\shell\01", "MultiSelectModel"));
    }

    [Fact]
    public void ANameMadeToBreakTheCommandLineStaysInTheLabelOnly()
    {
        const string evil = "x\" & calc.exe & \"";
        var registry = Written(new MenuDevice(Phone, evil));
        var commands = registry.Keys.Where(pair => pair.Key.EndsWith(@"\command", StringComparison.OrdinalIgnoreCase))
            .Select(pair => (string)pair.Value[""]).ToList();
        Assert.NotEmpty(commands);
        Assert.All(commands, command => Assert.DoesNotContain("calc", command));
        Assert.Equal("x\" && calc.exe && \"", registry.Value($@"{FilesVerb}\shell\01", "MUIVerb"));
    }

    [Fact]
    public void ADeviceWhoseIdIsNotAFingerprintIsLeftOut()
    {
        var registry = Written(new MenuDevice("\" --evil \"", "Odd"), new MenuDevice(Phone, "Galaxy M35"));
        Assert.Equal("Galaxy M35", registry.Value($@"{FilesVerb}\shell\01", "MUIVerb"));
        Assert.Null(registry.Value($@"{FilesVerb}\shell\02", "MUIVerb"));
    }

    [Fact]
    public void AtMostFiveDevicesAreListed()
    {
        var devices = Enumerable.Range(0, 7).Select(i => new MenuDevice(new string((char)('a' + i), 64), $"Device {i}")).ToArray();
        var registry = Written(devices);
        Assert.Equal("Device 4", registry.Value($@"{FilesVerb}\shell\05", "MUIVerb"));
        Assert.False(registry.Keys.ContainsKey($@"{FilesVerb}\shell\06"));
    }

    [Fact]
    public void ALineSeparatesTheDevicesFromAnyoneNearby()
    {
        Assert.Equal(0x20, Written(new MenuDevice(Phone, "Galaxy M35")).Value($@"{FilesVerb}\shell\10nearby", "CommandFlags"));
        // With no paired devices there is nothing above it to separate from.
        Assert.Null(Written().Value($@"{FilesVerb}\shell\10nearby", "CommandFlags"));
    }

    [Theory]
    [InlineData(@"@C:\evil.dll,-1", @"C:\evil.dll,-1")] // "@" would make Explorer load a resource from that file
    [InlineData("@@shell32.dll,-1", "shell32.dll,-1")]
    [InlineData(@"@ @C:\evil.dll,-1", @"C:\evil.dll,-1")]
    [InlineData(" \t@x", "x")]
    [InlineData("@\u200B@x", "x")] // an invisible character between them is removed first
    [InlineData("Tom & Jerry", "Tom && Jerry")] // a single "&" turns the next letter into a keyboard shortcut
    [InlineData("Line\none", "Lineone")]
    [InlineData("invoice\u202Efdp", "invoicefdp")] // right-to-left override
    [InlineData("zero\u200Bwidth", "zerowidth")]
    [InlineData("   ", "Device")]
    [InlineData(null, "Device")]
    public void LabelsAreSafeToShow(string? name, string expected) => Assert.Equal(expected, ShellMenuLayout.Label(name));

    [Fact]
    public void LongNamesAreShortened()
    {
        var label = ShellMenuLayout.Label(new string('x', 100));
        Assert.True(label.Length <= 40);
        Assert.EndsWith("…", label);
    }

    [Fact]
    public void RewritingWithFewerDevicesLeavesNoneBehind()
    {
        var registry = Written(new MenuDevice(Phone, "Galaxy M35"), new MenuDevice(Laptop, "Redmi Note"));
        ShellMenu.Write(registry, ShellMenuLayout.Build(Exe, [new MenuDevice(Laptop, "Redmi Note")]));
        Assert.Equal("Redmi Note", registry.Value($@"{FilesVerb}\shell\01", "MUIVerb"));
        Assert.False(registry.Keys.ContainsKey($@"{FilesVerb}\shell\02"));
    }

    [Fact]
    public void TheOlderSingleVerbIsReplacedNotMixedIn()
    {
        var registry = new FakeRegistry();
        registry.Write($@"{FilesVerb}\command", "", $"\"{Exe}\" --send \"%1\"");
        ShellMenu.Write(registry, ShellMenuLayout.Build(Exe, []));
        Assert.False(registry.Keys.ContainsKey($@"{FilesVerb}\command"));
    }

    [Fact]
    public void TurningItOffRemovesEverything()
    {
        var registry = Written(new MenuDevice(Phone, "Galaxy M35"));
        registry.Write(@"Software\Classes\*\shell\SomethingElse", "MUIVerb", "Not ours");
        ShellMenu.Remove(registry);
        Assert.Equal([@"Software\Classes\*\shell\SomethingElse"], registry.Keys.Keys);
    }

    private static TrustedDevice Paired(string fingerprint, string name) => new(fingerprint, name, DateTimeOffset.UnixEpoch, "192.168.0.10");

    private static HistoryEntry Sent(string peer, int minute, bool received = false) =>
        new(new DateTime(2026, 12, 2, 10, minute, 0), received, peer, ["a.txt"], 10, null);

    [Fact]
    public void TheDeviceSentToMostRecentlyComesFirstThenTheRestByName()
    {
        var trusted = new[] { Paired(new string('1', 64), "Alpha"), Paired(new string('2', 64), "Beta"), Paired(new string('3', 64), "Gamma") };
        var history = new[] { Sent("Beta", 1), Sent("Gamma", 5), Sent("Alpha", 3, received: true), Sent("A stranger", 9) };
        Assert.Equal(["Gamma", "Beta", "Alpha"], ShellMenuLayout.Recent(trusted, history).Select(device => device.Name));
    }

    [Fact]
    public void RecentListsAtMostFive()
    {
        var trusted = Enumerable.Range(0, 8).Select(i => Paired(new string((char)('a' + i), 64), $"D{i}")).ToArray();
        Assert.Equal(5, ShellMenuLayout.Recent(trusted, []).Count);
    }

    [Fact]
    public void TheCommandLineGivesTheDeviceAndThePaths()
    {
        var file = Path.Combine(_root, "photo.jpg");
        File.WriteAllText(file, "x");
        var (target, paths) = ShellMenu.Parse(["--to", Phone, "--send", file]);
        Assert.Equal(Phone, target);
        Assert.Equal([file], paths);
    }

    [Theory]
    [InlineData("../../evil")]
    [InlineData("zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz")]
    [InlineData("")]
    public void AnIdThatIsNotAFingerprintMeansChooseADevice(string id)
    {
        var file = Path.Combine(_root, "photo.jpg");
        File.WriteAllText(file, "x");
        var (target, paths) = ShellMenu.Parse(["--to", id, "--send", file]);
        Assert.Null(target);
        Assert.Equal([file], paths);
    }

    [Fact]
    public void PlainSendHasNoDevice()
    {
        var file = Path.Combine(_root, "photo.jpg");
        File.WriteAllText(file, "x");
        var (target, paths) = ShellMenu.Parse(["--send", file]);
        Assert.Null(target);
        Assert.Equal([file], paths);
        Assert.Empty(ShellMenu.Parse([]).Paths);
    }

    [Fact]
    public void TheHandOffNamesTheDeviceOnALineNoPathCanLookLike()
    {
        var line = ShellMenu.TargetLine(Phone);
        Assert.Equal(Phone, ShellMenu.TargetFrom(line));
        Assert.Null(ShellMenu.TargetFrom(@"C:\Users\me\photo.jpg"));
        Assert.Null(ShellMenu.TargetFrom("?to=../evil"));
    }

    [Fact]
    public void FilesPickedForOneDeviceNeverJoinASendToAnother()
    {
        // Running to the phone, picked the laptop: wait, don't add.
        Assert.Equal(ShellPick.Hold, ShellMenu.Decide(Laptop, paired: true, busy: true, sendingTo: Phone, sendingToSeveral: false));
        // Running to several devices: wait too, even if the laptop is one of them.
        Assert.Equal(ShellPick.Hold, ShellMenu.Decide(Laptop, paired: true, busy: true, sendingTo: null, sendingToSeveral: true));
        // Running to that same device: it takes them.
        Assert.Equal(ShellPick.AddToRunning, ShellMenu.Decide(Phone, paired: true, busy: true, sendingTo: Phone, sendingToSeveral: false));
    }

    [Fact]
    public void AnUnpairedOrMissingDeviceMeansChooseAndAnIdleWindowSendsNow()
    {
        Assert.Equal(ShellPick.Choose, ShellMenu.Decide(null, paired: false, busy: false, null, false));
        Assert.Equal(ShellPick.Choose, ShellMenu.Decide(Phone, paired: false, busy: false, null, false));
        Assert.Equal(ShellPick.SendNow, ShellMenu.Decide(Phone, paired: true, busy: false, null, false));
    }

    [Fact]
    public void ADeviceNoLongerPairedWaitsInsteadOfJoiningTheSendRunning()
    {
        // A device was picked, so its files must not join a send to any device, even the one with the same id.
        Assert.Equal(ShellPick.Hold, ShellMenu.Decide(Phone, paired: false, busy: true, sendingTo: Phone, sendingToSeveral: false));
        Assert.Equal(ShellPick.Hold, ShellMenu.Decide(Laptop, paired: false, busy: true, sendingTo: Phone, sendingToSeveral: false));
        Assert.Equal(ShellPick.Hold, ShellMenu.Decide(Laptop, paired: false, busy: true, sendingTo: null, sendingToSeveral: true));
    }

    [Fact]
    public void SendToGetsAShortcutThatGoesAwayWhenTurnedOff()
    {
        SendTo.Apply(_root, Exe, enabled: true);
        var shortcut = Path.Combine(_root, "FastShare.lnk");
        Assert.True(File.Exists(shortcut));
        SendTo.Apply(_root, Exe, enabled: false);
        Assert.False(File.Exists(shortcut));
    }
}

/// <summary>The window's side: files picked in the right-click menu for one device never go to another.</summary>
[Collection("MainWindow")]
public sealed class ShellMenuWindowTests : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("fastshare-shell-window-").FullName;

    public void Dispose()
    {
        try { Directory.Delete(_root, recursive: true); } catch (IOException) { }
    }

    private static void OnUiThread(Action action)
    {
        Exception? failure = null;
        var thread = new Thread(() => { try { action(); } catch (Exception error) { failure = error; } });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
    }

    [Fact]
    public void FilesPickedForBWhileTheFileDialogForAIsOpenWaitAndNeverGoToA() => OnUiThread(() =>
    {
        var file = Path.Combine(_root, "for-b.txt");
        File.WriteAllText(file, "b");
        var window = new MainWindow();
        var a = new NearbyPeer(new string('a', 32), "Device A", "192.168.0.10", 47000, new string('a', 32), new string('a', 64));
        // Clicking device A with nothing chosen opens the file dialog and waits for files for A.
        window.WaitingForFiles = new DeviceRow(a, "Device A", "My device", System.Windows.Media.Brushes.White);
        Assert.True(window.ShellBusy);

        window.SelectFromShell([file], new string('b', 64));

        // B's files were not made A's selection (which would send them to A); they wait for their turn.
        Assert.Empty(window.SelectedFiles);
        Assert.Equal(1, window.HeldShellSends);
        Assert.NotNull(window.WaitingForFiles);
    });
}
