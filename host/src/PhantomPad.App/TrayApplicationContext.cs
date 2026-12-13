using System.Drawing;
using System.Windows.Forms;
using PhantomPad.Windows.Runtime;
using PhantomPad.Windows.Settings;

namespace PhantomPad.App;

internal sealed class TrayApplicationContext : ApplicationContext
{
    private readonly HostRuntime _runtime;
    private readonly HostSettingsStore _settingsStore;
    private readonly IStartupRegistration _startupRegistration;
    private readonly string _executablePath;
    private SingleInstanceGuard? _singleInstanceGuard;
    private readonly SynchronizationContext? _uiSyncContext;
    private readonly Dictionary<HostRuntimeState, Icon> _icons;
    private NotifyIcon? _notifyIcon;
    private ToolStripMenuItem? _pauseResumeMenuItem;

    private HostSettings _settings;
    private HostStatusForm? _statusForm;
    private PairingSessionHandle? _activePairing;
    private string? _pairingMessage;
    private bool _hasActivePairingRequest;
    private bool _disposed;

    public TrayApplicationContext(
        HostRuntime runtime,
        HostSettingsStore settingsStore,
        IStartupRegistration startupRegistration,
        SingleInstanceGuard? singleInstanceGuard = null,
        string? executablePath = null,
        bool showTrayIcon = true)
    {
        ArgumentNullException.ThrowIfNull(runtime);
        ArgumentNullException.ThrowIfNull(settingsStore);
        ArgumentNullException.ThrowIfNull(startupRegistration);

        _runtime = runtime;
        _settingsStore = settingsStore;
        _startupRegistration = startupRegistration;
        _singleInstanceGuard = singleInstanceGuard;
        _executablePath = executablePath ?? Environment.ProcessPath ?? string.Empty;
        _settings = _settingsStore.Load();
        _icons = TrayIconFactory.CreateStateIcons();

        _runtime.StateChanged += OnRuntimeStateChanged;
        _runtime.DeviceConnected += OnDeviceChanged;
        _runtime.DeviceDisconnected += OnDeviceDisconnected;
        _runtime.ErrorOccurred += OnErrorOccurred;

        if (_singleInstanceGuard is not null)
            _singleInstanceGuard.FocusRequested += OnFocusRequested;

        if (showTrayIcon)
        {
            _pauseResumeMenuItem = new ToolStripMenuItem("Pause listening", null, (_, _) => ToggleListening());

            var menu = new ContextMenuStrip();
            menu.Items.Add(new ToolStripMenuItem("Open", null, (_, _) => ShowStatusWindow()));
            menu.Items.Add(new ToolStripMenuItem("Pair new device", null, (_, _) => StartPairingFlow()));
            menu.Items.Add(_pauseResumeMenuItem);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(new ToolStripMenuItem("Quit", null, (_, _) => Quit()));

            _notifyIcon = new NotifyIcon
            {
                Icon = _icons[HostRuntimeState.Idle],
                Text = "PhantomPad (Idle)",
                ContextMenuStrip = menu,
                Visible = true,
            };
            _notifyIcon.DoubleClick += OnNotifyIconDoubleClick;
        }

        _uiSyncContext = SynchronizationContext.Current;

        if (_settings.StartListening)
            StartListeningInternal();
        else
            UpdateTrayAndWindow();
    }

    internal bool IsWindowCreated => _statusForm is not null && !_statusForm.IsDisposed;
    internal HostRuntimeState CurrentState => _runtime.State;
    internal bool IsPairingActive => _activePairing is not null;
    internal HostSettings CurrentSettings => _settings;

