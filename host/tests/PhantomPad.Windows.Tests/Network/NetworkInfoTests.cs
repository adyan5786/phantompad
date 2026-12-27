using System.Net.NetworkInformation;
using PhantomPad.Core.Transport;
using PhantomPad.Windows.Network;
using Xunit;

namespace PhantomPad.Windows.Tests.Network;

public sealed class NetworkInfoTests
{
    [Fact]
    public void ClassifyAdapterType_DetectsWifiEthernetTetherAndLoopback()
    {
        Assert.Equal(NetworkAdapterType.Loopback, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Loopback, "Loopback", "Software Loopback"));
        Assert.Equal(NetworkAdapterType.Tether, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Ethernet, "Ethernet 4", "Remote NDIS based Internet Sharing Device"));
        Assert.Equal(NetworkAdapterType.Tether, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Ethernet, "USB", "Android USB Tethering"));
        Assert.Equal(NetworkAdapterType.Wifi, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Wireless80211, "Wi-Fi", "Intel(R) Wi-Fi 6 AX201"));
        Assert.Equal(NetworkAdapterType.BluetoothTether, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Ethernet, "Bluetooth Network Connection", "Bluetooth Device (Personal Area Network)"));
        Assert.Equal(NetworkAdapterType.BluetoothTether, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Ethernet, "PAN", "BthPan Adapter"));
        Assert.Equal(NetworkAdapterType.Ethernet, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Ethernet, "Ethernet", "Realtek PCIe GbE Family Controller"));
    }

    [Fact]
    public void EvaluateCheck_EmitsWarningsForPublicPowerSaveAnd24GHz()
    {
        var adapters = new[]
        {
            new NetworkAdapterInfo(7, "{id-1}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.50", NetworkAdapterType.Wifi, NetworkCategory.Public, true),
        };

        NetworkCheckResult result = NetworkInfo.EvaluateCheck(adapters, WifiPowerSaveState.PowerSavingEnabled, WifiBand.Band24GHz);

        Assert.Equal(3, result.Warnings.Count);
        Assert.Contains(result.Warnings, w => w.Contains("Public", StringComparison.OrdinalIgnoreCase));
        Assert.Contains(result.Warnings, w => w.Contains("power saving", StringComparison.OrdinalIgnoreCase));
        Assert.Contains(result.Warnings, w => w.Contains("2.4 GHz", StringComparison.OrdinalIgnoreCase));

        string formatted = NetworkInfo.FormatNetworkCheck(result);
        Assert.Contains("Wi-Fi", formatted, StringComparison.Ordinal);
        Assert.Contains("Warnings (3):", formatted, StringComparison.Ordinal);
        Assert.Contains("USB selective suspend", formatted, StringComparison.OrdinalIgnoreCase);
        Assert.Contains("Mobile Data", formatted, StringComparison.OrdinalIgnoreCase);
        Assert.Contains("USB tethering", formatted, StringComparison.OrdinalIgnoreCase);
        Assert.DoesNotContain("autoconfig enabled=no", formatted, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public void EvaluateCheck_NoWarningsOnPrivateMaxPerf5GHzOrTetherPublic()
    {
        var adapters = new[]
        {
            new NetworkAdapterInfo(8, "{id-2}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.51", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
            new NetworkAdapterInfo(9, "{id-3}", "USB Tether", "Remote NDIS", "192.168.42.10", NetworkAdapterType.Tether, NetworkCategory.Public, true),
        };

        NetworkCheckResult result = NetworkInfo.EvaluateCheck(adapters, WifiPowerSaveState.MaximumPerformance, WifiBand.Band5GHz);
        Assert.Empty(result.Warnings);
    }

    [Fact]
    public void EvaluateCheck_UsbTetherSubnetWithPhoneAsDefaultGateway_TreatedSameAsPrivateLan()
    {
        NetworkAdapterType tetherType = NetworkInfo.ClassifyAdapterType(
            NetworkInterfaceType.Ethernet,
            "Ethernet 4",
            "Remote NDIS based Internet Sharing Device");
        Assert.Equal(NetworkAdapterType.Tether, tetherType);

        var tetherOnly = new[]
        {
            new NetworkAdapterInfo(12, "{tether}", "Ethernet 4", "Remote NDIS based Internet Sharing Device", "192.168.42.10", tetherType, NetworkCategory.Public, true),
        };
        NetworkCheckResult tetherResult = NetworkInfo.EvaluateCheck(tetherOnly, WifiPowerSaveState.Unknown, WifiBand.Unknown);
        Assert.Empty(tetherResult.Warnings);

        var privateLan = new[]
        {
            new NetworkAdapterInfo(13, "{lan}", "Wi-Fi", "Hotspot/LAN", "192.168.43.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
        };
        NetworkCheckResult lanResult = NetworkInfo.EvaluateCheck(privateLan, WifiPowerSaveState.Unknown, WifiBand.Unknown);
        Assert.Equal(lanResult.Warnings, tetherResult.Warnings);
    }

    [Theory]
    [InlineData("VirtualBox Host-Only Network", "Oracle VirtualBox Host-Only Ethernet Adapter")]
    [InlineData("VMware Network Adapter VMnet1", "VMware Virtual Ethernet Adapter")]
    [InlineData("Hyper-V Virtual Switch", "Microsoft Hyper-V Network Adapter")]
    [InlineData("vEthernet (Default Switch)", "Virtual Adapter")]
    [InlineData("vEthernet (WSL)", "WSL Virtual Ethernet")]
    [InlineData("OpenVPN TAP-Windows6", "TAP-Windows Adapter V9")]
    [InlineData("WireGuard Tunnel", "Wintun Userspace Tunnel")]
    [InlineData("Loopback Pseudo-Interface 1", "Software Loopback Interface")]
    [InlineData("Teredo Tunneling Pseudo-Interface", "Microsoft Teredo Tunneling Adapter")]
    [InlineData("isatap.{1234}", "Microsoft ISATAP Adapter")]
    public void VirtualAndTunnelAdapters_AreClassifiedOtherAndExcludedFromPublicIssueCount(string name, string description)
    {
        Assert.Equal(NetworkAdapterType.Other, NetworkInfo.ClassifyAdapterType(NetworkInterfaceType.Ethernet, name, description));

        var adapters = new[]
        {
            new NetworkAdapterInfo(20, "{virt}", name, description, "172.20.0.1", NetworkAdapterType.Ethernet, NetworkCategory.Public, true),
            new NetworkAdapterInfo(21, "{real}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.50", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
        };

        Assert.True(NetworkInfo.IsVirtualOrTunnelAdapter(adapters[0]));
        Assert.False(NetworkInfo.IsVirtualOrTunnelAdapter(adapters[1]));

        NetworkCheckResult result = NetworkInfo.EvaluateCheck(adapters, WifiPowerSaveState.MaximumPerformance, WifiBand.Band5GHz);
        Assert.Empty(result.Warnings);
    }

    [Fact]
    public void EvaluateCheck_WithoutWifiAdapter_ReportsNotApplicableFieldsAndNoWifiWarnings()
    {
        var adapters = new[]
        {
            new NetworkAdapterInfo(4, "{eth}", "Ethernet", "Realtek PCIe GbE Family Controller", "192.168.1.20", NetworkAdapterType.Ethernet, NetworkCategory.Private, true),
        };

        Assert.False(NetworkInfo.HasWifiAdapter(adapters));

        NetworkCheckResult result = NetworkInfo.EvaluateCheck(adapters, WifiPowerSaveState.PowerSavingEnabled, WifiBand.Band24GHz);
        Assert.Empty(result.Warnings);

        string formatted = NetworkInfo.FormatNetworkCheck(result);
        Assert.Contains($"Wi-Fi Power Save: {NetworkInfo.NotApplicableNoWifi}", formatted, StringComparison.Ordinal);
        Assert.Contains($"Wi-Fi Band: {NetworkInfo.NotApplicableNoWifi}", formatted, StringComparison.Ordinal);
        Assert.Contains($"Wi-Fi Radio Type: {NetworkInfo.NotApplicableNoWifi}", formatted, StringComparison.Ordinal);
        Assert.DoesNotContain("MaximumPerformance", formatted, StringComparison.Ordinal);
        Assert.DoesNotContain("Unknown", formatted, StringComparison.Ordinal);
    }
}
