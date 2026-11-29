using FastShare.Windows.Storage;

namespace FastShare.Windows.Tests;

/// <summary>
/// A received file's name decides what the file looks like in Explorer. A right-to-left override or a zero-width
/// character lets "invoice[RLO]fdp.exe" read as "invoiceexe.pdf", so these must never survive into the saved name.
/// </summary>
public class HiddenCharactersInNamesTests
{
    private const char RightToLeftOverride = '‮';

    [Fact]
    public void ARightToLeftOverrideCannotMakeAnExecutableLookLikeAPdf()
    {
        var name = PartialFileStore.SanitizeFileName($"invoice{RightToLeftOverride}fdp.exe");
        Assert.DoesNotContain(RightToLeftOverride, name);
        Assert.EndsWith(".exe", name);
    }

    [Theory]
    [InlineData('‪')] [InlineData('‫')] [InlineData('‬')] [InlineData('‭')] [InlineData('‮')]
    [InlineData('⁦')] [InlineData('⁧')] [InlineData('⁨')] [InlineData('⁩')]
    [InlineData('‎')] [InlineData('‏')] [InlineData('؜')]
    public void EveryDirectionControlIsRemoved(char control)
    {
        Assert.DoesNotContain(control, PartialFileStore.SanitizeFileName($"a{control}b.txt"));
    }

    [Fact]
    public void ZeroWidthCharactersThatHideAnExtensionAreRemoved()
    {
        Assert.Equal("report.pdf.exe", PartialFileStore.SanitizeFileName("report.pdf​.exe"));
        Assert.Equal("report.txt", PartialFileStore.SanitizeFileName("rep⁠ort﻿.t­xt"));
    }

    [Fact]
    public void EmojiAndOtherLanguagesKeepTheirJoinersAndLetters()
    {
        var family = "\U0001F468‍\U0001F469‍\U0001F467.jpg";
        Assert.Equal(family, PartialFileStore.SanitizeFileName(family));
        Assert.Equal("résumé 简历.pdf", PartialFileStore.SanitizeFileName("résumé 简历.pdf"));
    }

    [Fact]
    public void ALoneSurrogateIsReplacedSoTheNameCanBeWritten()
    {
        var name = PartialFileStore.SanitizeFileName("broken\uD800name.txt");
        Assert.DoesNotContain(name, character => char.IsSurrogate(character));
    }
}
