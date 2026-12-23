using System.ComponentModel;
using System.Text;
using PhantomPad.Core.Transport;
using PhantomPad.Windows.Network;
using ICommandExecutor = PhantomPad.Windows.Network.ICommandExecutor;

namespace PhantomPad.App.ViewModels;

internal enum NetworkAdapterStatus
{
    Ready,
    Usable,
    NeedsFix,
    NotRecommended,
}

internal sealed record NetworkAdapterStatusRow(
    string Name,
    string LinkType,
    string AddressText,
    string ProfileText,
    NetworkAdapterStatus Status,
    string StatusLabel,
    bool CanMakePrivate,
    string Note = "")
{
    public bool HasNote => !string.IsNullOrEmpty(Note);
}

internal sealed class NetworkCheckViewModel
{
    private readonly Func<NetworkCheckResult> _runCheck;
    private readonly ICommandExecutor _executor;
    private readonly string _executablePath;
    private readonly Func<bool> _getAllowPublic;
    private readonly Action<bool>? _setAllowPublic;
    private readonly Func<bool> _checkFirewallRule;

    public NetworkCheckViewModel(
        Func<NetworkCheckResult>? runCheck = null,
        ICommandExecutor? executor = null,
        string? executablePath = null,
        Func<bool>? getAllowPublic = null,
        Action<bool>? setAllowPublic = null,
        Func<bool>? checkFirewallRule = null)
    {
        _runCheck = runCheck ?? NetworkInfo.RunNetworkCheck;
        _executor = executor ?? SystemCommandExecutor.Instance;
        _executablePath = executablePath ?? Environment.ProcessPath ?? string.Empty;
        _getAllowPublic = getAllowPublic ?? (static () => false);
        _setAllowPublic = setAllowPublic;
        _checkFirewallRule = checkFirewallRule ?? (() => NetworkRemediation.CheckFirewallRuleExists(_executor));
    }

    public event Action? Changed;
    public event Action? NetworkProfileChanged;

    public string HeadlineText { get; private set; } = "Run a check to inspect your network.";
    public bool HasWarnings { get; private set; }
    public int IssueCount { get; private set; }
    public bool HasFirewallRule { get; private set; }
    public string FirewallStatusText => HasFirewallRule ? "Allowed on private networks" : "Rule missing";
    public bool ShowCreateFirewallButton => !HasFirewallRule;
    public string SummaryText { get; private set; } = string.Empty;
    public string FeedbackMessage { get; private set; } = string.Empty;
    public bool FeedbackIsError { get; private set; }
    public bool IsBusy { get; private set; }

    public IReadOnlyList<NetworkAdapterStatusRow> Adapters { get; private set; } = [];
    public IReadOnlyList<NetworkAdapterStatusRow> OtherAdapters { get; private set; } = [];
    public bool HasPublicAdapter { get; private set; }
    public bool ShowWifiPowerAdvice { get; private set; }
    public string WifiGuidanceText { get; private set; } = string.Empty;
    public bool AllowPublic => _getAllowPublic();
    public string AllowPublicWarningText =>
        "Public networks let other devices on the same network reach PhantomPad. Keep this off unless you trust the network.";

    public void Refresh()
    {
        NetworkCheckResult result = _runCheck();
        bool allowPublic = _getAllowPublic();

        HasWarnings = result.Warnings.Count > 0;
        SummaryText = FormatPlainLanguage(result);
        ShowWifiPowerAdvice = result.WifiPowerSave != WifiPowerSaveState.MaximumPerformance;
        WifiGuidanceText = FormatWifiGuidance(result);

        var rows = new List<NetworkAdapterStatusRow>(result.Adapters.Count);
        var otherRows = new List<NetworkAdapterStatusRow>();
        bool hasPublic = false;
        int needsFixCount = 0;
        for (int i = 0; i < result.Adapters.Count; i++)
        {
            NetworkAdapterInfo a = result.Adapters[i];
            if (!a.IsUp)
                continue;

            string addressText = string.IsNullOrEmpty(a.IPv4Address) ? "No IPv4" : a.IPv4Address;
            string linkType = FormatLinkType(a.Type);
            string profileText = FormatProfileLabel(a.Category);

            if (NetworkInfo.IsVirtualOrTunnelAdapter(a))
            {
                otherRows.Add(new NetworkAdapterStatusRow(
                    Name: a.Name,
                    LinkType: linkType,
                    AddressText: addressText,
                    ProfileText: profileText,
                    Status: NetworkAdapterStatus.Usable,
                    StatusLabel: string.Empty,
                    CanMakePrivate: false));
                continue;
            }

            bool canMakePrivate = a.Type != NetworkAdapterType.Tether && a.Category == NetworkCategory.Public;
            if (canMakePrivate)
                hasPublic = true;

            NetworkAdapterStatus status = ClassifyAdapterStatus(a, allowPublic, result.ConnectedWifiBand, result.WifiPowerSave);
            if (status == NetworkAdapterStatus.NeedsFix)
                needsFixCount++;
            string statusLabel = GetStatusLabel(status);

            string note = a.Type == NetworkAdapterType.Wifi && result.ConnectedWifiBand == WifiBand.Band24GHz
                ? "2.4 GHz Wi-Fi works, but can lag when the band is busy; USB tethering is steadier."
                : string.Empty;

            rows.Add(new NetworkAdapterStatusRow(
                Name: a.Name,
                LinkType: linkType,
                AddressText: addressText,
                ProfileText: profileText,
                Status: status,
                StatusLabel: statusLabel,
                CanMakePrivate: canMakePrivate,
                Note: note));
        }

        Adapters = rows;
        OtherAdapters = otherRows;
        HasPublicAdapter = hasPublic;
        IssueCount = needsFixCount;
        HeadlineText = FormatIssueHeadline(needsFixCount);
        HasFirewallRule = _checkFirewallRule();
        Changed?.Invoke();
    }

