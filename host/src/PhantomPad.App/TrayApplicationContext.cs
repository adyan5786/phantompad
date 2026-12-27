using System.Collections.Specialized;
using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.Resources;
using PhantomPad.App.ViewModels;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Stats;
using PhantomPad.Windows.Diagnostics;
using PhantomPad.Windows.Logging;
using PhantomPad.Windows.Pad;
using PhantomPad.Windows.Runtime;
using PhantomPad.Windows.Settings;

namespace PhantomPad.App;

internal sealed partial class TrayApplicationContext : ApplicationContext
{
    private readonly HostRuntime _runtime;
    private readonly HostSettingsStore _settingsStore;
    private readonly IStartupRegistration _startupRegistration;
    private readonly RollingFileLogger _fileLogger;
    private readonly string _executablePath;
    private readonly Func<bool> _isDriverInstalled;
    private SingleInstanceGuard? _singleInstanceGuard;
    private readonly SynchronizationContext? _uiSyncContext;
    private readonly Dictionary<HostRuntimeState, Icon> _icons;
    private NotifyIcon? _notifyIcon;
    private ToolStripMenuItem? _pauseResumeMenuItem;
    private ToolStripMenuItem? _controllerMenuItem;
    private ToolStripMenuItem? _controllerXboxMenuItem;
    private ToolStripMenuItem? _controllerDs4MenuItem;
    private ToolStripMenuItem? _pcInputMenuItem;
    private GlobalHotkeyManager? _hotkeyManager;

    private HostSettings _settings;
#if DEBUG
    private readonly DebugCountersViewModel _debugCountersViewModel = new();
#endif
    private readonly StatusViewModel _statusViewModel = new();
    private readonly PairViewModel _pairViewModel = new();
    private readonly DevicesViewModel _devicesViewModel;
    private readonly SettingsViewModel _settingsViewModel = new();
    private readonly NetworkCheckViewModel _networkCheckViewModel;
    private PairingSessionHandle? _activePairing;
    private long _pairingGeneration;
    private string? _pairingMessage;
    private bool _disposed;

