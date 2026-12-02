using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;

namespace FastShare.Windows.Tests;

// Windows are opened one test at a time: loading the same XAML on several threads at once can fail inside WPF.
[Collection("MainWindow")]
public class MainWindowModeTests
{
    [Fact]
    public void SenderScreenDoesNotRequireManualRefreshToFindPhones()
    {
        Exception? failure = null;
        var uiThread = new Thread(() =>
        {
            try
            {
                var window = new MainWindow();
                Assert.Null(window.FindName("FindPhonesButton"));
                Assert.NotNull(window.FindName("DiscoveryStatus"));
            }
            catch (Exception error)
            {
                failure = error;
            }
        });
        uiThread.SetApartmentState(ApartmentState.STA);
        uiThread.Start();
        uiThread.Join();
        if (failure is not null) throw failure;
    }

    [Fact]
    public void SidebarSwitchesBetweenSendDevicesAndSettings()
    {
        Exception? failure = null;
        var uiThread = new Thread(() =>
        {
            try
            {
                var window = new MainWindow();
                var send = Assert.IsType<ScrollViewer>(window.FindName("SendPage"));
                var devices = Assert.IsType<ScrollViewer>(window.FindName("DevicesPage"));
                var devicesNav = Assert.IsType<RadioButton>(window.FindName("DevicesNav"));
                Assert.Equal(Visibility.Visible, send.Visibility);
                Assert.Equal(Visibility.Collapsed, devices.Visibility);
                Assert.NotNull(window.FindName("ChooseFilesButton"));
                Assert.NotNull(window.FindName("PeerDevices"));

                devicesNav.IsChecked = true;
                Assert.Equal(Visibility.Collapsed, send.Visibility);
                Assert.Equal(Visibility.Visible, devices.Visibility);
                Assert.NotNull(window.FindName("TrustedList"));
            }
            catch (Exception error)
            {
                failure = error;
            }
        });
        uiThread.SetApartmentState(ApartmentState.STA);
        uiThread.Start();
        uiThread.Join();
        if (failure is not null) throw failure;
    }
}
