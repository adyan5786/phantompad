using System.Windows.Forms;

namespace PhantomPad.App;

internal sealed partial class TrayApplicationContext
{
    private MainWindow? _mainWindow;
    private ViewModels.ConnectViewModel? _connectViewModel;
    private ViewModels.LiveInputVisualizerViewModel? _visualizerViewModel;
    private int _trustedDeviceCount;

    public event Action? QuitRequested;

    internal bool IsMainWindowCreated => _mainWindow is not null;

    public void ShowMainWindow()
    {
        if (_disposed)
            return;

        if (_mainWindow is null)
        {
            _trustedDeviceCount = _devicesViewModel.TrustedDevices.Count;
            _devicesViewModel.Changed += OnDevicesViewModelChanged;
            _connectViewModel?.Dispose();
            _connectViewModel = new ViewModels.ConnectViewModel(
                _statusViewModel,
                _pairViewModel,
                _runtime.Store,
                getPort: () => _settings.Port,
                getAllowPublic: () => _settings.AllowPublic,
                isDriverInstalled: _isDriverInstalled);

            _visualizerViewModel?.Dispose();
            var dispatcherTimer = new Pages.WpfVisualizerTimer(System.Windows.Application.Current?.Dispatcher ?? System.Windows.Threading.Dispatcher.CurrentDispatcher);
            _visualizerViewModel = new ViewModels.LiveInputVisualizerViewModel(
                _runtime.GetLiveTelemetry,
                () => _runtime.ControllerType,
                () => _runtime.TrySendTestRumble(200),
                dispatcherTimer);
            _visualizerViewModel.SetConnected(_runtime.State == PhantomPad.Windows.Runtime.HostRuntimeState.Connected);

            _mainWindow = new MainWindow(
                _statusViewModel,
                () => _runtime.State,
                _connectViewModel,
                _devicesViewModel,
                _networkCheckViewModel,
                _settingsViewModel,
                OpenPairingWindowOnDemand,
                ConfirmActivePairing,
                CancelActivePairing,
                () => _activePairing?.Window.RemainingTime ?? TimeSpan.Zero,
                OnSettingsSaveRequested,
                OnCopyDiagnosticsRequested,
                () => _settingsViewModel.Load(_settings, _startupRegistration.IsEnabled()),
                ToggleListening,
                _visualizerViewModel);
            _mainWindow.Closed += OnMainWindowClosed;
            _mainWindow.Show();
        }

        if (_mainWindow.WindowState == System.Windows.WindowState.Minimized)
            _mainWindow.WindowState = System.Windows.WindowState.Normal;
        _mainWindow.Activate();
    }

    public void PairNewPhone()
    {
        if (_disposed)
            return;

        OpenPairingWindowOnDemand();
        ShowMainWindow();
        _mainWindow?.NavigateTo("Connect");
    }

    private void CancelActivePairing()
    {
        if (_disposed)
            return;

        _pairingMessage = "Pairing cancelled.";
        _pairViewModel.OnCancelled();
        FinishPairingAndResume();
    }

    private void OnMainWindowClosed(object? sender, EventArgs e)
    {
        if (sender is MainWindow window)
            window.Closed -= OnMainWindowClosed;
        _devicesViewModel.Changed -= OnDevicesViewModelChanged;
        _mainWindow = null;
        _visualizerViewModel?.SetWindowVisible(false);
        _visualizerViewModel?.Dispose();
        _visualizerViewModel = null;
        _connectViewModel?.Dispose();
        _connectViewModel = null;
        ReleaseWindowMemory();
    }

    private void CloseMainWindow()
    {
        _devicesViewModel.Changed -= OnDevicesViewModelChanged;
        MainWindow? window = _mainWindow;
        _mainWindow = null;
        _visualizerViewModel?.SetWindowVisible(false);
        _visualizerViewModel?.Dispose();
        _visualizerViewModel = null;
        _connectViewModel?.Dispose();
        _connectViewModel = null;
        if (window is null)
            return;
        window.Closed -= OnMainWindowClosed;
        window.Close();
    }

    private void OnDevicesViewModelChanged()
    {
        int currentCount = _devicesViewModel.TrustedDevices.Count;
        bool removed = currentCount < _trustedDeviceCount || currentCount == 0;
        _trustedDeviceCount = currentCount;

        if (removed && _pairViewModel.FlowState == ViewModels.PairFlowState.Succeeded)
            _pairViewModel.Reset();
    }

    // The window is gone; collect its visual tree and give the pages back to the OS.
    private static void ReleaseWindowMemory()
    {
        System.Windows.Application.Current?.Dispatcher.BeginInvoke(
            System.Windows.Threading.DispatcherPriority.ApplicationIdle,
            static () =>
            {
                GC.Collect(2, GCCollectionMode.Forced, blocking: true, compacting: true);
                GC.WaitForPendingFinalizers();
                GC.Collect(2, GCCollectionMode.Forced, blocking: true, compacting: true);
                EmptyWorkingSet(System.Diagnostics.Process.GetCurrentProcess().Handle);
            });
    }

    [System.Runtime.InteropServices.DllImport("psapi.dll")]
    private static extern int EmptyWorkingSet(IntPtr process);

    private void OnNotifyIconMouseClick(object? sender, MouseEventArgs e)
    {
        if (e.Button == MouseButtons.Left)
            ShowMainWindow();
    }
}