    public void ShowStatusWindow()
    {
        if (_disposed)
            return;

        if (_statusForm is null || _statusForm.IsDisposed)
        {
            bool startupEnabled = _startupRegistration.IsEnabled();
            _statusForm = new HostStatusForm(
                _settings,
                _runtime.State,
                _runtime.LocalEndPoint?.ToString(),
                _runtime.ConnectedDeviceName,
                _runtime.LastError,
                startupEnabled);

            _statusForm.ToggleListeningRequested += ToggleListening;
            _statusForm.PairRequested += StartPairingFlow;
            _statusForm.ConfirmPairingRequested += ConfirmActivePairing;
            _statusForm.DeclinePairingRequested += DeclineActivePairing;
            _statusForm.SaveSettingsRequested += ApplySettings;
            _statusForm.FormClosed += OnStatusFormClosed;
        }

        _statusForm.UpdateStatus(
            _runtime.State,
            _runtime.LocalEndPoint?.ToString(),
            _runtime.ConnectedDeviceName,
            _runtime.LastError,
            _activePairing is not null);
        _statusForm.SetPairingPrompt(_pairingMessage, _hasActivePairingRequest);

        if (!_statusForm.Visible)
            _statusForm.Show();

        if (_statusForm.WindowState == FormWindowState.Minimized)
            _statusForm.WindowState = FormWindowState.Normal;

        _statusForm.Activate();
    }

    public void ToggleListening()
    {
        if (_disposed)
            return;

        StopActivePairing();

        if (_runtime.State is HostRuntimeState.Listening or HostRuntimeState.Connected)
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

    public void StartPairingFlow()
    {
        if (_disposed)
            return;

        StopActivePairing();

        try
        {
            PairingSessionHandle pairing = _runtime.StartPairing(CreateRuntimeOptions());
            _activePairing = pairing;
            _pairingMessage = $"Pairing window open on {pairing.LocalEndPoint}. Waiting for phone...";
            _hasActivePairingRequest = false;

            pairing.Window.RequestReceived += (deviceName, code6) => PostToUi(() =>
            {
                _pairingMessage = $"Request from '{deviceName}' | Code: {code6}";
                _hasActivePairingRequest = true;
                UpdateTrayAndWindow();
            });

            pairing.Host.PairingSucceeded += record => PostToUi(() =>
            {
                _pairingMessage = $"Paired '{record.Name}'.";
                _hasActivePairingRequest = false;
                FinishPairingAndResume();
            });

            pairing.Host.PairingFailed += reason => PostToUi(() =>
            {
                _pairingMessage = $"Pairing failed: {reason}";
                _hasActivePairingRequest = false;
                UpdateTrayAndWindow();
            });

            pairing.Window.Closed += reason => PostToUi(() =>
            {
                if (_activePairing is null)
                    return;
                _pairingMessage = $"Pairing closed ({reason}).";
                _hasActivePairingRequest = false;
                FinishPairingAndResume();
            });

            pairing.Window.Open();
            ShowStatusWindow();
        }
        catch (Exception ex)
        {
            _pairingMessage = $"Unable to start pairing: {ex.Message}";
            _hasActivePairingRequest = false;
            ShowStatusWindow();
        }
    }

    public void Quit()
    {
        if (_disposed)
            return;

        Dispose();
        ExitThread();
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
            _runtime.ErrorOccurred -= OnErrorOccurred;

            if (_singleInstanceGuard is not null)
            {
                _singleInstanceGuard.FocusRequested -= OnFocusRequested;
                _singleInstanceGuard = null;
            }

            StopActivePairing();
            _runtime.StopListening();

            HostStatusForm? statusForm = _statusForm;
            _statusForm = null;
            if (statusForm is not null)
            {
                DetachStatusFormHandlers(statusForm);
                if (!statusForm.IsDisposed)
                {
                    statusForm.Close();
                    if (!statusForm.IsDisposed)
                        statusForm.Dispose();
                }
            }

            NotifyIcon? notifyIcon = _notifyIcon;
            _notifyIcon = null;
            if (notifyIcon is not null)
            {
                notifyIcon.DoubleClick -= OnNotifyIconDoubleClick;
                notifyIcon.Visible = false;
                notifyIcon.ContextMenuStrip?.Dispose();
                notifyIcon.ContextMenuStrip = null;
                notifyIcon.Dispose();
            }

            _pauseResumeMenuItem?.Dispose();
            _pauseResumeMenuItem = null;

            foreach (Icon? icon in _icons.Values)
                icon?.Dispose();
            _icons.Clear();
        }

        base.Dispose(disposing);
    }

    private void ConfirmActivePairing()
    {
        if (_activePairing?.Window.ConfirmActiveRequest() == true)
        {
            _pairingMessage = "Confirmed. Waiting for phone...";
            _hasActivePairingRequest = false;
            UpdateTrayAndWindow();
        }
    }

