using System.Windows;
using PhantomPad.App.ViewModels;
using Brush = System.Windows.Media.Brush;

namespace PhantomPad.App.Pages;

public partial class SettingsPage : System.Windows.Controls.UserControl
{
    private readonly SettingsViewModel? _vm;
    private readonly Action? _saveSettings;
    private readonly Action? _copyDiagnostics;
    private readonly Action? _refreshSettings;
    private bool _isSyncing;

    public SettingsPage() => InitializeComponent();

    internal SettingsPage(
        SettingsViewModel vm,
        Action saveSettings,
        Action copyDiagnostics,
        Action refreshSettings)
    {
        _vm = vm ?? throw new ArgumentNullException(nameof(vm));
        _saveSettings = saveSettings ?? throw new ArgumentNullException(nameof(saveSettings));
        _copyDiagnostics = copyDiagnostics ?? throw new ArgumentNullException(nameof(copyDiagnostics));
        _refreshSettings = refreshSettings ?? throw new ArgumentNullException(nameof(refreshSettings));

        InitializeComponent();
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        if (_vm is null)
            return;

        _vm.Changed += OnViewModelChanged;
        _refreshSettings?.Invoke();
        SyncInputsFromViewModel();
        RefreshFeedback();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        if (_vm is not null)
            _vm.Changed -= OnViewModelChanged;
    }

    private void OnViewModelChanged()
    {
        if (_vm is null)
            return;

        SyncStartWithWindows();
        RefreshFeedback();
    }

    private void SyncInputsFromViewModel()
    {
        if (_vm is null)
            return;

        _isSyncing = true;
        try
        {
            StartWithWindowsToggle.IsChecked = _vm.StartWithWindows;
            PortBox.Text = _vm.PortText;
            SuspendGraceBox.Text = _vm.SuspendGraceSecText;
            IdleGraceBox.Text = _vm.IdleGraceSecText;
            LinkLostGraceBox.Text = _vm.LinkLostGraceSecText;
            TapHoldBox.Text = _vm.TapHoldMsText;
            DsuEnabledToggle.IsChecked = _vm.DsuEnabled;
            DsuPortBox.Text = _vm.DsuPortText;
            PrivacyNoticeText.Text = _vm.PrivacyNotice;
        }
        finally
        {
            _isSyncing = false;
        }
    }

    private void SyncStartWithWindows()
    {
        if (_vm is null)
            return;

        _isSyncing = true;
        try
        {
            StartWithWindowsToggle.IsChecked = _vm.StartWithWindows;
        }
        finally
        {
            _isSyncing = false;
        }
    }

    private void RefreshFeedback()
    {
        if (_vm is null)
            return;

        if (string.IsNullOrWhiteSpace(_vm.FeedbackMessage))
        {
            FeedbackBanner.Visibility = Visibility.Collapsed;
            return;
        }

        FeedbackText.Text = _vm.FeedbackMessage;
        FeedbackText.Foreground = (Brush)FindResource(_vm.FeedbackIsError ? "ErrorTextBrush" : "TextSecondaryBrush");
        FeedbackBanner.Visibility = Visibility.Visible;
    }

    private void PushInputsToViewModel()
    {
        if (_vm is null)
            return;

        _vm.StartWithWindows = StartWithWindowsToggle.IsChecked == true;
        _vm.PortText = PortBox.Text;
        _vm.SuspendGraceSecText = SuspendGraceBox.Text;
        _vm.IdleGraceSecText = IdleGraceBox.Text;
        _vm.LinkLostGraceSecText = LinkLostGraceBox.Text;
        _vm.TapHoldMsText = TapHoldBox.Text;
        _vm.DsuEnabled = DsuEnabledToggle.IsChecked == true;
        _vm.DsuPortText = DsuPortBox.Text;
    }

    private void OnStartWithWindowsChanged(object sender, RoutedEventArgs e)
    {
        if (_isSyncing || _vm is null)
            return;

        PushInputsToViewModel();
        _saveSettings?.Invoke();
    }

    private void OnDsuEnabledChanged(object sender, RoutedEventArgs e)
    {
        if (_isSyncing || _vm is null)
            return;

        PushInputsToViewModel();
        _saveSettings?.Invoke();
    }

    private void OnDsuPortLostFocus(object sender, RoutedEventArgs e)
    {
        if (_isSyncing || _vm is null || DsuPortBox.Text == _vm.DsuPortText)
            return;

        PushInputsToViewModel();
        _saveSettings?.Invoke();
    }

    private void OnToggleAdvancedClick(object sender, RoutedEventArgs e)
    {
        bool show = AdvancedPanel.Visibility != Visibility.Visible;
        AdvancedPanel.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        AdvancedToggleButton.Content = show ? "Hide" : "Show";
    }

    private void OnSaveClick(object sender, RoutedEventArgs e)
    {
        if (_vm is null)
            return;

        PushInputsToViewModel();
        _saveSettings?.Invoke();
    }

    private void OnCopyDiagnosticsClick(object sender, RoutedEventArgs e)
    {
        _copyDiagnostics?.Invoke();
    }
}