    public TrayApplicationContext(
        HostRuntime runtime,
        HostSettingsStore settingsStore,
        IStartupRegistration startupRegistration,
        SingleInstanceGuard? singleInstanceGuard = null,
        string? executablePath = null,
        bool showTrayIcon = true,
        RollingFileLogger? fileLogger = null,
        Func<bool>? isDriverInstalled = null,
        NetworkCheckViewModel? networkCheckViewModel = null,
        IGlobalHotkeyBackend? globalHotkeyBackend = null)
    {
        ArgumentNullException.ThrowIfNull(runtime);
        ArgumentNullException.ThrowIfNull(settingsStore);
        ArgumentNullException.ThrowIfNull(startupRegistration);

        _runtime = runtime;
        _settingsStore = settingsStore;
        _startupRegistration = startupRegistration;
        _fileLogger = fileLogger ?? new RollingFileLogger();
        _singleInstanceGuard = singleInstanceGuard;
        _executablePath = executablePath ?? Environment.ProcessPath ?? string.Empty;
        _isDriverInstalled = isDriverInstalled ?? ViGemPad.IsDriverInstalled;
        _settings = _settingsStore.Load();
        _devicesViewModel = new DevicesViewModel(_runtime.Store, resolveLink: ResolveDeviceLink);
        _networkCheckViewModel = networkCheckViewModel ?? new NetworkCheckViewModel(
            executablePath: _executablePath,
            getAllowPublic: () => _settings.AllowPublic,
            setAllowPublic: allow => ApplySettings(_settings with { AllowPublic = allow }));
        _networkCheckViewModel.NetworkProfileChanged += OnNetworkProfileChanged;
        _icons = TrayIconFactory.CreateStateIcons();

        _runtime.StateChanged += OnRuntimeStateChanged;
        _runtime.DeviceConnected += OnDeviceChanged;
        _runtime.DeviceDisconnected += OnDeviceDisconnected;
        _runtime.StatsSampled += OnStatsSampled;
        _runtime.ErrorOccurred += OnErrorOccurred;
        _runtime.DsuStreamingChanged += OnDsuStreamingChanged;
        _runtime.DsuMotionValidChanged += OnDsuMotionValidChanged;

        if (_singleInstanceGuard is not null)
            _singleInstanceGuard.FocusRequested += OnFocusRequested;

        if (showTrayIcon)
        {
            _pauseResumeMenuItem = new ToolStripMenuItem("Pause listening", null, (_, _) => ToggleListening());
            _controllerXboxMenuItem = new ToolStripMenuItem("Xbox 360", null, (_, _) => SetControllerTypeFromQuickSwitch(VirtualControllerType.Xbox360));
            _controllerDs4MenuItem = new ToolStripMenuItem("DualShock 4", null, (_, _) => SetControllerTypeFromQuickSwitch(VirtualControllerType.DualShock4));
            _controllerMenuItem = new ToolStripMenuItem("Virtual controller");
            _controllerMenuItem.DropDownItems.Add(_controllerXboxMenuItem);
            _controllerMenuItem.DropDownItems.Add(_controllerDs4MenuItem);
            _pcInputMenuItem = new ToolStripMenuItem("PC keyboard & mouse input", null, (_, _) => SetPcInputEnabledFromQuickSwitch(!_settings.PcInputEnabled));

            var menu = new ContextMenuStrip();
            menu.Items.Add(new ToolStripMenuItem("Open", null, (_, _) => ShowMainWindow()));
            menu.Items.Add(new ToolStripMenuItem("Start pairing", null, (_, _) => PairNewPhone()));
            menu.Items.Add(_pauseResumeMenuItem);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(_controllerMenuItem);
            menu.Items.Add(_pcInputMenuItem);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(new ToolStripMenuItem("Quit", null, (_, _) => Quit()));

            _notifyIcon = new NotifyIcon
            {
                Icon = _icons[HostRuntimeState.Idle],
                Text = "PhantomPad (Idle)",
                ContextMenuStrip = menu,
                Visible = true,
            };
            _notifyIcon.MouseClick += OnNotifyIconMouseClick;
        }

        _uiSyncContext = SynchronizationContext.Current;
        _hotkeyManager = new GlobalHotkeyManager(globalHotkeyBackend);
        _hotkeyManager.ActionTriggered += OnGlobalHotkeyTriggered;
        ApplyGlobalHotkeys(_settings.GlobalHotkeysEnabled);

        if (_settings.StartListening)
            StartListeningInternal();
        else
            UpdateTrayAndWindow();

        if ((showTrayIcon || isDriverInstalled is not null) && !_isDriverInstalled())
        {
            _fileLogger.Warn("Driver", AppStrings.DriverMissingLogMessage);
        }
    }

    internal HostRuntimeState CurrentState => _runtime.State;
    internal bool IsPairingActive => _activePairing is not null;
    internal HostSettings CurrentSettings => _settings;
    internal ContextMenuStrip? TrayMenu => _notifyIcon?.ContextMenuStrip;
    internal StatusViewModel StatusViewModel => _statusViewModel;
    internal PairViewModel PairViewModel => _pairViewModel;
    internal SettingsViewModel SettingsViewModel => _settingsViewModel;
    internal GlobalHotkeyManager? HotkeyManager => _hotkeyManager;
    internal void StartPairingForTest() => OpenPairingWindowOnDemand();
    internal void CancelPairingForTest() => CancelActivePairing();
    internal void SetControllerTypeFromQuickSwitch(VirtualControllerType controllerType)
    {
        if (_disposed)
            return;

        if (_settings.ControllerType == controllerType)
        {
            UpdateTrayAndWindow();
            return;
        }

        if (!_runtime.TrySetControllerType(controllerType))
        {
            string message = _runtime.LastError ?? $"Failed to switch virtual controller to {controllerType}.";
            _settingsViewModel.ControllerType = _settings.ControllerType;
            _settingsViewModel.SetFeedback(message, isError: true);
            _fileLogger.Error("Settings", message);
            ShowTrayNotification(message, ToolTipIcon.Warning);
            UpdateTrayAndWindow();
            return;
        }

        _settings = _settings with { ControllerType = controllerType };
        _settingsStore.TrySave(_settings);
        _settingsViewModel.ControllerType = controllerType;
        _settingsViewModel.SetFeedback($"Virtual controller switched to {controllerType}.", isError: false);
        _fileLogger.Info("Settings", $"Quick-switched controller type to {controllerType}");
        UpdateTrayAndWindow();
    }