    public void SetAllowPublic(bool allowPublic)
    {
        if (AllowPublic == allowPublic)
            return;

        _setAllowPublic?.Invoke(allowPublic);
        Refresh();
    }

    public void ClearFeedback()
    {
        if (string.IsNullOrEmpty(FeedbackMessage) && !FeedbackIsError)
            return;

        FeedbackMessage = string.Empty;
        FeedbackIsError = false;
        Changed?.Invoke();
    }

    public void SetBusy(bool busy)
    {
        IsBusy = busy;
        Changed?.Invoke();
    }

    public void MarkNetworkPrivate()
    {
        RunElevatedTask(
            ElevatedTask.SetPrivate,
            "Active Public network(s) marked Private.",
            "Could not mark the network as Private.",
            noOpMessage: "No active Public network found.");
    }

    public void CreateFirewallRule()
    {
        RunElevatedTask(
            ElevatedTask.AddFirewall,
            "Created the PhantomPad firewall rule (UDP, Private networks, local subnet).",
            "Could not create the PhantomPad firewall rule.");
    }

    public void ShowWifiPowerSettings()
    {
        try
        {
            ProcessCommandSpec cmd = NetworkRemediation.BuildShowWifiPowerSettingsCommand();
            int exitCode = _executor.Run(cmd, waitForExit: false);
            if (exitCode == 0)
                SetFeedback("Opened Windows Power Options. Set Wireless Adapter Settings -> Power Saving Mode to Maximum Performance.", isError: false);
            else
                SetFeedback($"Could not open Windows Power Options (exit code {exitCode}).", isError: true);
        }
        catch (Exception ex)
        {
            SetFeedback($"Could not open Windows Power Options: {ex.Message}", isError: true);
        }
    }

    private void RunElevatedTask(
        ElevatedTask task,
        string successMessage,
        string failureMessage,
        string? noOpMessage = null)
    {
        if (!NetworkRemediation.TryBuildElevationCommand(_executablePath, task, out ProcessCommandSpec spec))
        {
            SetFeedback("Cannot locate the PhantomPad executable for elevation.", isError: true);
            return;
        }

        try
        {
            int exitCode = _executor.Run(spec, waitForExit: true);
            if (exitCode == ElevatedTaskRunner.ExitSuccess)
            {
                SetFeedback(successMessage, isError: false);
                if (task == ElevatedTask.SetPrivate)
                    NetworkProfileChanged?.Invoke();
            }
            else if (exitCode == ElevatedTaskRunner.ExitNoOp && noOpMessage is not null)
                SetFeedback(noOpMessage, isError: false);
            else
                SetFeedback($"{failureMessage} (exit code {exitCode}).", isError: true);
        }
        catch (Win32Exception ex) when (ElevatedTaskRunner.IsUacCancelled(ex))
        {
            SetFeedback("Administrator permission was cancelled.", isError: true);
        }
        catch (Exception ex)
        {
            SetFeedback($"{failureMessage} {ex.Message}", isError: true);
        }

        try
        {
            Refresh();
        }
        catch (Exception ex)
        {
            if (!FeedbackIsError)
                SetFeedback($"Action completed, but network refresh failed: {ex.Message}", isError: true);
        }
    }

    private void SetFeedback(string message, bool isError)
    {
        FeedbackMessage = message;
        FeedbackIsError = isError;
        Changed?.Invoke();
    }

    public static string FormatIssueHeadline(int needsFixCount) => needsFixCount switch
    {
        <= 0 => "No problems found",
        1 => "1 adapter needs a fix.",
        _ => $"{needsFixCount} adapters need a fix.",
    };

    public static string FormatHeadline(NetworkCheckResult check)
    {
        ArgumentNullException.ThrowIfNull(check);
        return check.Warnings.Count switch
        {
            0 => "Your network looks ready for PhantomPad.",
            1 => "1 network issue may block or slow down your connection.",
            _ => $"{check.Warnings.Count} network issues may block or slow down your connection.",
        };
    }

