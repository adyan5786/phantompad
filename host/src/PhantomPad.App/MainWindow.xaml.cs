using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using Brush = System.Windows.Media.Brush;
using RadioButton = System.Windows.Controls.RadioButton;
using PhantomPad.App.Pages;
using PhantomPad.App.ViewModels;
using PhantomPad.Windows.Runtime;

namespace PhantomPad.App;

public partial class MainWindow : Window
{
    private readonly StatusViewModel _status;
    private readonly Func<HostRuntimeState> _getState;
    private readonly ConnectViewModel _connect;
    private readonly DevicesViewModel _devices;
    private readonly NetworkCheckViewModel _network;
    private readonly SettingsViewModel _settings;
    private readonly Action _startPairing;
    private readonly Action _confirmPairing;
    private readonly Action _cancelPairing;
    private readonly Action? _toggleListening;
    private readonly Func<TimeSpan> _getRemainingPairingTime;
    private readonly Action _saveSettings;
    private readonly Action _copyDiagnostics;
    private readonly Action _refreshSettings;
    private readonly LiveInputVisualizerViewModel? _visualizer;

    internal MainWindow(
        StatusViewModel status,
        Func<HostRuntimeState> getState,
        ConnectViewModel connect,
        DevicesViewModel devices,
        NetworkCheckViewModel network,
        SettingsViewModel settings,
        Action startPairing,
        Action confirmPairing,
        Action cancelPairing,
        Func<TimeSpan> getRemainingPairingTime,
        Action saveSettings,
        Action copyDiagnostics,
        Action refreshSettings,
        Action? toggleListening = null,
        LiveInputVisualizerViewModel? visualizer = null)
    {
        _status = status;
        _getState = getState;
        _connect = connect;
        _devices = devices;
        _network = network;
        _settings = settings;
        _startPairing = startPairing;
        _confirmPairing = confirmPairing;
        _cancelPairing = cancelPairing;
        _toggleListening = toggleListening;
        _getRemainingPairingTime = getRemainingPairingTime;
        _saveSettings = saveSettings;
        _copyDiagnostics = copyDiagnostics;
        _refreshSettings = refreshSettings;
        _visualizer = visualizer;
        InitializeComponent();
        Nav.AddHandler(RadioButton.CheckedEvent, new RoutedEventHandler(OnNavChecked));
        SourceInitialized += OnSourceInitialized;
        IsVisibleChanged += OnWindowIsVisibleChanged;
        Loaded += OnLoaded;
        Closed += OnClosed;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        _status.Changed += RefreshStatus;
        _connect.Changed += RefreshStatus;
        _visualizer?.SetWindowVisible(IsVisible);
        RefreshStatus();
        PageHost.Content = CreatePage("Connect");
    }

    private void OnWindowIsVisibleChanged(object sender, DependencyPropertyChangedEventArgs e)
    {
        _visualizer?.SetWindowVisible(IsVisible);
    }

    private void OnClosed(object? sender, EventArgs e)
    {
        _visualizer?.SetOnSettingsPage(false);
        _visualizer?.SetWindowVisible(false);
        _status.Changed -= RefreshStatus;
        _connect.Changed -= RefreshStatus;
        Nav.RemoveHandler(RadioButton.CheckedEvent, new RoutedEventHandler(OnNavChecked));
        SourceInitialized -= OnSourceInitialized;
        IsVisibleChanged -= OnWindowIsVisibleChanged;
        Loaded -= OnLoaded;
        Closed -= OnClosed;
        PageHost.Content = null;
        Content = null;
    }

    private void OnNavChecked(object sender, RoutedEventArgs e)
    {
        if (e.OriginalSource is RadioButton { Tag: string key } && PageHost is not null && IsLoaded)
            PageHost.Content = CreatePage(key);
    }

    internal void NavigateTo(string key)
    {
        foreach (object child in Nav.Children)
        {
            if (child is RadioButton rb && string.Equals(rb.Tag as string, key, StringComparison.Ordinal))
            {
                if (rb.IsChecked != true)
                    rb.IsChecked = true;
                else if (PageHost is not null && IsLoaded)
                    PageHost.Content = CreatePage(key);
                return;
            }
        }
    }

    private System.Windows.Controls.UserControl CreatePage(string key)
    {
        _visualizer?.SetOnSettingsPage(string.Equals(key, "Settings", StringComparison.Ordinal));
        return key switch
        {
            "Phones" => new PhonesPage(_devices),
            "Network" => new NetworkPage(_network),
            "Settings" => new SettingsPage(_settings, _saveSettings, _copyDiagnostics, _refreshSettings, _visualizer),
            "About" => new AboutPage(),
            _ => new ConnectPage(_connect, _startPairing, _confirmPairing, _cancelPairing, _getRemainingPairingTime, _toggleListening),
        };
    }

    private void RefreshStatus()
    {
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(RefreshStatus);
            return;
        }

        _visualizer?.SetConnected(_status.State == HostRuntimeState.Connected);
        StatusText.Text = _status.StateText;
        StatusDot.Fill = (Brush)FindResource(StatusViewModel.GetBrushKey(_status.GetStatusTone(_connect.IsDriverMissing)));
    }

    private void OnSourceInitialized(object? sender, EventArgs e)
    {
        if (!OperatingSystem.IsWindowsVersionAtLeast(10, 0, 22000))
            return;

        IntPtr hwnd = new WindowInteropHelper(this).Handle;
        int on = 1;
        DwmSetWindowAttribute(hwnd, 20, ref on, sizeof(int));

        if (TryFindResource("BgColor") is System.Windows.Media.Color bgColor)
        {
            int captionColor = ToColorRef(bgColor);
            DwmSetWindowAttribute(hwnd, 35, ref captionColor, sizeof(int));
        }

        if (TryFindResource("TextPrimaryColor") is System.Windows.Media.Color textColor)
        {
            int textColorRef = ToColorRef(textColor);
            DwmSetWindowAttribute(hwnd, 36, ref textColorRef, sizeof(int));
        }
    }

    private static int ToColorRef(System.Windows.Media.Color color) =>
        color.R | (color.G << 8) | (color.B << 16);

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);
}


