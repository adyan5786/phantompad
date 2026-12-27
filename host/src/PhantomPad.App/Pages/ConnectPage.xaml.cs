using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using PhantomPad.App.Resources;
using PhantomPad.App.ViewModels;
using Brush = System.Windows.Media.Brush;

namespace PhantomPad.App.Pages;

public partial class ConnectPage : System.Windows.Controls.UserControl
{
    private readonly ConnectViewModel? _vm;
    private readonly Action? _startPairing;
    private readonly Action? _confirmPairing;
    private readonly Action? _cancelPairing;
    private readonly Action? _toggleListening;
    private readonly Func<TimeSpan>? _getRemainingTime;
    private DispatcherTimer? _countdownTimer;

    public ConnectPage() => InitializeComponent();

    internal ConnectPage(
        ConnectViewModel vm,
        Action startPairing,
        Action confirmPairing,
        Action cancelPairing,
        Func<TimeSpan> getRemainingTime,
        Action? toggleListening = null)
    {
        _vm = vm ?? throw new ArgumentNullException(nameof(vm));
        _startPairing = startPairing ?? throw new ArgumentNullException(nameof(startPairing));
        _confirmPairing = confirmPairing ?? throw new ArgumentNullException(nameof(confirmPairing));
        _cancelPairing = cancelPairing ?? throw new ArgumentNullException(nameof(cancelPairing));
        _getRemainingTime = getRemainingTime ?? throw new ArgumentNullException(nameof(getRemainingTime));
        _toggleListening = toggleListening;

        InitializeComponent();
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        if (_vm is null)
            return;

        _vm.Changed += Refresh;
        _vm.Refresh();
        Refresh();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        if (_vm is not null)
            _vm.Changed -= Refresh;

        StopCountdownTimer();
    }

    private void Refresh()
    {
        if (_vm is null)
            return;

        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(Refresh);
            return;
        }

        StatusLineText.Text = _vm.StatusLineText;
        StatusDot.Fill = (Brush)FindResource(StatusViewModel.GetBrushKey(_vm.StatusTone));
        ToggleListeningButton.Content = _vm.ToggleListeningButtonText;
        ToggleListeningButton.Visibility = _toggleListening is not null ? Visibility.Visible : Visibility.Collapsed;
        DsuStatusText.Text = _vm.DsuStatusText;
        DsuStatusText.Visibility = _vm.ShowDsuStatus ? Visibility.Visible : Visibility.Collapsed;

        DriverMissingBanner.Visibility = _vm.IsDriverMissing ? Visibility.Visible : Visibility.Collapsed;
        FirstRunGuideCard.Visibility = _vm.ShowFirstRunGuide ? Visibility.Visible : Visibility.Collapsed;

        StartPairingButton.IsEnabled = _vm.CanStartPairing;
        StartPairingButton.Style = (Style)FindResource(_vm.IsConnected ? "SecondaryButton" : "PrimaryButton");

        if (_vm.IsPairingOpen)
        {
            PairingFeedbackBox.Visibility = Visibility.Collapsed;
            PairingPanel.Visibility = Visibility.Visible;
            PairingPhoneNameText.Text = _vm.HasPendingPairRequest
                ? _vm.PairingDeviceName
                : "Waiting for phone...";
            PairingCodeText.Text = _vm.PairingCode;
            PairingRemainingText.Text = _vm.PairingRemainingText;
            PairingPromptText.Text = _vm.PairingStatusMessage;
            ConfirmPairingButton.IsEnabled = _vm.HasPendingPairRequest;
            EnsureCountdownTimer();
        }
        else
        {
            StopCountdownTimer();
            PairingPanel.Visibility = Visibility.Collapsed;
            if (_vm.ShowPairingFeedback)
            {
                PairingFeedbackText.Text = _vm.PairingStatusMessage;
                var (bgKey, borderKey, fgKey) = _vm.PairFlowState switch
                {
                    PairFlowState.Succeeded => ("SuccessTintBrush", "SuccessBorderBrush", "SuccessBrush"),
                    PairFlowState.TimedOut or PairFlowState.Declined => ("WarningTintBrush", "WarningBorderBrush", "WarningBrush"),
                    PairFlowState.Failed => ("ErrorTintBrush", "ErrorBorderBrush", "ErrorTextBrush"),
                    _ => ("SurfaceRaisedBrush", "LineBrush", "TextSecondaryBrush"),
                };
                PairingFeedbackBox.Background = (Brush)FindResource(bgKey);
                PairingFeedbackBox.BorderBrush = (Brush)FindResource(borderKey);
                PairingFeedbackText.Foreground = (Brush)FindResource(fgKey);
                PairingFeedbackBox.Visibility = Visibility.Visible;
            }
            else
            {
                PairingFeedbackBox.Visibility = Visibility.Collapsed;
            }
        }

        NetworksList.ItemsSource = _vm.NetworkRows;
        NoNetworksText.Visibility = _vm.NetworkRows.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        LastConnectedText.Text = _vm.LastConnectedText;
    }

    private void EnsureCountdownTimer()
    {
        if (_countdownTimer is not null)
            return;

        _countdownTimer = new DispatcherTimer(DispatcherPriority.Normal, Dispatcher)
        {
            Interval = TimeSpan.FromSeconds(1),
        };
        _countdownTimer.Tick += OnCountdownTick;
        _countdownTimer.Start();
    }

    private void StopCountdownTimer()
    {
        if (_countdownTimer is null)
            return;

        _countdownTimer.Stop();
        _countdownTimer.Tick -= OnCountdownTick;
        _countdownTimer = null;
    }

    private void OnCountdownTick(object? sender, EventArgs e)
    {
        if (_vm is null || _getRemainingTime is null || !_vm.IsPairingOpen)
        {
            StopCountdownTimer();
            return;
        }

        _vm.UpdatePairingRemaining(_getRemainingTime());
    }

    private void OnStartPairingClick(object sender, RoutedEventArgs e) => _startPairing?.Invoke();

    private void OnToggleListeningClick(object sender, RoutedEventArgs e) => _toggleListening?.Invoke();

    private void OnOpenDriverDownloadClick(object sender, RoutedEventArgs e)
    {
        try
        {
            Process.Start(new ProcessStartInfo
            {
                FileName = AppStrings.DriverMissingDownloadUrl,
                UseShellExecute = true,
            });
        }
        catch
        {
        }
    }

    private void OnConfirmPairingClick(object sender, RoutedEventArgs e) => _confirmPairing?.Invoke();

    private void OnCancelPairingClick(object sender, RoutedEventArgs e) => _cancelPairing?.Invoke();

    private void OnCopyAddressClick(object sender, RoutedEventArgs e)
    {
        if (sender is System.Windows.Controls.Button { Tag: string address } && !string.IsNullOrWhiteSpace(address))
        {
            try
            {
                System.Windows.Clipboard.SetText(address);
            }
            catch
            {
            }
        }
    }
}
