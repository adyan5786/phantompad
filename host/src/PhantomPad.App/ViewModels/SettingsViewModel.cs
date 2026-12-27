using System.Globalization;
using PhantomPad.Core.Pad;
using PhantomPad.Windows.Diagnostics;
using PhantomPad.Windows.Settings;

namespace PhantomPad.App.ViewModels;

internal sealed class SettingsViewModel
{
    public event Action? Changed;

    public string PortText { get; set; } = string.Empty;
    public bool AllowPublic { get; set; }
    public string SuspendGraceSecText { get; set; } = string.Empty;
    public string IdleGraceSecText { get; set; } = string.Empty;
    public string LinkLostGraceSecText { get; set; } = string.Empty;
    public string TapHoldMsText { get; set; } = string.Empty;
    public bool DsuEnabled { get; set; }
    public string DsuPortText { get; set; } = string.Empty;
    public bool PcInputEnabled { get; set; }
    public bool GlobalHotkeysEnabled { get; set; }
    public bool StartWithWindows { get; set; }
    public VirtualControllerType ControllerType { get; set; } = VirtualControllerType.Xbox360;

    public bool IsDualShock4Selected => ControllerType == VirtualControllerType.DualShock4;
    public bool ShowDsuPanel => ControllerType == VirtualControllerType.Xbox360;

    public IReadOnlyList<GlobalHotkeyBinding> GlobalHotkeyShortcuts => GlobalHotkeyManager.DefaultBindings;
    public string? GlobalHotkeyWarning { get; private set; }

    public string? FeedbackMessage { get; private set; }
    public bool FeedbackIsError { get; private set; }

    public string PrivacyNotice => DiagnosticsBundleBuilder.PrivacyNotice;

    public void Load(HostSettings settings, bool startupEnabled)
    {
        ArgumentNullException.ThrowIfNull(settings);

        PortText = settings.Port.ToString(CultureInfo.InvariantCulture);
        AllowPublic = settings.AllowPublic;
        SuspendGraceSecText = settings.SuspendGraceSec.ToString(CultureInfo.InvariantCulture);
        IdleGraceSecText = settings.IdleGraceSec.ToString(CultureInfo.InvariantCulture);
        LinkLostGraceSecText = settings.LinkLostGraceSec.ToString(CultureInfo.InvariantCulture);
        TapHoldMsText = settings.TapHoldMs.ToString(CultureInfo.InvariantCulture);
        DsuEnabled = settings.DsuEnabled;
        DsuPortText = settings.DsuPort.ToString(CultureInfo.InvariantCulture);
        PcInputEnabled = settings.PcInputEnabled;
        GlobalHotkeysEnabled = settings.GlobalHotkeysEnabled;
        StartWithWindows = startupEnabled;
        ControllerType = settings.ControllerType;
        FeedbackMessage = null;
        FeedbackIsError = false;
        Changed?.Invoke();
    }

    public bool TryValidateAndBuild(HostSettings current, out HostSettings updated, out string? error)
    {
        ArgumentNullException.ThrowIfNull(current);

        if (!int.TryParse(PortText?.Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out int port) ||
            port < HostSettings.MinPort ||
            port > HostSettings.MaxPort)
        {
            updated = current;
            error = $"Port must be between {HostSettings.MinPort} and {HostSettings.MaxPort}.";
            SetFeedback(error, isError: true);
            return false;
        }

        if (!TryParseRange(SuspendGraceSecText, HostSettings.MinGraceSec, HostSettings.MaxGraceSec, "Suspend grace (s)", out int suspendGrace, out error) ||
            !TryParseRange(IdleGraceSecText, HostSettings.MinGraceSec, HostSettings.MaxGraceSec, "Idle grace (s)", out int idleGrace, out error) ||
            !TryParseRange(LinkLostGraceSecText, HostSettings.MinGraceSec, HostSettings.MaxGraceSec, "Link-lost grace (s)", out int linkLostGrace, out error) ||
            !TryParseRange(TapHoldMsText, HostSettings.MinTapHoldMs, HostSettings.MaxTapHoldMs, "Tap hold (ms)", out int tapHoldMs, out error) ||
            !TryParseRange(DsuPortText, HostSettings.MinPort, HostSettings.MaxPort, "DSU port", out int dsuPort, out error))
        {
            updated = current;
            SetFeedback(error!, isError: true);
            return false;
        }

        if (DsuEnabled && dsuPort == port)
        {
            updated = current;
            error = "DSU port must differ from the main host port.";
            SetFeedback(error, isError: true);
            return false;
        }

        updated = current with
        {
            Port = (ushort)port,
            AllowPublic = AllowPublic,
            StartWithWindows = StartWithWindows,
            SuspendGraceSec = suspendGrace,
            IdleGraceSec = idleGrace,
            LinkLostGraceSec = linkLostGrace,
            TapHoldMs = tapHoldMs,
            DsuEnabled = DsuEnabled,
            DsuPort = (ushort)dsuPort,
            PcInputEnabled = PcInputEnabled,
            GlobalHotkeysEnabled = GlobalHotkeysEnabled,
            ControllerType = ControllerType,
        };
        error = null;
        return true;
    }

    public void SetFeedback(string message, bool isError)
    {
        FeedbackMessage = message;
        FeedbackIsError = isError;
        Changed?.Invoke();
    }

    public void SetGlobalHotkeyWarning(string? warning)
    {
        GlobalHotkeyWarning = string.IsNullOrWhiteSpace(warning) ? null : warning;
        Changed?.Invoke();
    }

    private static bool TryParseRange(
        string? raw,
        int min,
        int max,
        string label,
        out int value,
        out string? error)
    {
        if (!int.TryParse(raw?.Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out value) ||
            value < min ||
            value > max)
        {
            error = $"{label} must be between {min} and {max}.";
            return false;
        }

        error = null;
        return true;
    }
}
