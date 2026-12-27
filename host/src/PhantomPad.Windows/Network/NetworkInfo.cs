using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.Versioning;
using System.Text;
using PhantomPad.Core.Transport;

namespace PhantomPad.Windows.Network;

public enum WifiPowerSaveState
{
    Unknown = 0,
    MaximumPerformance = 1,
    PowerSavingEnabled = 2,
}

public enum WifiBand
{
    Unknown = 0,
    Band24GHz = 1,
    Band5GHz = 2,
    Band6GHz = 3,
}

public sealed record NetworkCheckResult(
    IReadOnlyList<NetworkAdapterInfo> Adapters,
    WifiPowerSaveState WifiPowerSave,
    WifiBand ConnectedWifiBand,
    IReadOnlyList<string> Warnings);

[SupportedOSPlatform("windows")]
public static class NetworkInfo
{
    public static IReadOnlyList<NetworkAdapterInfo> GetAdapters()
    {
        Dictionary<Guid, NetworkCategory> categories = NetworkListManagerInterop.GetAdapterCategories();
        var list = new List<NetworkAdapterInfo>();

        foreach (NetworkInterface nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.NetworkInterfaceType == NetworkInterfaceType.Loopback)
                continue;

            IPInterfaceProperties ipProps = nic.GetIPProperties();
            IPv4InterfaceProperties? ipv4Props = null;
            try
            {
                ipv4Props = ipProps.GetIPv4Properties();
            }
            catch
            {
            }

            int ifIndex = ipv4Props?.Index ?? 0;
            string ipv4 = string.Empty;
            string ipv4Mask = string.Empty;
            foreach (UnicastIPAddressInformation addr in ipProps.UnicastAddresses)
            {
                if (addr.Address.AddressFamily == AddressFamily.InterNetwork)
                {
                    ipv4 = addr.Address.ToString();
                    ipv4Mask = addr.IPv4Mask?.ToString() ?? string.Empty;
                    break;
                }
            }

            if (ifIndex <= 0 && string.IsNullOrEmpty(ipv4))
                continue;

            NetworkCategory category = NetworkCategory.Unknown;
            if (Guid.TryParse(nic.Id, out Guid adapterGuid) &&
                categories.TryGetValue(adapterGuid, out NetworkCategory mapped))
            {
                category = mapped;
            }

            NetworkAdapterType type = ClassifyAdapterType(nic.NetworkInterfaceType, nic.Name, nic.Description);
            bool isUp = nic.OperationalStatus == OperationalStatus.Up;

            list.Add(new NetworkAdapterInfo(
                InterfaceIndex: ifIndex,
                Id: nic.Id,
                Name: nic.Name,
                Description: nic.Description,
                IPv4Address: ipv4,
                Type: type,
                Category: category,
                IsUp: isUp,
                IPv4Mask: ipv4Mask));
        }