    private void DeclineActivePairing()
    {
        _activePairing?.Window.DeclineActiveRequest();
        _pairingMessage = "Pairing declined.";
        _hasActivePairingRequest = false;
        UpdateTrayAndWindow();
    }

    private void ApplySettings(HostSettings updated)
    {
        bool restartNeeded = updated.Port != _settings.Port
            || updated.HostName != _settings.HostName
            || updated.AllowPublic != _settings.AllowPublic;

        _settings = updated with { StartListening = _settings.StartListening };
        _settingsStore.TrySave(_settings);

        if (!string.IsNullOrWhiteSpace(_executablePath))
            _startupRegistration.SetEnabled(updated.StartWithWindows, _executablePath);

        if (restartNeeded && _runtime.State is HostRuntimeState.Listening or HostRuntimeState.Connected)
            StartListeningInternal();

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
        PairingSessionHandle? pairing = _activePairing;
        _activePairing = null;
        _hasActivePairingRequest = false;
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
    };

    private void OnFocusRequested() => PostToUi(ShowStatusWindow);
    private void OnNotifyIconDoubleClick(object? sender, EventArgs e) => ShowStatusWindow();

    private void OnStatusFormClosed(object? sender, FormClosedEventArgs e)
    {
        if (sender is HostStatusForm form)
            DetachStatusFormHandlers(form);
        if (ReferenceEquals(_statusForm, sender))
            _statusForm = null;
    }

    private void DetachStatusFormHandlers(HostStatusForm form)
    {
        form.ToggleListeningRequested -= ToggleListening;
        form.PairRequested -= StartPairingFlow;
        form.ConfirmPairingRequested -= ConfirmActivePairing;
        form.DeclinePairingRequested -= DeclineActivePairing;
        form.SaveSettingsRequested -= ApplySettings;
        form.FormClosed -= OnStatusFormClosed;
    }

    private void OnRuntimeStateChanged(HostRuntimeState _) => PostToUi(UpdateTrayAndWindow);
    private void OnDeviceChanged(string _) => PostToUi(UpdateTrayAndWindow);
    private void OnDeviceDisconnected() => PostToUi(UpdateTrayAndWindow);
    private void OnErrorOccurred(string _) => PostToUi(UpdateTrayAndWindow);

    private void UpdateTrayAndWindow()
    {
        if (_disposed)
            return;

        HostRuntimeState state = _runtime.State;
        if (_notifyIcon is not null)
        {
            _notifyIcon.Icon = _icons[state];
            _notifyIcon.Text = state switch
            {
                HostRuntimeState.Idle => "PhantomPad (Idle)",
                HostRuntimeState.Listening => "PhantomPad (Listening)",
                HostRuntimeState.Connected => TruncateTooltip($"PhantomPad ({_runtime.ConnectedDeviceName ?? "Connected"})"),
                HostRuntimeState.Error => "PhantomPad (Error)",
                _ => "PhantomPad",
            };
        }

        if (_pauseResumeMenuItem is not null)
        {
            _pauseResumeMenuItem.Text = state is HostRuntimeState.Listening or HostRuntimeState.Connected
                ? "Pause listening"
                : "Resume listening";
        }

        if (_statusForm is not null && !_statusForm.IsDisposed)
        {
            _statusForm.UpdateStatus(
                state,
                _runtime.LocalEndPoint?.ToString(),
                _runtime.ConnectedDeviceName,
                _runtime.LastError,
                _activePairing is not null);
            _statusForm.SetPairingPrompt(_pairingMessage, _hasActivePairingRequest);
        }
    }

    private void PostToUi(Action action)
    {
        if (_disposed)
            return;

        if (_statusForm is not null && !_statusForm.IsDisposed && _statusForm.IsHandleCreated)
        {
            _statusForm.BeginInvoke(action);
            return;
        }

        if (_uiSyncContext is not null)
        {
            _uiSyncContext.Post(static s => ((Action)s!)(), action);
            return;
        }

        action();
    }

    private static string TruncateTooltip(string text) =>
        text.Length <= 63 ? text : text[..63];
}
