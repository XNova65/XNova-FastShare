using System.Net;
using System.Net.NetworkInformation;
using FastShare.Windows.Networking;

namespace FastShare.Windows.Tests;

public class LanTransferServerNetworkTests
{
    [Fact]
    public void ReceiverPrefersWifiOverEarlierVirtualEthernetAdapter()
    {
        var candidates = new[]
        {
            new LanTransferServer.Ipv4InterfaceCandidate(NetworkInterfaceType.Ethernet, IPAddress.Parse("192.168.21.1"), true),
            new LanTransferServer.Ipv4InterfaceCandidate(NetworkInterfaceType.Wireless80211, IPAddress.Parse("192.168.0.105"), true),
        };

        var result = LanTransferServer.SelectLocalIpv4Address(candidates);

        Assert.Equal(IPAddress.Parse("192.168.0.105"), result);
    }

    [Fact]
    public void ReceiverSkipsInterfacesWithoutGatewayAndApipaAddresses()
    {
        var candidates = new[]
        {
            new LanTransferServer.Ipv4InterfaceCandidate(NetworkInterfaceType.Wireless80211, IPAddress.Parse("169.254.1.20"), true),
            new LanTransferServer.Ipv4InterfaceCandidate(NetworkInterfaceType.Wireless80211, IPAddress.Parse("192.168.4.20"), false),
            new LanTransferServer.Ipv4InterfaceCandidate(NetworkInterfaceType.Ethernet, IPAddress.Parse("192.168.21.1"), true),
        };

        var result = LanTransferServer.SelectLocalIpv4Address(candidates);

        Assert.Equal(IPAddress.Parse("192.168.21.1"), result);
    }

    [Fact]
    public void WindowsDiscoveryKeepsOnlyWifiWhenWifiAndEthernetShareASubnet()
    {
        var candidates = new[]
        {
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Ethernet,
                IPAddress.Parse("192.168.0.20"), IPAddress.Parse("255.255.255.0"), true),
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Wireless80211,
                IPAddress.Parse("192.168.0.105"), IPAddress.Parse("255.255.255.0"), true),
        };

        var endpoints = LanDiscoveryService.SelectBroadcastEndpoints(candidates);

        var endpoint = Assert.Single(endpoints);
        Assert.Equal(IPAddress.Parse("192.168.0.105"), endpoint.LocalAddress);
        Assert.Equal(IPAddress.Parse("192.168.0.255"), endpoint.BroadcastAddress);
    }

    [Fact]
    public void WindowsDiscoveryFallsBackToEthernetWhenWifiIsUnavailable()
    {
        var candidates = new[]
        {
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Ethernet,
                IPAddress.Parse("192.168.21.1"), IPAddress.Parse("255.255.255.0"), true),
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Wireless80211,
                IPAddress.Parse("169.254.1.20"), IPAddress.Parse("255.255.0.0"), false),
        };

        var endpoint = Assert.Single(LanDiscoveryService.SelectBroadcastEndpoints(candidates));

        Assert.Equal(IPAddress.Parse("192.168.21.1"), endpoint.LocalAddress);
        Assert.Equal(IPAddress.Parse("192.168.21.255"), endpoint.BroadcastAddress);
    }

    [Fact]
    public void WindowsDiscoveryAnnouncesOnWifiAndEthernetWhenTheyAreDifferentNetworks()
    {
        var candidates = new[]
        {
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Wireless80211,
                IPAddress.Parse("192.168.0.105"), IPAddress.Parse("255.255.255.0"), true),
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Ethernet,
                IPAddress.Parse("10.0.0.7"), IPAddress.Parse("255.255.255.0"), true),
        };

        var endpoints = LanDiscoveryService.SelectBroadcastEndpoints(candidates);

        Assert.Equal(2, endpoints.Count);
        var wifi = Assert.Single(endpoints, item => item.LocalAddress.Equals(IPAddress.Parse("192.168.0.105")));
        Assert.Equal(IPAddress.Parse("192.168.0.255"), wifi.BroadcastAddress);
        var cable = Assert.Single(endpoints, item => item.LocalAddress.Equals(IPAddress.Parse("10.0.0.7")));
        Assert.Equal(IPAddress.Parse("10.0.0.255"), cable.BroadcastAddress);
    }

    [Fact]
    public void WindowsDiscoveryIgnoresEthernetWithoutGatewayEvenNextToWifiOnAnotherNetwork()
    {
        var candidates = new[]
        {
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Wireless80211,
                IPAddress.Parse("192.168.0.105"), IPAddress.Parse("255.255.255.0"), true),
            new LanDiscoveryService.LanInterfaceCandidate(NetworkInterfaceType.Ethernet,
                IPAddress.Parse("192.168.21.1"), IPAddress.Parse("255.255.255.0"), false),
        };

        var endpoint = Assert.Single(LanDiscoveryService.SelectBroadcastEndpoints(candidates));

        Assert.Equal(IPAddress.Parse("192.168.0.105"), endpoint.LocalAddress);
    }
}
