using System.Windows;
using PhantomPad.App.ViewModels;
using Brush = System.Windows.Media.Brush;

namespace PhantomPad.App.Pages;

public partial class NetworkPage : System.Windows.Controls.UserControl
{
    private readonly NetworkCheckViewModel? _vm;
    private bool _updatingUi;

    public NetworkPage() => InitializeComponent();

    internal NetworkPage(NetworkCheckViewModel vm)
    {
        _vm = vm ?? throw new ArgumentNullException(nameof(vm));
        InitializeComponent();
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        if (_vm is null)
            return;

        _vm.Changed += OnVmChanged;
        _vm.Refresh();
        Refresh();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        if (_vm is not null)
            _vm.Changed -= OnVmChanged;
    }

    private void OnVmChanged()
    {
        if (Dispatcher.CheckAccess())
            Refresh();
        else
            Dispatcher.BeginInvoke(Refresh);
    }

    private void Refresh()
    {
        if (_vm is null)
            return;

        _updatingUi = true;
        try
        {
            HeadlineText.Text = _vm.HeadlineText;
            AdaptersList.ItemsSource = _vm.Adapters;
            NoAdaptersText.Visibility = _vm.Adapters.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
            OtherAdaptersList.ItemsSource = _vm.OtherAdapters;
            OtherAdaptersSection.Visibility = _vm.OtherAdapters.Count > 0 ? Visibility.Visible : Visibility.Collapsed;

            FirewallStatusText.Text = _vm.FirewallStatusText;
            FirewallStatusText.Foreground = (Brush)FindResource(_vm.HasFirewallRule ? "SuccessBrush" : "WarningBrush");
            CreateFirewallButton.Visibility = _vm.ShowCreateFirewallButton ? Visibility.Visible : Visibility.Collapsed;
            WifiPowerSection.Visibility = _vm.ShowWifiPowerAdvice ? Visibility.Visible : Visibility.Collapsed;
            WifiGuidanceText.Text = _vm.WifiGuidanceText;
            AllowPublicToggle.IsChecked = _vm.AllowPublic;
            AllowPublicWarningText.Text = _vm.AllowPublicWarningText;

            if (string.IsNullOrWhiteSpace(_vm.FeedbackMessage))
            {
                FeedbackBanner.Visibility = Visibility.Collapsed;
            }
            else
            {
                FeedbackText.Text = _vm.FeedbackMessage;
                FeedbackText.Foreground = (Brush)FindResource(_vm.FeedbackIsError ? "ErrorTextBrush" : "SuccessBrush");
                FeedbackBanner.Visibility = Visibility.Visible;
            }

            bool enabled = !_vm.IsBusy;
            CreateFirewallButton.IsEnabled = enabled;
            ShowWifiPowerButton.IsEnabled = enabled;
            RefreshButton.IsEnabled = enabled;
            AllowPublicToggle.IsEnabled = enabled;
            AdaptersList.IsEnabled = enabled;
        }
        finally
        {
            _updatingUi = false;
        }
    }

    private void OnMakePrivateClick(object sender, RoutedEventArgs e)
    {
        if (_vm is null || _vm.IsBusy)
            return;

        RunAsync(_vm.MarkNetworkPrivate);
    }

    private void OnCreateFirewallClick(object sender, RoutedEventArgs e)
    {
        if (_vm is null || _vm.IsBusy)
            return;

        RunAsync(_vm.CreateFirewallRule);
    }

    private void OnShowWifiPowerClick(object sender, RoutedEventArgs e) => _vm?.ShowWifiPowerSettings();

    private void OnRefreshClick(object sender, RoutedEventArgs e)
    {
        _vm?.ClearFeedback();
        _vm?.Refresh();
    }

    private void OnToggleOtherAdaptersClick(object sender, RoutedEventArgs e)
    {
        bool show = OtherAdaptersList.Visibility != Visibility.Visible;
        OtherAdaptersList.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        OtherAdaptersToggleButton.Content = show ? "Hide" : "Show";
    }

    private void OnAllowPublicChanged(object sender, RoutedEventArgs e)
    {
        if (_updatingUi || _vm is null)
            return;

        _vm.SetAllowPublic(AllowPublicToggle.IsChecked == true);
    }

    private async void RunAsync(Action action)
    {
        if (_vm is null)
            return;

        _vm.SetBusy(true);
        try
        {
            await Task.Run(action);
        }
        finally
        {
            _vm.SetBusy(false);
        }
    }
}
