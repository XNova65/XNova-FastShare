using System.IO;
using FastShare.Windows.Storage;
using Xunit;

namespace FastShare.Windows.Tests;

public sealed class TextShareTests : IDisposable
{
    private readonly string _directory = Path.Combine(Path.GetTempPath(), "fastshare-text-" + Guid.NewGuid().ToString("N"));

    public void Dispose()
    {
        if (Directory.Exists(_directory)) Directory.Delete(_directory, recursive: true);
    }

    [Fact]
    public void TextRoundTripsThroughAFile()
    {
        var path = TextShare.CreateFile("https://example.com/a?b=c — héllo 日本語", _directory);
        Assert.True(TextShare.IsTextFile(path));
        Assert.Equal("https://example.com/a?b=c — héllo 日本語", TextShare.Read(path));
    }

    [Fact]
    public void OnlyFilesWithTheSharedTextNameCount()
    {
        Directory.CreateDirectory(_directory);
        var other = Path.Combine(_directory, "notes.txt");
        File.WriteAllText(other, "hello");
        Assert.False(TextShare.IsTextFile(other));
        Assert.Null(TextShare.Read(other));
    }

    [Fact]
    public void BinaryDataWithTheRightNameIsNotTreatedAsText()
    {
        Directory.CreateDirectory(_directory);
        var fake = Path.Combine(_directory, TextShare.Prefix + "2026-01-01 00-00-00.txt");
        File.WriteAllBytes(fake, [0xFF, 0xFE, 0x00, 0x80, 0xC3, 0x28]);
        Assert.Null(TextShare.Read(fake));
    }

    [Fact]
    public void TooLongOrEmptyTextIsRefused()
    {
        Assert.Throws<ArgumentException>(() => TextShare.CreateFile("   ", _directory));
        Assert.Throws<ArgumentException>(() => TextShare.CreateFile(new string('a', TextShare.MaxBytes + 1), _directory));
    }

    [Fact]
    public void ALargeFileWithTheRightNameStaysAnOrdinaryFile()
    {
        Directory.CreateDirectory(_directory);
        var big = Path.Combine(_directory, TextShare.Prefix + "2026-01-01 00-00-01.txt");
        File.WriteAllBytes(big, new byte[TextShare.MaxBytes + 1]);
        Assert.False(TextShare.IsTextFile(big));
    }
}