    internal void SetPcInputEnabledFromQuickSwitch(bool enabled)
    {
        if (_disposed)
            return;

        _runtime.SetPcInputEnabled(enabled);
        _settings = _settings with { PcInputEnabled = enabled };
        _settingsStore.TrySave(_settings);
        _settingsViewModel.PcInputEnabled = enabled;
        _settingsViewModel.SetFeedback(
            enabled ? "PC keyboard & mouse input enabled." : "PC keyboard & mouse input disabled.",
            isError: false);
        _fileLogger.Info("Settings", $"Quick-switched PC input to {enabled}");
        UpdateTrayAndWindow();
    }

    internal void SetGlobalHotkeysEnabled(bool enabled)
    {
        if (_disposed)
            return;

        _settings = _settings with { GlobalHotkeysEnabled = enabled };
        _settingsStore.TrySave(_settings);
        _settingsViewModel.GlobalHotkeysEnabled = enabled;
        ApplyGlobalHotkeys(enabled);
        UpdateTrayAndWindow();
    }

    public void ToggleListening()
    {
        if (_disposed)
            return;

        bool wasPairing = _activePairing is not null;
        bool wasListening = _runtime.State is HostRuntimeState.Listening or HostRuntimeState.Connected;

        if (wasPairing)
        {
            _pairingMessage = null;
            _pairViewModel.OnCancelled();
        }

        StopActivePairing();

        if (wasListening || wasPairing)
        {
            _runtime.StopListening();
            _settings = _settings with { StartListening = false };
            _settingsStore.TrySave(_settings);
        }
        else
        {
            _settings = _settings with { StartListening = true };
            _settingsStore.TrySave(_settings);
            StartListeningInternal();
        }

        UpdateTrayAndWindow();
    }

    private void OpenPairingWindowOnDemand()
    {
        if (_disposed)
            return;

        if (!_settings.StartListening)
        {
            _settings = _settings with { StartListening = true };
            _settingsStore.TrySave(_settings);
        }

        StopActivePairing();

        try
        {
            PairingSessionHandle pairing = _runtime.StartPairing(CreateRuntimeOptions());
            long gen = ++_pairingGeneration;
            _activePairing = pairing;
            _pairingMessage = $"Pairing window open on {pairing.LocalEndPoint}. Waiting for phone...";
            _pairViewModel.OnWindowOpened(pairing.LocalEndPoint.ToString());

            pairing.Window.RequestReceived += (deviceName, code6) => PostToUi(() =>
            {
                if (_disposed || gen != _pairingGeneration || !ReferenceEquals(_activePairing, pairing))
                    return;
                _pairingMessage = $"Request from '{deviceName}' | Code: {code6}";
                _pairViewModel.OnRequestReceived(deviceName, code6);
                UpdateTrayAndWindow();
            });

            pairing.Host.PairingSucceeded += record => PostToUi(() =>
            {
                if (_disposed || gen != _pairingGeneration || !ReferenceEquals(_activePairing, pairing))
                    return;
                _pairingMessage = $"Paired '{record.Name}'.";
                _pairViewModel.OnPairingSucceeded(record.Name);
                _devicesViewModel.Refresh();
                FinishPairingAndResume();
            });

            pairing.Host.PairingFailed += reason => PostToUi(() =>
            {
                if (_disposed || gen != _pairingGeneration || !ReferenceEquals(_activePairing, pairing))
                    return;
                _pairingMessage = $"Pairing failed: {reason}";
                _pairViewModel.OnPairingFailed(reason);
                UpdateTrayAndWindow();
            });

            pairing.Window.Closed += reason => PostToUi(() =>
            {
                if (_disposed || gen != _pairingGeneration || !ReferenceEquals(_activePairing, pairing))
                    return;
                _pairingMessage = $"Pairing closed ({reason}).";
                _pairViewModel.OnWindowClosed(reason.ToString());
                FinishPairingAndResume();
            });

            pairing.Window.Open();
            UpdateTrayAndWindow();
        }
        catch (Exception ex)
        {
            _pairingMessage = $"Unable to start pairing: {ex.Message}";
            _pairViewModel.OnError(ex.Message);
            UpdateTrayAndWindow();
        }
    }

