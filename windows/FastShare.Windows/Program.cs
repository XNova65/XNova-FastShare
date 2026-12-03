using Velopack;

namespace FastShare.Windows;

/// <summary>
/// Starts FastShare. Velopack runs first: while an update installs, uninstalls or first runs, it does its part and exits
/// before any window opens, as its documentation requires.
/// </summary>
public static class Program
{
    [STAThread]
    public static void Main(string[] args)
    {
        // Uninstalling takes the right-click menu and the "Send to" shortcut with it.
        VelopackApp.Build().OnBeforeUninstallFastCallback(_ => Background.ShellMenu.RemoveAll()).Run();
        // Data used to live in the installer's folder, which installing replaces: move it to its own folder first.
        Background.AppData.MoveFromInstallFolder();
        var app = new App();
        app.InitializeComponent();
        app.Run();
    }
}
