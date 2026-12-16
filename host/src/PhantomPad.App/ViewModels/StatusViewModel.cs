using PhantomPad.Core.Pad;
using PhantomPad.Core.Stats;
using PhantomPad.Windows.Runtime;

namespace PhantomPad.App.ViewModels;

internal enum StatusTone
{
    Neutral,
    Success,
    Warning,
    Error,
}

internal sealed class StatusViewModel
{
    private HostRuntimeState _state = HostRuntimeState.Idle;
    private string? _endpoint;
    private string? _connectedEndpoint;
    private string? _connectedDevice;
    private string? _lastError;
    private HostStatsSample? _stats;
    private PadState _padState = PadState.Neutral;
    private bool _dsuEnabled;
    private bool _dsuStreaming;

    public event Action? Changed;

    public HostRuntimeState State => _state;
    public string? ConnectedEndPoint => _connectedEndpoint;
    public string? LastError => _lastError;
    public double? DelayMs => _stats?.LongestGapMs;
    public bool DsuEnabled => _dsuEnabled;
    public bool IsDsuStreaming => _dsuStreaming;

    public StatusTone GetStatusTone(bool isDriverMissing = false)
    {
        if (_state == HostRuntimeState.Connected)
            return StatusTone.Success;

        if (_state == HostRuntimeState.Error)
        {
            return isDriverMissing || IsNeedsAttentionError(_lastError)
                ? StatusTone.Warning
                : StatusTone.Error;
        }

        if (isDriverMissing)
            return StatusTone.Warning;

        return _state == HostRuntimeState.Listening
            ? StatusTone.Success
            : StatusTone.Neutral;
    }

    internal static string GetBrushKey(StatusTone tone) => tone switch
    {
        StatusTone.Success => "SuccessBrush",
        StatusTone.Warning => "WarningBrush",
        StatusTone.Error => "ErrorTextBrush",
        _ => "TextMutedBrush",
    };

    internal static bool IsNeedsAttentionError(string? error)
    {
        if (string.IsNullOrWhiteSpace(error))
            return false;

        return error.Contains("ViGEm", StringComparison.OrdinalIgnoreCase)
            || error.Contains("driver", StringComparison.OrdinalIgnoreCase)
            || error.Contains("Only one usage of each socket address", StringComparison.OrdinalIgnoreCase)
            || error.Contains("Address already in use", StringComparison.OrdinalIgnoreCase)
            || error.Contains("in use", StringComparison.OrdinalIgnoreCase);
    }

    public string StateText => _state switch
    {
        HostRuntimeState.Idle => "Paused (Idle)",
        HostRuntimeState.Listening => "Listening",
        HostRuntimeState.Connected => "Connected",
        HostRuntimeState.Error => $"Error: {_lastError ?? "Unknown error"}",
        _ => _state.ToString(),
    };

    public string ConnectedDeviceText =>
        string.IsNullOrWhiteSpace(_connectedDevice) ? "None" : _connectedDevice;

    public string TransportText => _state switch
    {
        HostRuntimeState.Connected => string.IsNullOrWhiteSpace(_connectedEndpoint)
            ? "UDP (Connected)"
            : $"UDP {_connectedEndpoint}",
        HostRuntimeState.Listening => string.IsNullOrWhiteSpace(_endpoint)
            ? "UDP (not bound)"
            : $"UDP {_endpoint}",
        _ => "UDP (not bound)",
    };

    public string RttAndLossText => _stats is HostStatsSample s
        ? $"Gap/RTT: {s.LongestGapMs:F1} ms | Loss: {s.LossPct:F1}% ({s.RxLost} lost / {s.RxReceived} rx) | {s.FramesPerSec} fps"
        : "Gap/RTT: - | Loss: -";

    public string PadButtonsText =>
        _padState.Buttons == PadButtons.None ? "None" : _padState.Buttons.ToString();

    public string PadAxesText =>
        $"LS ({_padState.LeftX}, {_padState.LeftY}) | RS ({_padState.RightX}, {_padState.RightY}) | LT {_padState.LeftTrigger} RT {_padState.RightTrigger}";

    public PadState CurrentPadState => _padState;

    public void UpdateRuntime(
        HostRuntimeState state,
        string? endpoint,
        string? connectedDevice,
        string? lastError,
        string? connectedEndpoint = null)
    {
        _state = state;
        _endpoint = endpoint;
        _connectedEndpoint = connectedEndpoint;
        _connectedDevice = connectedDevice;
        _lastError = lastError;

        if (state != HostRuntimeState.Connected)
        {
            _stats = null;
            _padState = PadState.Neutral;
        }

        Changed?.Invoke();
    }

    public void UpdateStats(HostStatsSample? sample)
    {
        _stats = sample;
        Changed?.Invoke();
    }

    public void UpdatePadState(in PadState padState)
    {
        _padState = padState;
        Changed?.Invoke();
    }

    public void UpdateDsu(bool enabled, bool streaming)
    {
        bool effectiveStreaming = enabled && streaming;
        if (_dsuEnabled == enabled && _dsuStreaming == effectiveStreaming)
            return;

        _dsuEnabled = enabled;
        _dsuStreaming = effectiveStreaming;
        Changed?.Invoke();
    }
}