    public void Quit()
    {
        if (_disposed)
            return;

        Dispose();
        ExitThread();
        QuitRequested?.Invoke();
    }

    protected override void Dispose(bool disposing)
    {
        if (_disposed)
            return;
        _disposed = true;

        if (disposing)
        {
            _runtime.StateChanged -= OnRuntimeStateChanged;
            _runtime.DeviceConnected -= OnDeviceChanged;
            _runtime.DeviceDisconnected -= OnDeviceDisconnected;
            _runtime.StatsSampled -= OnStatsSampled;
            _runtime.ErrorOccurred -= OnErrorOccurred;
            _runtime.DsuStreamingChanged -= OnDsuStreamingChanged;
            _runtime.DsuMotionValidChanged -= OnDsuMotionValidChanged;
            _networkCheckViewModel.NetworkProfileChanged -= OnNetworkProfileChanged;

            if (_singleInstanceGuard is not null)
            {
                _singleInstanceGuard.FocusRequested -= OnFocusRequested;
                _singleInstanceGuard.Dispose();
                _singleInstanceGuard = null;
            }

            CloseMainWindow();

            StopActivePairing();
            _runtime.StopListening();
            _runtime.Dispose();

            NotifyIcon? notifyIcon = _notifyIcon;
            _notifyIcon = null;
            if (notifyIcon is not null)
            {
                notifyIcon.MouseClick -= OnNotifyIconMouseClick;
                notifyIcon.Visible = false;
                notifyIcon.ContextMenuStrip?.Dispose();
                notifyIcon.ContextMenuStrip = null;
                notifyIcon.Dispose();
            }

            _pauseResumeMenuItem?.Dispose();
            _pauseResumeMenuItem = null;
            _controllerXboxMenuItem?.Dispose();
            _controllerXboxMenuItem = null;
            _controllerDs4MenuItem?.Dispose();
            _controllerDs4MenuItem = null;
            _controllerMenuItem?.Dispose();
            _controllerMenuItem = null;
            _pcInputMenuItem?.Dispose();
            _pcInputMenuItem = null;

            GlobalHotkeyManager? hotkeyManager = _hotkeyManager;
            _hotkeyManager = null;
            if (hotkeyManager is not null)
            {
                hotkeyManager.ActionTriggered -= OnGlobalHotkeyTriggered;
                hotkeyManager.Dispose();
            }

            foreach (Icon? icon in _icons.Values)
                icon?.Dispose();
            _icons.Clear();

            _fileLogger.Dispose();
        }

        base.Dispose(disposing);
    }

    private void ConfirmActivePairing()
    {
        if (_activePairing?.Window.ConfirmActiveRequest() == true)
        {
            _pairingMessage = "Confirmed. Waiting for phone...";
            _pairViewModel.OnAcceptedLocally();
            UpdateTrayAndWindow();
        }
    }

    private void DeclineActivePairing()
    {
        _activePairing?.Window.DeclineActiveRequest();
        _pairingMessage = "Pairing declined.";
        _pairViewModel.OnDeclinedLocally();
        UpdateTrayAndWindow();
    }

