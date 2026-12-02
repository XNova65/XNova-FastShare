using System.IO;
using System.Threading;
using System.Windows;

namespace FastShare.Windows.Tests;

/// <summary>The window's side of adding files to a running send: folders, files that went missing, and the clipboard.</summary>
// Windows are opened one test at a time: loading the same XAML on several threads at once can fail inside WPF.
[Collection("MainWindow")]
public sealed class AddToSendWindowTests : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("fastshare-add").FullName;

    public void Dispose() => Directory.Delete(_root, recursive: true);

    private string NewFile(string name)
    {
        var path = Path.Combine(_root, name);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, name);
        return path;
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
    public void AFolderKeepsItsPlaceForTheDeviceThatDidNotGetIt() => OnUiThread(() =>
    {
        var photo = NewFile(@"Holiday\photo.jpg");
        var extra = NewFile("extra.txt");
        var window = new MainWindow();
        window.SetSelection([Path.Combine(_root, "Holiday")]);
        window.Added.Begin(window.SelectedFiles.ToList(), ["a", "b"]);
        window.SetSelection([extra]);

        Assert.True(window.NextAdded(["b"], stopped: false)!.IsFollowUp);
        Assert.Equal([extra], window.SelectedFiles);
        Assert.Null(window.NextAdded(["b"], stopped: false));

        Assert.Equal([photo, extra], window.SelectedFiles);
        Assert.Equal("Holiday", window.Folders[photo]);
    });

    [Fact]
    public void FilesOfASendThatIsOverAreForgotten() => OnUiThread(() =>
    {
        NewFile(@"Holiday\photo.jpg");
        var extra = NewFile("extra.txt");
        var window = new MainWindow();
        window.SetSelection([Path.Combine(_root, "Holiday")]);
        window.Added.Begin(window.SelectedFiles.ToList(), ["a"]);
        window.SetSelection([extra]);
        window.NextAdded(["a"], stopped: false);
        window.NextAdded([], stopped: false);
        Assert.Equal([extra], window.SelectedFiles);
        Assert.Empty(window.Folders);
    });

    [Fact]
    public void AddedFilesThatWentMissingAreCounted() => OnUiThread(() =>
    {
        var first = NewFile("first.txt");
        var gone = NewFile("gone.txt");
        var kept = NewFile("kept.txt");
        var window = new MainWindow();
        window.SetSelection([first]);
        window.Added.Begin([first], ["a"]);
        window.SetSelection([gone, kept]);
        File.Delete(gone);
        Assert.Equal([kept], window.NextAdded(["a"], stopped: false)!.Files);
        Assert.Equal("1 added file could not be read and was left out", window.AddedNotice);
        Assert.Contains(window.AddedNotice, window.AddedText.Text);
        // Still said once the send has ended, even when nothing was left to send.
        window.SetSelection([first]);
        File.Delete(first);
        Assert.Null(window.NextAdded(["a"], stopped: false));
        Assert.Equal("2 added files could not be read and were left out", window.AddedNotice);
    });

    [Fact]
    public void TheClipboardNeverJoinsARunningSend() => OnUiThread(() =>
    {
        var first = NewFile("first.txt");
        var window = new MainWindow();
        window.SetSelection([first]);
        window.Added.Begin([first], ["a", "b"]);
        window.SendClipboard_Click(window, new RoutedEventArgs());
        Assert.Equal(0, window.Added.Waiting);
        Assert.Equal([first], window.SelectedFiles);
        Assert.Equal("Wait for the current transfer to finish", window.SelectedFilesSummary.Text);
    });
}
