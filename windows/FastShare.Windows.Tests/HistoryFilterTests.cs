using FastShare.Windows.Background;

namespace FastShare.Windows.Tests;

public class HistoryFilterTests
{
    private static HistoryEntry Entry(string peer, bool received, params string[] paths) =>
        new(DateTime.Now, received, peer, paths, 1, null);

    private static readonly HistoryEntry Holiday = Entry("Redmi", true, @"C:\Users\someone\Pictures\Holiday.JPG");
    private static readonly HistoryEntry Report = Entry("Redmi", false, @"C:\Users\someone\Documents\report.pdf");
    private static readonly HistoryEntry Clip = Entry("M35", true, @"C:\Users\someone\Videos\clip.mp4");
    private static readonly HistoryEntry Beach = Entry("Work laptop", false, @"C:\Users\someone\Pictures\beach.heic", @"C:\Users\someone\Pictures\notes.txt");
    private static readonly HistoryEntry[] All = [Holiday, Report, Clip, Beach];

    [Fact]
    public void Empty_query_with_All_returns_everything()
    {
        Assert.Equal(All, History.Filter(All, "", HistoryFilter.All));
        Assert.Equal(All, History.Filter(All, "   ", HistoryFilter.All));
        Assert.Equal(All, History.Filter(All, null, HistoryFilter.All));
    }

    [Fact]
    public void Query_matches_part_of_a_file_name_ignoring_case()
    {
        Assert.Equal([Holiday], History.Filter(All, "holi", HistoryFilter.All));
        Assert.Equal([Report], History.Filter(All, "PORT", HistoryFilter.All));
        Assert.Equal([Beach], History.Filter(All, "notes", HistoryFilter.All));
    }

    [Fact]
    public void Query_does_not_match_the_folder_part_of_a_path()
    {
        Assert.Empty(History.Filter(All, "Pictures", HistoryFilter.All));
    }

    [Fact]
    public void Query_matches_the_device_name()
    {
        Assert.Equal([Holiday, Report], History.Filter(All, "redmi", HistoryFilter.All));
        Assert.Equal([Beach], History.Filter(All, "laptop", HistoryFilter.All));
    }

    [Fact]
    public void Query_with_no_match_returns_nothing() => Assert.Empty(History.Filter(All, "zzz", HistoryFilter.All));

    [Fact]
    public void Photos_keeps_image_extensions_only() => Assert.Equal([Holiday, Beach], History.Filter(All, "", HistoryFilter.Photos));

    [Theory]
    [InlineData("a.jpg")]
    [InlineData("a.JPEG")]
    [InlineData("a.png")]
    [InlineData("a.heic")]
    [InlineData("a.heif")]
    [InlineData("a.webp")]
    [InlineData("a.gif")]
    public void Photos_covers_every_image_extension(string name)
    {
        var entry = Entry("p", true, @"C:\x\" + name);
        Assert.Equal([entry], History.Filter([entry], "", HistoryFilter.Photos));
    }

    [Theory]
    [InlineData("a.jpg.zip")]
    [InlineData("jpg")]
    public void Photos_leaves_other_files_out(string name) => Assert.Empty(History.Filter([Entry("p", true, @"C:\x\" + name)], "", HistoryFilter.Photos));

    [Fact]
    public void Received_and_Sent_follow_the_direction()
    {
        Assert.Equal([Holiday, Clip], History.Filter(All, "", HistoryFilter.Received));
        Assert.Equal([Report, Beach], History.Filter(All, "", HistoryFilter.Sent));
    }

    [Fact]
    public void Filters_combine_with_the_query()
    {
        Assert.Equal([Holiday], History.Filter(All, "redmi", HistoryFilter.Photos));
        Assert.Equal([Clip], History.Filter(All, "m35", HistoryFilter.Received));
        Assert.Empty(History.Filter(All, "m35", HistoryFilter.Sent));
    }
}
