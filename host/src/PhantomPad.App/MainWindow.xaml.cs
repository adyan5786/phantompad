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

    internal MainWindow(StatusViewModel status, Func<HostRuntimeState> getState)
    {
        _status = status;
        _getState = getState;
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

    private static System.Windows.Controls.UserControl CreatePage(string key) => key switch
    {
        "Phones" => new PhonesPage(),
        "Network" => new NetworkPage(),
        "Settings" => new SettingsPage(),
        "About" => new AboutPage(),
        _ => new ConnectPage(),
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


