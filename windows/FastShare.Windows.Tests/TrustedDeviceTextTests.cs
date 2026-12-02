using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

public class TrustedDeviceTextTests
{
    [Fact]
    public void ItsTextIsJustTheNameNeverTheLinkSecret()
    {
        // Lists and screen readers turn a paired device into text; that must never include the secret that lets two
        // devices find each other over Bluetooth, or the device's address.
        var device = new TrustedDevice(new string('a', 64), "Galaxy M35", DateTimeOffset.UnixEpoch, "192.168.0.101", 39771,
            "336b4767366b08987d8b1c236d39c0d5cb7cafb53fc050a2222dbff2690081e5");

        Assert.Equal("Galaxy M35", device.ToString());
        Assert.DoesNotContain("336b4767", $"{device}");
    }
}

public class NearbyPeerTextTests
{
    [Fact]
    public void ItsTextIsJustTheName()
    {
        // The nearby list is read aloud by screen readers: the device's name, not its address and certificate.
        var peer = new NearbyPeer("bcdc0b4a", "Redmi 9 Power", "192.168.0.105", 39771, "bcdc0b4a", new string('b', 64));
        Assert.Equal("Redmi 9 Power", peer.ToString());
    }
}
