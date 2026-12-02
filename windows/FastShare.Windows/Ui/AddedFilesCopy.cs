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
}
