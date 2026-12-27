using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Windows.Runtime;

namespace PhantomPad.App.ViewModels;

internal interface IVisualizerTimer : IDisposable
{
    event EventHandler? Tick;
    bool IsRunning { get; }
    void Start();
    void Stop();
}

internal sealed class LiveInputVisualizerViewModel : IDisposable
{
    private readonly Func<LiveTelemetrySnapshot> _getSnapshot;
    private readonly Func<VirtualControllerType> _getControllerType;
    private readonly Func<bool> _sendTestRumble;
    private readonly IVisualizerTimer? _timer;

    private bool _isWindowVisible;
    private bool _isConnected;
    private bool _isExpanded;
    private bool _isOnSettingsPage;
    private bool _disposed;

    private LiveTelemetrySnapshot _snapshot;
    private VirtualControllerType _controllerType;
    private string? _rumbleStatusText;

    public LiveInputVisualizerViewModel(
        Func<LiveTelemetrySnapshot> getSnapshot,
        Func<VirtualControllerType> getControllerType,
        Func<bool> sendTestRumble,
        IVisualizerTimer? timer = null)
    {
        _getSnapshot = getSnapshot ?? throw new ArgumentNullException(nameof(getSnapshot));
        _getControllerType = getControllerType ?? throw new ArgumentNullException(nameof(getControllerType));
        _sendTestRumble = sendTestRumble ?? throw new ArgumentNullException(nameof(sendTestRumble));
        _timer = timer;

        if (_timer is not null)
            _timer.Tick += OnTimerTick;

        _controllerType = _getControllerType();
    }

    public event Action? Changed;

    public bool IsWindowVisible => _isWindowVisible;
    public bool IsConnected => _isConnected;
    public bool IsExpanded => _isExpanded;
    public bool IsOnSettingsPage => _isOnSettingsPage;
    public bool IsTimerRunning => _timer?.IsRunning == true;

    public double LeftStickX => NormalizeAxis(_snapshot.State.LeftX);
    public double LeftStickY => NormalizeAxis(_snapshot.State.LeftY);
    public double RightStickX => NormalizeAxis(_snapshot.State.RightX);
    public double RightStickY => NormalizeAxis(_snapshot.State.RightY);
    public double LeftTriggerFraction => _snapshot.State.LeftTrigger / 255.0;
    public double RightTriggerFraction => _snapshot.State.RightTrigger / 255.0;
    public byte LeftTriggerByte => _snapshot.State.LeftTrigger;
    public byte RightTriggerByte => _snapshot.State.RightTrigger;

    public PadButtons Buttons => _snapshot.State.Buttons;
    public bool IsPressed(PadButtons button) => (_snapshot.State.Buttons & button) != 0;
    public bool IsGuidePressed => IsPressed(PadButtons.Guide);

    public bool IsMotionActive => _snapshot.Motion.IsValid;
    public double TiltX { get; private set; }
    public double TiltY { get; private set; }

    public VirtualControllerType ControllerType => _controllerType;
    public bool ShowLightbarSwatch => _controllerType == VirtualControllerType.DualShock4;
    public bool HasLightbarColor => _snapshot.Feedback.HasLightbar;
    public byte LightbarR => _snapshot.Feedback.LightbarR;
    public byte LightbarG => _snapshot.Feedback.LightbarG;
    public byte LightbarB => _snapshot.Feedback.LightbarB;
    public string LightbarHexText => _snapshot.Feedback.HasLightbar
        ? $"RGB({LightbarR}, {LightbarG}, {LightbarB})"
        : "RGB(default)";

    public string? RumbleStatusText => _rumbleStatusText;

    public void SetWindowVisible(bool visible)
    {
        if (_disposed || _isWindowVisible == visible)
            return;

        _isWindowVisible = visible;
        UpdateTimerState();
        if (visible && _isConnected && _isExpanded && _isOnSettingsPage)
            Sample();
    }

    public void SetConnected(bool connected)
    {
        if (_disposed || _isConnected == connected)
            return;

        _isConnected = connected;
        if (!connected)
        {
            _snapshot = default;
            TiltX = 0;
            TiltY = 0;
            _rumbleStatusText = null;
        }
        UpdateTimerState();
        if (connected && _isWindowVisible && _isExpanded && _isOnSettingsPage)
            Sample();
        else
            Changed?.Invoke();
    }

    public void SetExpanded(bool expanded)
    {
        if (_disposed || _isExpanded == expanded)
            return;

        _isExpanded = expanded;
        UpdateTimerState();
        if (expanded && _isWindowVisible && _isConnected && _isOnSettingsPage)
            Sample();
        else
            Changed?.Invoke();
    }

    public void SetOnSettingsPage(bool isOnSettingsPage)
    {
        if (_disposed || _isOnSettingsPage == isOnSettingsPage)
            return;

        _isOnSettingsPage = isOnSettingsPage;
        UpdateTimerState();
        if (isOnSettingsPage && _isWindowVisible && _isConnected && _isExpanded)
            Sample();
        else
            Changed?.Invoke();
    }

    public void Sample()
    {
        if (_disposed)
            return;

        _snapshot = _getSnapshot();
        _controllerType = _getControllerType();

        if (_snapshot.Motion.IsValid)
        {
            MotionSample motion = _snapshot.Motion;
            DsuMotionAxes axes = DsuMotionConverter.Convert(in motion);
            TiltX = Math.Clamp(axes.AccelX, -1.0, 1.0);
            TiltY = Math.Clamp(axes.AccelZ, -1.0, 1.0);
        }
        else
        {
            TiltX = 0;
            TiltY = 0;
        }

        Changed?.Invoke();
    }

    public bool TriggerTestRumble()
    {
        if (_disposed)
            return false;

        bool sent = _sendTestRumble();
        _rumbleStatusText = sent ? "Sent 200 ms rumble pulse" : "Phone not connected";
        Changed?.Invoke();
        return sent;
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        if (_timer is not null)
        {
            _timer.Stop();
            _timer.Tick -= OnTimerTick;
            _timer.Dispose();
        }
    }

    private void OnTimerTick(object? sender, EventArgs e) => Sample();

    private void UpdateTimerState()
    {
        if (_timer is null)
            return;

        bool shouldRun = !_disposed && _isWindowVisible && _isConnected && _isExpanded && _isOnSettingsPage;
        if (shouldRun)
        {
            if (!_timer.IsRunning)
                _timer.Start();
        }
        else
        {
            if (_timer.IsRunning)
                _timer.Stop();
        }
    }

    private static double NormalizeAxis(short value) =>
        value < 0 ? Math.Clamp(value / 32768.0, -1.0, 0.0) : Math.Clamp(value / 32767.0, 0.0, 1.0);
}
