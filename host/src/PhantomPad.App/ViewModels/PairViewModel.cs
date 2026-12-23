using System.Net;

namespace PhantomPad.App.ViewModels;

internal enum PairFlowState
{
    Idle = 0,
    Waiting = 1,
    PendingRequest = 2,
    Accepted = 3,
    Declined = 4,
    Succeeded = 5,
    TimedOut = 6,
    Failed = 7,
}

internal sealed class PairViewModel
{
    private const string DefaultCode = "— — — — — —";
    private const int DefaultWindowSeconds = 120;
    private const string DefaultStatusMessage =
        "Pairing window is closed. Open it to allow a new device for 120 s.";

    public event Action? Changed;

    public PairFlowState FlowState { get; private set; } = PairFlowState.Idle;
    public bool IsWindowOpen { get; private set; }
    public bool HasPendingRequest { get; private set; }
    public string RequestingDeviceName { get; private set; } = "-";
    public string PairingCode { get; private set; } = DefaultCode;
    public int RemainingSeconds { get; private set; }
    public string RemainingText => IsWindowOpen ? $"{RemainingSeconds} s remaining" : string.Empty;
    public string StatusMessage { get; private set; } = DefaultStatusMessage;

    public bool CanOpenWindow => !IsWindowOpen;
    public bool CanCloseWindow => IsWindowOpen;
    public bool CanAcceptOrDecline => IsWindowOpen && HasPendingRequest;

    public void UpdateRemaining(TimeSpan remaining)
    {
        int seconds = IsWindowOpen ? Math.Max(0, (int)Math.Ceiling(remaining.TotalSeconds)) : 0;
        if (seconds == RemainingSeconds)
            return;

        RemainingSeconds = seconds;
        Changed?.Invoke();
    }

    public void OnWindowOpened(string? endpoint)
    {
        FlowState = PairFlowState.Waiting;
        IsWindowOpen = true;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        RemainingSeconds = DefaultWindowSeconds;
        StatusMessage = FormatOpenedStatusMessage(endpoint);
        Changed?.Invoke();
    }

    private static string FormatOpenedStatusMessage(string? endpoint)
    {
        if (string.IsNullOrWhiteSpace(endpoint))
            return "Pairing window open (120 s). Waiting for phone...";

        string trimmed = endpoint.Trim();
        if (IPEndPoint.TryParse(trimmed, out IPEndPoint? parsed)
            && (parsed.Address.Equals(IPAddress.Any) || parsed.Address.Equals(IPAddress.IPv6Any)))
        {
            return parsed.Port > 0
                ? $"Pairing window open on port {parsed.Port} (120 s). Waiting for phone..."
                : "Pairing window open (120 s). Waiting for phone...";
        }

        if (IPAddress.TryParse(trimmed, out IPAddress? addr)
            && (addr.Equals(IPAddress.Any) || addr.Equals(IPAddress.IPv6Any)))
        {
            return "Pairing window open (120 s). Waiting for phone...";
        }

        return $"Pairing window open on {trimmed} (120 s). Waiting for phone...";
    }

    public void OnRequestReceived(string deviceName, string code6)
    {
        if (!IsWindowOpen)
            return;

        FlowState = PairFlowState.PendingRequest;
        IsWindowOpen = true;
        HasPendingRequest = true;
        RequestingDeviceName = string.IsNullOrWhiteSpace(deviceName) ? "Unknown device" : deviceName;
        PairingCode = string.IsNullOrWhiteSpace(code6) ? DefaultCode : code6;
        StatusMessage = $"Pairing request from '{RequestingDeviceName}'. Verify the 6-digit code.";
        Changed?.Invoke();
    }

    public void OnAcceptedLocally()
    {
        FlowState = PairFlowState.Accepted;
        HasPendingRequest = false;
        StatusMessage = "Accepted. Completing handshake with phone...";
        Changed?.Invoke();
    }

    public void OnDeclinedLocally()
    {
        FlowState = PairFlowState.Declined;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        StatusMessage = "Pairing request declined. Waiting for another request...";
        Changed?.Invoke();
    }

    public void OnPairingSucceeded(string deviceName)
    {
        if (!IsWindowOpen)
            return;

        FlowState = PairFlowState.Succeeded;
        IsWindowOpen = false;
        HasPendingRequest = false;
        RequestingDeviceName = string.IsNullOrWhiteSpace(deviceName) ? "-" : deviceName;
        PairingCode = DefaultCode;
        RemainingSeconds = 0;
        StatusMessage = $"Paired '{RequestingDeviceName}'.";
        Changed?.Invoke();
    }

    public void OnPairingFailed(string reason)
    {
        if (!IsWindowOpen)
            return;

        FlowState = PairFlowState.Failed;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        StatusMessage = $"Pairing failed: {reason}";
        Changed?.Invoke();
    }

    public void OnWindowClosed(string reason)
    {
        if (!IsWindowOpen)
            return;

        FlowState = string.Equals(reason, "Expired", StringComparison.OrdinalIgnoreCase)
            || string.Equals(reason, "Timeout", StringComparison.OrdinalIgnoreCase)
                ? PairFlowState.TimedOut
                : string.Equals(reason, "Completed", StringComparison.OrdinalIgnoreCase)
                    ? PairFlowState.Succeeded
                    : PairFlowState.Idle;
        IsWindowOpen = false;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        RemainingSeconds = 0;
        StatusMessage = $"Pairing window closed ({reason}).";
        Changed?.Invoke();
    }

    public void OnError(string message)
    {
        FlowState = PairFlowState.Failed;
        IsWindowOpen = false;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        RemainingSeconds = 0;
        StatusMessage = $"Unable to start pairing: {message}";
        Changed?.Invoke();
    }

    public void OnCancelled() => Reset();

    public void Reset()
    {
        if (FlowState == PairFlowState.Idle
            && !IsWindowOpen
            && !HasPendingRequest
            && RequestingDeviceName == "-"
            && PairingCode == DefaultCode
            && RemainingSeconds == 0
            && StatusMessage == DefaultStatusMessage)
        {
            return;
        }

        FlowState = PairFlowState.Idle;
        IsWindowOpen = false;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        RemainingSeconds = 0;
        StatusMessage = DefaultStatusMessage;
        Changed?.Invoke();
    }
}
