namespace FastShare.Windows.Ui;

/// <summary>The words shown when files were added to a send that is running (the same as the phone's).</summary>
public static class AddedFilesCopy
{
    public static string Subtitle(int count) => count switch
    {
        <= 0 => "",
        1 => "1 just added · it goes next",
        _ => $"{count} just added · they go next",
    };

    /// <summary>Added files that could not be opened when their turn came.</summary>
    public static string LeftOut(int count) => count switch
    {
        <= 0 => "",
        1 => "1 added file could not be read and was left out",
        _ => $"{count} added files could not be read and were left out",
    };
}