    private void OnSettingsSaveRequested()
    {
        if (!_settingsViewModel.TryValidateAndBuild(_settings, out HostSettings updated, out _))
            return;

        bool linkSettingsChanged = updated.Port != _settings.Port
            || updated.HostName != _settings.HostName
            || updated.AllowPublic != _settings.AllowPublic
            || updated.SuspendGraceSec != _settings.SuspendGraceSec
            || updated.IdleGraceSec != _settings.IdleGraceSec
            || updated.LinkLostGraceSec != _settings.LinkLostGraceSec
            || updated.TapHoldMs != _settings.TapHoldMs
            || updated.DsuEnabled != _settings.DsuEnabled
            || updated.DsuPort != _settings.DsuPort;

        bool deferred = linkSettingsChanged && _runtime.State == HostRuntimeState.Connected;
        bool controllerChanged = updated.ControllerType != _settings.ControllerType;
        if (controllerChanged && !_runtime.TrySetControllerType(updated.ControllerType))
        {
            _settingsViewModel.ControllerType = _settings.ControllerType;
            _settingsViewModel.SetFeedback(
                _runtime.LastError ?? $"Failed to switch virtual controller to {updated.ControllerType}.",
                isError: true);
            return;
        }

        if (updated.PcInputEnabled != _settings.PcInputEnabled)
            _runtime.SetPcInputEnabled(updated.PcInputEnabled);

        if (updated.GlobalHotkeysEnabled != _settings.GlobalHotkeysEnabled)
            ApplyGlobalHotkeys(updated.GlobalHotkeysEnabled);

        ApplySettings(updated);

        _settingsViewModel.SetFeedback(
            deferred
                ? "Settings saved. Link/timing changes apply after disconnect."
                : "Settings saved and applied.",
            isError: false);
    }

    private void OnCopyDiagnosticsRequested()
    {
        try
        {
            DiagnosticsBundleResult result = DiagnosticsBundleBuilder.CreateBundle(new DiagnosticsBundleOptions
            {
                LogsDirectory = _fileLogger.DirectoryPath,
                Settings = _settings,
            });

            try
            {
                var files = new StringCollection { result.ZipPath };
                Clipboard.SetFileDropList(files);
                _settingsViewModel.SetFeedback($"Diagnostics copied: {result.ZipPath}", isError: false);
            }
            catch (Exception)
            {
                _settingsViewModel.SetFeedback($"Diagnostics saved: {result.ZipPath}", isError: false);
            }

            _fileLogger.Info("Diagnostics", $"Created diagnostics bundle ({result.Entries.Count} entries)");
        }
        catch (Exception ex)
        {
            _settingsViewModel.SetFeedback($"Failed to create diagnostics: {ex.Message}", isError: true);
            _fileLogger.Error("Diagnostics", $"Failed to create bundle: {ex.Message}");
        }
    }

    private void ApplySettings(HostSettings updated)
    {
        bool restartNeeded = updated.Port != _settings.Port
            || updated.HostName != _settings.HostName
            || updated.AllowPublic != _settings.AllowPublic
            || updated.SuspendGraceSec != _settings.SuspendGraceSec
            || updated.IdleGraceSec != _settings.IdleGraceSec
            || updated.LinkLostGraceSec != _settings.LinkLostGraceSec
            || updated.TapHoldMs != _settings.TapHoldMs
            || updated.DsuEnabled != _settings.DsuEnabled
            || updated.DsuPort != _settings.DsuPort;

        _settings = updated with { StartListening = _settings.StartListening };
        _settingsStore.TrySave(_settings);

        if (!string.IsNullOrWhiteSpace(_executablePath))
            _startupRegistration.SetEnabled(updated.StartWithWindows, _executablePath);

        if (restartNeeded && _runtime.State == HostRuntimeState.Listening)
            StartListeningInternal();

        _fileLogger.Info("Settings", $"Saved settings (port={_settings.Port}, allowPublic={_settings.AllowPublic}, dsu={_settings.DsuEnabled}:{_settings.DsuPort}, startWithWindows={_settings.StartWithWindows})");
        UpdateTrayAndWindow();
    }