        return list;
    }

    public static NetworkAdapterType ClassifyAdapterType(
        NetworkInterfaceType interfaceType,
        string? name,
        string? description)
    {
        if (interfaceType == NetworkInterfaceType.Loopback)
            return NetworkAdapterType.Loopback;

        string combined = $"{name} {description}".ToLowerInvariant();
        if (combined.Contains("remote ndis", StringComparison.Ordinal) ||
            combined.Contains("rndis", StringComparison.Ordinal) ||
            combined.Contains("usb ethernet", StringComparison.Ordinal) ||
            combined.Contains("tether", StringComparison.Ordinal) ||
            combined.Contains("android", StringComparison.Ordinal) ||
            combined.Contains("apple mobile device", StringComparison.Ordinal))
        {
            return NetworkAdapterType.Tether;
        }

        if (IsVirtualOrTunnelName(name, description))
            return NetworkAdapterType.Other;

        if (combined.Contains("bluetooth", StringComparison.Ordinal) ||
            combined.Contains("bthpan", StringComparison.Ordinal) ||
            combined.Contains("personal area network", StringComparison.Ordinal))
        {
            return NetworkAdapterType.BluetoothTether;
        }

        if (interfaceType is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Wwanpp or NetworkInterfaceType.Wwanpp2)
            return NetworkAdapterType.Wifi;

        if (interfaceType is NetworkInterfaceType.Ethernet or NetworkInterfaceType.GigabitEthernet or NetworkInterfaceType.FastEthernetFx or NetworkInterfaceType.FastEthernetT)
            return NetworkAdapterType.Ethernet;

        return NetworkAdapterType.Other;
    }

    public static bool IsVirtualOrTunnelAdapter(NetworkAdapterInfo adapter)
    {
        ArgumentNullException.ThrowIfNull(adapter);
        return adapter.Type == NetworkAdapterType.Loopback ||
               IsVirtualOrTunnelName(adapter.Name, adapter.Description);
    }

    public static bool IsVirtualOrTunnelName(string? name, string? description)
    {
        return ContainsVirtualPattern(name) || ContainsVirtualPattern(description);
    }

    private static bool ContainsVirtualPattern(string? value)
    {
        if (string.IsNullOrEmpty(value))
            return false;

        return value.Contains("VirtualBox", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("VMware", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("Hyper-V", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("vEthernet", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("WSL", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("TAP", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("TUN", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("Loopback", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("Teredo", StringComparison.OrdinalIgnoreCase) ||
               value.Contains("ISATAP", StringComparison.OrdinalIgnoreCase);
    }

    public const string NotApplicableNoWifi = "N/A (no Wi-Fi adapter)";

    public static bool HasWifiAdapter(IReadOnlyList<NetworkAdapterInfo> adapters)
    {
        ArgumentNullException.ThrowIfNull(adapters);
        for (int i = 0; i < adapters.Count; i++)
        {
            if (adapters[i].Type == NetworkAdapterType.Wifi)
                return true;
        }

        return false;
    }

    public static NetworkCheckResult RunNetworkCheck()
    {
        IReadOnlyList<NetworkAdapterInfo> adapters = GetAdapters();
        if (!HasWifiAdapter(adapters))
            return EvaluateCheck(adapters, WifiPowerSaveState.Unknown, WifiBand.Unknown);

        var wifiIds = new List<string>();
        for (int i = 0; i < adapters.Count; i++)
        {
            if (adapters[i].IsUp && adapters[i].Type == NetworkAdapterType.Wifi)
                wifiIds.Add(adapters[i].Id);
        }

        WifiPowerSaveState powerSave = WifiNativeProbe.ProbePowerSaveState(wifiIds);
        WifiBand wifiBand = wifiIds.Count > 0 ? WifiNativeProbe.ProbeConnectedWifiBand() : WifiBand.Unknown;
        return EvaluateCheck(adapters, powerSave, wifiBand);
    }

    public static NetworkCheckResult EvaluateCheck(
        IReadOnlyList<NetworkAdapterInfo> adapters,
        WifiPowerSaveState wifiPowerSave,
        WifiBand connectedWifiBand)
    {
        ArgumentNullException.ThrowIfNull(adapters);

        var warnings = new List<string>();
        bool hasPublicActive = false;

        for (int i = 0; i < adapters.Count; i++)
        {
            NetworkAdapterInfo a = adapters[i];
            if (a.IsUp && a.Type != NetworkAdapterType.Tether && a.Category == NetworkCategory.Public && !IsVirtualOrTunnelAdapter(a))
            {
                hasPublicActive = true;
                break;
            }
        }

        if (hasPublicActive)
            warnings.Add("Active network profile is Public. Switch Windows network profile to Private (or enable Allow Public Networks) so packets are not blocked.");

        bool hasWifi = HasWifiAdapter(adapters);
        if (hasWifi && wifiPowerSave == WifiPowerSaveState.PowerSavingEnabled)
            warnings.Add("Wi-Fi adapter power saving is enabled. Disable power saving for lower input latency jitter.");

        if (hasWifi && connectedWifiBand == WifiBand.Band24GHz)
            warnings.Add("Wi-Fi is connected on 2.4 GHz. Works, but can lag when the band is busy; USB tethering is steadier.");

        return new NetworkCheckResult(adapters, wifiPowerSave, connectedWifiBand, warnings);
    }

    public static string FormatNetworkCheck(NetworkCheckResult check)
    {
        ArgumentNullException.ThrowIfNull(check);

        var sb = new StringBuilder();
        sb.AppendLine($"Adapters ({check.Adapters.Count}):");
        for (int i = 0; i < check.Adapters.Count; i++)
        {
            NetworkAdapterInfo a = check.Adapters[i];
            string ip = string.IsNullOrEmpty(a.IPv4Address) ? "-" : a.IPv4Address;
            sb.AppendLine($"  [{a.InterfaceIndex}] {a.Name} | type={a.Type} | category={a.Category} | ip={ip} | up={a.IsUp} | {a.Description}");
        }

        bool hasWifi = HasWifiAdapter(check.Adapters);
        sb.AppendLine($"Wi-Fi Power Save: {(hasWifi ? check.WifiPowerSave.ToString() : NotApplicableNoWifi)}");
        sb.AppendLine($"Wi-Fi Band: {(hasWifi ? check.ConnectedWifiBand.ToString() : NotApplicableNoWifi)}");
        if (!hasWifi)
            sb.AppendLine($"Wi-Fi Radio Type: {NotApplicableNoWifi}");
        sb.AppendLine($"Warnings ({check.Warnings.Count}):");
        for (int i = 0; i < check.Warnings.Count; i++)
            sb.AppendLine($"  ! {check.Warnings[i]}");

        sb.AppendLine("Guidance:");
        sb.AppendLine("  - USB tethering: disable USB selective suspend in Windows Power Options for uninterrupted link stability.");
        sb.AppendLine("  - Mobile hotspot: with Mobile Data off, Windows marks the hotspot as \"No Internet\" and WLAN AutoConfig scans other channels, which can knock single-antenna Wi-Fi dongles offline. Keep Mobile Data on or use USB tethering.");

        return sb.ToString();
    }
}

[SupportedOSPlatform("windows")]
public sealed class NetworkAdapterWatcher : IDisposable
{
    private readonly InterfacePolicy _policy;
    private bool _disposed;

    public NetworkAdapterWatcher(InterfacePolicy policy)
    {
        _policy = policy ?? throw new ArgumentNullException(nameof(policy));
        _policy.UpdateAdapters(NetworkInfo.GetAdapters());
        NetworkChange.NetworkAddressChanged += OnNetworkChanged;
        NetworkChange.NetworkAvailabilityChanged += OnNetworkChanged;
    }

    private void OnNetworkChanged(object? sender, EventArgs e)
    {
        if (!_disposed)
            _policy.UpdateAdapters(NetworkInfo.GetAdapters());
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        NetworkChange.NetworkAddressChanged -= OnNetworkChanged;
        NetworkChange.NetworkAvailabilityChanged -= OnNetworkChanged;
    }
}
