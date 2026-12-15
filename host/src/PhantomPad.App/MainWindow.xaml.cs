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
    private readonly Func<TimeSpan> _getRemainingPairingTime;
    private readonly Action _saveSettings;
    private readonly Action _copyDiagnostics;
    private readonly Action _refreshSettings;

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
        Action refreshSettings)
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
        _getRemainingPairingTime = getRemainingPairingTime;
        _saveSettings = saveSettings;
        _copyDiagnostics = copyDiagnostics;
        _refreshSettings = refreshSettings;
        InitializeComponent();
        Nav.AddHandler(RadioButton.CheckedEvent, new RoutedEventHandler(OnNavChecked));
        SourceInitialized += OnSourceInitialized;
        Loaded += OnLoaded;
        Closed += OnClosed;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        _status.Changed += RefreshStatus;
        RefreshStatus();
        PageHost.Content = CreatePage("Connect");
    }

    private void OnClosed(object? sender, EventArgs e)
    {
        _status.Changed -= RefreshStatus;
        Nav.RemoveHandler(RadioButton.CheckedEvent, new RoutedEventHandler(OnNavChecked));
        SourceInitialized -= OnSourceInitialized;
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

    private System.Windows.Controls.UserControl CreatePage(string key) => key switch
    {
        "Phones" => new PhonesPage(_devices),
        "Network" => new NetworkPage(_network),
        "Settings" => new SettingsPage(_settings, _saveSettings, _copyDiagnostics, _refreshSettings),
        "About" => new AboutPage(),
        _ => new ConnectPage(_connect, _startPairing, _confirmPairing, _cancelPairing, _getRemainingPairingTime),
    };

    private void RefreshStatus()
    {
        StatusText.Text = _status.StateText;
        StatusDot.Fill = (Brush)FindResource(_getState() switch
        {
            HostRuntimeState.Connected => "SuccessBrush",
            HostRuntimeState.Listening => "AccentBrush",
            HostRuntimeState.Error => "ErrorTextBrush",
            _ => "TextMutedBrush",
        });
    }

    private void OnSourceInitialized(object? sender, EventArgs e)
    {
        int on = 1;
        DwmSetWindowAttribute(new WindowInteropHelper(this).Handle, 20, ref on, sizeof(int));
    }

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);
}