    private void FinishPairingAndResume()
    {
        StopActivePairing();
        if (_settings.StartListening)
            StartListeningInternal();
        UpdateTrayAndWindow();
    }

    private void StopActivePairing()
    {
        _pairingGeneration++;
        PairingSessionHandle? pairing = _activePairing;
        _activePairing = null;
        pairing?.Dispose();
    }

    private void StartListeningInternal()
    {
        _runtime.TryStartListening(CreateRuntimeOptions());
    }

    private HostRuntimeOptions CreateRuntimeOptions() => new()
    {
        Port = _settings.Port,
        HostName = _settings.HostName,
        AllowPublic = _settings.AllowPublic,
        DiscoveryArmed = true,
        EnableStatsCsv = true,
        SuspendGrace = TimeSpan.FromSeconds(_settings.SuspendGraceSec),
        IdleGrace = TimeSpan.FromSeconds(_settings.IdleGraceSec),
        LinkLostGrace = TimeSpan.FromSeconds(_settings.LinkLostGraceSec),
        TapHoldMs = _settings.TapHoldMs,
        DsuEnabled = _settings.DsuEnabled,
        DsuPort = _settings.DsuPort,
        PcInputEnabled = _settings.PcInputEnabled,
        ControllerType = _settings.ControllerType,
        Log = msg => _fileLogger.Info("Runtime", msg),
    };

    private void OnFocusRequested() => PostToUi(ShowMainWindow);

    private void OnRuntimeStateChanged(HostRuntimeState state)
    {
        _fileLogger.Info("Runtime", $"State changed: {state}");
        PostToUi(UpdateTrayAndWindow);
    }

    private void OnDeviceChanged(string deviceName)
    {
        string message = AppStrings.FormatControllerConnected(deviceName);
        _fileLogger.Info("Runtime", message);
        PostToUi(() =>
        {
            _devicesViewModel.Refresh();
            UpdateTrayAndWindow();
            ShowTrayNotification(message, ToolTipIcon.Info);
        });
    }

    private void OnDeviceDisconnected()
    {
        string message = AppStrings.ControllerDisconnected;
        _fileLogger.Info("Runtime", message);
        PostToUi(() =>
        {
            _devicesViewModel.Refresh();
            UpdateTrayAndWindow();
            ShowTrayNotification(message, ToolTipIcon.Info);
        });
    }

    private string ResolveDeviceLink(string deviceId)
    {
        if (_runtime.State == HostRuntimeState.Connected &&
            _runtime.Store.TryGetDevice(deviceId, out Core.Trust.TrustedDeviceRecord? record) &&
            record is not null &&
            string.Equals(record.Name, _runtime.ConnectedDeviceName, StringComparison.Ordinal))
        {
            return "Connected";
        }

        return "Paired";
    }

    private void ShowTrayNotification(string message, ToolTipIcon icon)
    {
        if (_disposed || _notifyIcon is null)
            return;

        _notifyIcon.ShowBalloonTip(3000, AppStrings.AppTitle, message, icon);
    }

    private void OnStatsSampled(HostStatsSample sample) => PostToUi(() =>
    {
        _statusViewModel.UpdateStats(sample);
        _statusViewModel.UpdateDsu(_runtime.IsDsuActive, _runtime.IsDsuStreaming, _runtime.IsDsuMotionValid);
    });

    private void OnDsuStreamingChanged(bool streaming) =>
        PostToUi(() => _statusViewModel.UpdateDsu(_runtime.IsDsuActive, streaming, _runtime.IsDsuMotionValid));

    private void OnDsuMotionValidChanged(bool? motionValid) =>
        PostToUi(() => _statusViewModel.UpdateDsu(_runtime.IsDsuActive, _runtime.IsDsuStreaming, motionValid));

    private void OnErrorOccurred(string error)
    {
        _fileLogger.Error("Runtime", error);
        PostToUi(UpdateTrayAndWindow);
    }