    public static string FormatPlainLanguage(NetworkCheckResult check)
    {
        ArgumentNullException.ThrowIfNull(check);

        var sb = new StringBuilder();
        sb.AppendLine("Active connections:");

        int activeCount = 0;
        for (int i = 0; i < check.Adapters.Count; i++)
        {
            NetworkAdapterInfo a = check.Adapters[i];
            if (!a.IsUp)
                continue;

            activeCount++;
            string kindLabel = FormatLinkType(a.Type);
            string profileLabel = a.Category switch
            {
                NetworkCategory.Private => "Private (recommended)",
                NetworkCategory.Public => "Public (blocks local discovery/packets)",
                NetworkCategory.DomainAuthenticated => "Domain",
                _ => "Unknown profile",
            };
            string ip = string.IsNullOrEmpty(a.IPv4Address) ? "no IPv4" : a.IPv4Address;
            sb.AppendLine($"  • {a.Name} ({kindLabel}, {ip}) — {profileLabel}");
        }

        if (activeCount == 0)
            sb.AppendLine("  • No active network adapters detected.");

        sb.AppendLine();
        sb.AppendLine("Wi-Fi status:");
        sb.AppendLine($"  • Band: {DescribeWifiBand(check.ConnectedWifiBand)}");
        sb.AppendLine($"  • Power saving: {DescribePowerSave(check.WifiPowerSave)}");

        if (check.Warnings.Count > 0)
        {
            sb.AppendLine();
            sb.AppendLine("What to fix:");
            for (int i = 0; i < check.Warnings.Count; i++)
                sb.AppendLine($"  ! {check.Warnings[i]}");
        }

        return sb.ToString().TrimEnd();
    }

    internal static NetworkAdapterStatus ClassifyAdapterStatus(
        NetworkAdapterInfo adapter,
        bool allowPublic,
        WifiBand wifiBand,
        WifiPowerSaveState powerSave)
    {
        if (!InterfacePolicy.IsAdapterAllowed(adapter, allowPublic))
            return NetworkAdapterStatus.NeedsFix;

        if (adapter.Type != NetworkAdapterType.Tether &&
            adapter.Category == NetworkCategory.Public &&
            allowPublic)
            return NetworkAdapterStatus.NotRecommended;

        if (adapter.Type == NetworkAdapterType.Wifi &&
            powerSave == WifiPowerSaveState.PowerSavingEnabled)
            return NetworkAdapterStatus.NotRecommended;

        if (adapter.Type == NetworkAdapterType.Wifi &&
            wifiBand == WifiBand.Band24GHz)
            return NetworkAdapterStatus.Usable;

        return NetworkAdapterStatus.Ready;
    }

    internal static string GetStatusLabel(NetworkAdapterStatus status) => status switch
    {
        NetworkAdapterStatus.Ready => "Ready",
        NetworkAdapterStatus.Usable => "Usable",
        NetworkAdapterStatus.NeedsFix => "Needs a fix",
        NetworkAdapterStatus.NotRecommended => "Not recommended",
        _ => "Ready",
    };

    internal static string FormatLinkType(NetworkAdapterType type) => type switch
    {
        NetworkAdapterType.Wifi => "Wi-Fi",
        NetworkAdapterType.Ethernet => "Ethernet",
        NetworkAdapterType.Tether => "USB tethering",
        NetworkAdapterType.BluetoothTether => "Bluetooth tethering",
        NetworkAdapterType.Loopback => "Loopback",
        _ => "Other",
    };

    private static string FormatProfileLabel(NetworkCategory category) => category switch
    {
        NetworkCategory.Private => "Private",
        NetworkCategory.Public => "Public",
        NetworkCategory.DomainAuthenticated => "Domain",
        _ => "Unknown",
    };

    private static string FormatWifiGuidance(NetworkCheckResult check) => check.WifiPowerSave switch
    {
        WifiPowerSaveState.MaximumPerformance => string.Empty,
        WifiPowerSaveState.PowerSavingEnabled =>
            "Wi-Fi power saving is enabled and can cause input jitter; set Power Saving Mode to Maximum Performance.",
        _ => "Wi-Fi power saving can add input jitter; set Power Saving Mode to Maximum Performance.",
    };

    private static string DescribeWifiBand(WifiBand band) => band switch
    {
        WifiBand.Band5GHz => "5 GHz (good for low latency)",
        WifiBand.Band6GHz => "6 GHz (good for low latency)",
        WifiBand.Band24GHz => "2.4 GHz (works, but can lag when the band is busy; USB tethering is steadier)",
        _ => "Not connected or unknown",
    };

    private static string DescribePowerSave(WifiPowerSaveState state) => state switch
    {
        WifiPowerSaveState.MaximumPerformance => "Maximum Performance (good)",
        WifiPowerSaveState.PowerSavingEnabled => "Power saving enabled (can cause input jitter)",
        _ => "Unknown",
    };
}
