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
        VelopackApp.Build().Run();
        var app = new App();
        app.InitializeComponent();
        app.Run();
    }
}