    private void OnNetworkProfileChanged() => PostToUi(() =>
    {
        if (_disposed || _activePairing is not null || _runtime.State == HostRuntimeState.Connected)
            return;

        _settings = _settings with { StartListening = true };
        _settingsStore.TrySave(_settings);
        StartListeningInternal();
        UpdateTrayAndWindow();
    });

    private void UpdateTrayAndWindow()
    {
        if (_disposed)
            return;

        HostRuntimeState state = _runtime.State;
        bool isPairing = _activePairing is not null;
        NotifyIcon? notifyIcon = _notifyIcon;
        if (notifyIcon is not null && !_disposed && _icons.TryGetValue(state, out Icon? icon))
        {
            try
            {
                notifyIcon.Icon = icon;
                notifyIcon.Text = isPairing
                    ? "PhantomPad (Pairing)"
                    : state switch
                    {
                        HostRuntimeState.Idle => "PhantomPad (Idle)",
                        HostRuntimeState.Listening => "PhantomPad (Listening)",
                        HostRuntimeState.Connected => TruncateTooltip($"PhantomPad ({_runtime.ConnectedDeviceName ?? "Connected"})"),
                        HostRuntimeState.Error => "PhantomPad (Error)",
                        _ => "PhantomPad",
                    };
            }
            catch (ObjectDisposedException)
            {
            }
        }

        if (_pauseResumeMenuItem is not null)
        {
            _pauseResumeMenuItem.Text = (isPairing || state is HostRuntimeState.Listening or HostRuntimeState.Connected)
                ? "Pause listening"
                : "Resume listening";
        }

        if (_controllerXboxMenuItem is not null)
            _controllerXboxMenuItem.Checked = _settings.ControllerType == VirtualControllerType.Xbox360;
        if (_controllerDs4MenuItem is not null)
            _controllerDs4MenuItem.Checked = _settings.ControllerType == VirtualControllerType.DualShock4;
        if (_pcInputMenuItem is not null)
            _pcInputMenuItem.Checked = _settings.PcInputEnabled;

        _statusViewModel.SetPairing(isPairing);
        _statusViewModel.UpdateRuntime(
            state,
            _runtime.LocalEndPoint?.ToString(),
            _runtime.ConnectedDeviceName,
            _runtime.LastError,
            _runtime.ConnectedEndPoint?.ToString());
        _statusViewModel.UpdateDsu(_runtime.IsDsuActive, _runtime.IsDsuStreaming, _runtime.IsDsuMotionValid);
    }

    private void ApplyGlobalHotkeys(bool enabled)
    {
        if (_hotkeyManager is null)
            return;

        _hotkeyManager.SetEnabled(enabled);
        string? warning = _hotkeyManager.ConflictWarning;
        _settingsViewModel.SetGlobalHotkeyWarning(warning);
        if (warning is not null)
            _fileLogger.Warn("Hotkeys", warning);
    }

    private void OnGlobalHotkeyTriggered(GlobalHotkeyAction action) => PostToUi(() =>
    {
        if (_disposed)
            return;

        switch (action)
        {
            case GlobalHotkeyAction.PauseResume:
                ToggleListening();
                break;
            case GlobalHotkeyAction.SwitchControllerType:
                VirtualControllerType next = _settings.ControllerType == VirtualControllerType.Xbox360
                    ? VirtualControllerType.DualShock4
                    : VirtualControllerType.Xbox360;
                SetControllerTypeFromQuickSwitch(next);
                break;
            case GlobalHotkeyAction.TogglePcInput:
                SetPcInputEnabledFromQuickSwitch(!_settings.PcInputEnabled);
                break;
        }
    });

    private void PostToUi(Action action)
    {
        if (_disposed)
            return;

        if (_uiSyncContext is not null && SynchronizationContext.Current != _uiSyncContext)
        {
            _uiSyncContext.Post(static s => ((Action)s!)(), action);
            return;
        }

        action();
    }

    private static string TruncateTooltip(string text) =>
        text.Length <= 63 ? text : text[..63];
}


