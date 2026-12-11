using System.Net;
using System.Net.NetworkInformation;
using PhantomPad.Core.Transport;
using Xunit;

namespace PhantomPad.Core.Tests.Transport;

public sealed class InterfacePolicyTests
{
    private static NetworkAdapterInfo Adapter(
        int index,
        NetworkAdapterType type,
        NetworkCategory category,
        bool isUp = true) =>
        new(index, $"id-{index}", $"nic-{index}", $"desc-{index}", $"192.168.1.{index}", type, category, isUp);

    [Fact]
    public void DefaultPolicy_AllowsPrivateDomainAndTether_BlocksPublicUnknownAndDown()
    {
        var policy = new InterfacePolicy();
        policy.UpdateAdapters([
            Adapter(10, NetworkAdapterType.Wifi, NetworkCategory.Private),
            Adapter(11, NetworkAdapterType.Ethernet, NetworkCategory.DomainAuthenticated),
            Adapter(12, NetworkAdapterType.Tether, NetworkCategory.Public),
            Adapter(13, NetworkAdapterType.Wifi, NetworkCategory.Public),
            Adapter(14, NetworkAdapterType.Ethernet, NetworkCategory.Unknown),
            Adapter(15, NetworkAdapterType.Ethernet, NetworkCategory.Private, isUp: false),
        ]);

        Assert.True(policy.IsAllowed(10));
        Assert.True(policy.IsAllowed(11));
        Assert.True(policy.IsAllowed(12));
        Assert.False(policy.IsAllowed(13));
        Assert.False(policy.IsAllowed(14));
        Assert.False(policy.IsAllowed(15));
        Assert.False(policy.IsAllowed(0));
        Assert.False(policy.IsAllowed(999));
    }

    [Fact]
    public void AllowPublicNetworks_AllowsPublicAdaptersWhenEnabled()
    {
        var policy = new InterfacePolicy();
        policy.UpdateAdapters([
            Adapter(20, NetworkAdapterType.Wifi, NetworkCategory.Public),
            Adapter(21, NetworkAdapterType.Ethernet, NetworkCategory.Unknown),
        ]);

        Assert.False(policy.IsAllowed(20));
        Assert.False(policy.IsAllowed(21));

        policy.AllowPublicNetworks = true;

        Assert.True(policy.IsAllowed(20));
        Assert.False(policy.IsAllowed(21));
    }

    [Fact]
    public void UpdateAdapters_MidSession_RemovesAndAddsAdapters()
    {
        var policy = new InterfacePolicy();
        policy.UpdateAdapters([
            Adapter(30, NetworkAdapterType.Wifi, NetworkCategory.Private),
            Adapter(31, NetworkAdapterType.Ethernet, NetworkCategory.Private),
        ]);

        Assert.True(policy.IsAllowed(30));
        Assert.True(policy.IsAllowed(31));

        policy.UpdateAdapters([
            Adapter(31, NetworkAdapterType.Ethernet, NetworkCategory.Private),
            Adapter(32, NetworkAdapterType.Tether, NetworkCategory.Unknown),
        ]);

        Assert.False(policy.IsAllowed(30));
        Assert.True(policy.IsAllowed(31));
        Assert.True(policy.IsAllowed(32));
    }

    [Theory]
    [InlineData(NetworkCategory.Private)]
    [InlineData(NetworkCategory.Public)]
    [InlineData(NetworkCategory.Unknown)]
    public void UsbTetherSubnet_IsAllowedSameAsPrivateLanOrHotspot_EvenWhenPhoneIsDefaultGateway(NetworkCategory tetherCategory)
    {
        var policy = new InterfacePolicy(allowPublicNetworks: false);
        var lanAdapter = new NetworkAdapterInfo(40, "lan-1", "Wi-Fi", "LAN/Hotspot", "192.168.43.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true);
        var publicWifi = new NetworkAdapterInfo(41, "wifi-pub", "Wi-Fi 2", "Public Wi-Fi", "10.20.30.40", NetworkAdapterType.Wifi, NetworkCategory.Public, true);
        var usbTether = new NetworkAdapterInfo(42, "rndis-1", "Ethernet 4", "Remote NDIS based Internet Sharing Device", "192.168.42.10", NetworkAdapterType.Tether, tetherCategory, true);

        policy.UpdateAdapters([lanAdapter, publicWifi, usbTether]);

        Assert.True(policy.IsAllowed(lanAdapter.InterfaceIndex));
        Assert.True(policy.IsAllowed(usbTether.InterfaceIndex));
        Assert.False(policy.IsAllowed(publicWifi.InterfaceIndex));
    }

    [Fact]
    public async Task UdpTransport_DropsPacketsWhenAdapterRemovedMidSession()
    {
        int loopbackIndex = GetLoopbackInterfaceIndex();
        var policy = new InterfacePolicy();
        policy.UpdateAdapters([
            Adapter(loopbackIndex, NetworkAdapterType.Ethernet, NetworkCategory.Private),
        ]);

        using var server = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0), policy);
        using var client = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));

        int delivered = 0;
        var firstDelivered = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);

        Task serverTask = server.RunAsync((_, _, _) =>
        {
            Interlocked.Increment(ref delivered);
            firstDelivered.TrySetResult();
        }, cts.Token);

        byte[] payload = [0x50, 0x50, 0x01, 0x40];
        client.Send(payload, server.LocalEndPoint);
        await firstDelivered.Task.WaitAsync(cts.Token);
        Assert.Equal(1, Volatile.Read(ref delivered));
        Assert.Equal(0, server.DroppedByPolicyCount);

        // Remove the adapter mid-session and send again
        policy.UpdateAdapters([]);
        client.Send(payload, server.LocalEndPoint);

        var deadline = DateTime.UtcNow.AddSeconds(2);
        while (server.DroppedByPolicyCount == 0 && DateTime.UtcNow < deadline)
            await Task.Delay(15, cts.Token);

        Assert.True(server.DroppedByPolicyCount >= 1);
        Assert.Equal(1, Volatile.Read(ref delivered));

        cts.Cancel();
        await serverTask;
    }

    private static int GetLoopbackInterfaceIndex()
    {
        foreach (NetworkInterface nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.NetworkInterfaceType == NetworkInterfaceType.Loopback)
                return nic.GetIPProperties().GetIPv4Properties().Index;
        }

        return 1;
    }
}
