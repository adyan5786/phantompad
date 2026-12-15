using System.ComponentModel;
using System.Text;
using PhantomPad.Core.Transport;
using PhantomPad.Windows.Network;
using ICommandExecutor = PhantomPad.Windows.Network.ICommandExecutor;

namespace PhantomPad.App.ViewModels;

internal sealed class NetworkCheckViewModel
{
    private readonly Func<NetworkCheckResult> _runCheck;
    private readonly ICommandExecutor _executor;
    private readonly string _executablePath;

    public NetworkCheckViewModel(
        Func<NetworkCheckResult>? runCheck = null,
        ICommandExecutor? executor = null,
        string? executablePath = null)
    {
        _runCheck = runCheck ?? NetworkInfo.RunNetworkCheck;
        _executor = executor ?? SystemCommandExecutor.Instance;
        _executablePath = executablePath ?? Environment.ProcessPath ?? string.Empty;
    }

    public event Action? Changed;
    public event Action? NetworkProfileChanged;

    public string HeadlineText { get; private set; } = "Run a check to inspect your network.";
    public bool HasWarnings { get; private set; }
    public string SummaryText { get; private set; } = string.Empty;
    public string FeedbackMessage { get; private set; } = string.Empty;
    public bool FeedbackIsError { get; private set; }
    public bool IsBusy { get; private set; }

    public void Refresh()
    {
        NetworkCheckResult result = _runCheck();
        HasWarnings = result.Warnings.Count > 0;
        HeadlineText = FormatHeadline(result);
        SummaryText = FormatPlainLanguage(result);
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
            string kindLabel = a.Type switch
            {
                NetworkAdapterType.Wifi => "Wi-Fi",
                NetworkAdapterType.Ethernet => "Ethernet",
                NetworkAdapterType.Tether => "USB tether",
                NetworkAdapterType.Loopback => "Loopback",
                _ => "Other",
            };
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

    private static string DescribeWifiBand(WifiBand band) => band switch
    {
        WifiBand.Band5GHz => "5 GHz (good for low latency)",
        WifiBand.Band6GHz => "6 GHz (good for low latency)",
        WifiBand.Band24GHz => "2.4 GHz (more interference; 5 GHz or USB tether is better)",
        _ => "Not connected or unknown",
    };

    private static string DescribePowerSave(WifiPowerSaveState state) => state switch
    {
        WifiPowerSaveState.MaximumPerformance => "Maximum Performance (good)",
        WifiPowerSaveState.PowerSavingEnabled => "Power saving enabled (can cause input jitter)",
        _ => "Unknown",
    };
}
