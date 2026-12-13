namespace PhantomPad.App.ViewModels;

internal sealed class PairViewModel
{
    private const string DefaultCode = "------";

    public event Action? Changed;

    public bool IsWindowOpen { get; private set; }
    public bool HasPendingRequest { get; private set; }
    public string RequestingDeviceName { get; private set; } = "-";
    public string PairingCode { get; private set; } = DefaultCode;
    public string StatusMessage { get; private set; } =
        "Pairing window is closed. Open it to allow a new device for 120 s.";

    public bool CanOpenWindow => !IsWindowOpen;
    public bool CanCloseWindow => IsWindowOpen;
    public bool CanAcceptOrDecline => IsWindowOpen && HasPendingRequest;

    public void OnWindowOpened(string? endpoint)
    {
        IsWindowOpen = true;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        StatusMessage = string.IsNullOrWhiteSpace(endpoint)
            ? "Pairing window open (120 s). Waiting for phone..."
            : $"Pairing window open on {endpoint} (120 s). Waiting for phone...";
        Changed?.Invoke();
    }

    public void OnRequestReceived(string deviceName, string code6)
    {
        IsWindowOpen = true;
        HasPendingRequest = true;
        RequestingDeviceName = string.IsNullOrWhiteSpace(deviceName) ? "Unknown device" : deviceName;
        PairingCode = string.IsNullOrWhiteSpace(code6) ? DefaultCode : code6;
        StatusMessage = $"Pairing request from '{RequestingDeviceName}'. Verify the 6-digit code.";
        Changed?.Invoke();
    }

    public void OnAcceptedLocally()
    {
        HasPendingRequest = false;
        StatusMessage = "Accepted. Completing handshake with phone...";
        Changed?.Invoke();
    }

    public void OnDeclinedLocally()
    {
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        StatusMessage = "Pairing request declined. Waiting for another request...";
        Changed?.Invoke();
    }

    public void OnPairingSucceeded(string deviceName)
    {
        IsWindowOpen = false;
        HasPendingRequest = false;
        RequestingDeviceName = string.IsNullOrWhiteSpace(deviceName) ? "-" : deviceName;
        PairingCode = DefaultCode;
        StatusMessage = $"Paired '{RequestingDeviceName}'.";
        Changed?.Invoke();
    }

    public void OnPairingFailed(string reason)
    {
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        StatusMessage = $"Pairing failed: {reason}";
        Changed?.Invoke();
    }

    public void OnWindowClosed(string reason)
    {
        IsWindowOpen = false;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        StatusMessage = $"Pairing window closed ({reason}).";
        Changed?.Invoke();
    }

    public void OnError(string message)
    {
        IsWindowOpen = false;
        HasPendingRequest = false;
        RequestingDeviceName = "-";
        PairingCode = DefaultCode;
        StatusMessage = $"Unable to start pairing: {message}";
        Changed?.Invoke();
    }
}
