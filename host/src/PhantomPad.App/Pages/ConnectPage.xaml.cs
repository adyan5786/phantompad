using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using PhantomPad.App.Resources;
using PhantomPad.App.ViewModels;
using PhantomPad.Core.Pad;
using Brush = System.Windows.Media.Brush;

namespace PhantomPad.App.Pages;

internal sealed class WpfVisualizerTimer : IVisualizerTimer
{
    private readonly DispatcherTimer _timer;

    public WpfVisualizerTimer(Dispatcher dispatcher)
    {
        _timer = new DispatcherTimer(DispatcherPriority.Render, dispatcher)
        {
            Interval = TimeSpan.FromMilliseconds(33),
        };
        _timer.Tick += OnTick;
    }

    public event EventHandler? Tick;
    public bool IsRunning => _timer.IsEnabled;
    public void Start() => _timer.Start();
    public void Stop() => _timer.Stop();

    public void Dispose()
    {
        _timer.Stop();
        _timer.Tick -= OnTick;
    }

    private void OnTick(object? sender, EventArgs e) => Tick?.Invoke(this, e);
}

public partial class ConnectPage : System.Windows.Controls.UserControl
{
    private readonly ConnectViewModel? _vm;
    private readonly LiveInputVisualizerViewModel? _visualizer;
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
        Action? toggleListening = null,
        LiveInputVisualizerViewModel? visualizer = null)
    {
        _vm = vm ?? throw new ArgumentNullException(nameof(vm));
        _startPairing = startPairing ?? throw new ArgumentNullException(nameof(startPairing));
        _confirmPairing = confirmPairing ?? throw new ArgumentNullException(nameof(confirmPairing));
        _cancelPairing = cancelPairing ?? throw new ArgumentNullException(nameof(cancelPairing));
        _getRemainingTime = getRemainingTime ?? throw new ArgumentNullException(nameof(getRemainingTime));
        _toggleListening = toggleListening;
        _visualizer = visualizer;

        InitializeComponent();
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        if (_vm is null)
            return;

        _vm.Changed += Refresh;
        if (_visualizer is not null)
            _visualizer.Changed += RefreshVisualizer;
        _vm.Refresh();
        Refresh();
        RefreshVisualizer();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        if (_vm is not null)
            _vm.Changed -= Refresh;
        if (_visualizer is not null)
        {
            _visualizer.Changed -= RefreshVisualizer;
            _visualizer.SetExpanded(false);
        }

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

        if (_visualizer is not null)
        {
            _visualizer.SetConnected(_vm.IsConnected);
            VisualizerCard.Visibility = _vm.IsConnected ? Visibility.Visible : Visibility.Collapsed;
        }
        else
        {
            VisualizerCard.Visibility = Visibility.Collapsed;
        }
    }

    private void RefreshVisualizer()
    {
        if (_visualizer is null)
            return;

        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(RefreshVisualizer);
            return;
        }

        VisualizerBody.Visibility = _visualizer.IsExpanded ? Visibility.Visible : Visibility.Collapsed;
        VisualizerToggleButton.Content = _visualizer.IsExpanded ? "Hide" : "Show";
        if (!_visualizer.IsExpanded)
            return;

        Canvas.SetLeft(LeftStickDot, 29 + (_visualizer.LeftStickX * 26));
        Canvas.SetTop(LeftStickDot, 29 - (_visualizer.LeftStickY * 26));
        Canvas.SetLeft(RightStickDot, 29 + (_visualizer.RightStickX * 26));
        Canvas.SetTop(RightStickDot, 29 - (_visualizer.RightStickY * 26));

        LeftTriggerText.Text = _visualizer.LeftTriggerByte.ToString();
        RightTriggerText.Text = _visualizer.RightTriggerByte.ToString();
        LeftTriggerFill.Width = _visualizer.LeftTriggerFraction * 110;
        RightTriggerFill.Width = _visualizer.RightTriggerFraction * 110;

        MotionPanel.Visibility = _visualizer.IsMotionActive ? Visibility.Visible : Visibility.Collapsed;
        if (_visualizer.IsMotionActive)
        {
            Canvas.SetLeft(TiltDot, 30 + (_visualizer.TiltX * 26));
            Canvas.SetTop(TiltDot, 30 - (_visualizer.TiltY * 26));
        }

        SetButtonIndicator(BtnA, TxtA, _visualizer.IsPressed(PadButtons.A));
        SetButtonIndicator(BtnB, TxtB, _visualizer.IsPressed(PadButtons.B));
        SetButtonIndicator(BtnX, TxtX, _visualizer.IsPressed(PadButtons.X));
        SetButtonIndicator(BtnY, TxtY, _visualizer.IsPressed(PadButtons.Y));
        SetButtonIndicator(BtnLB, TxtLB, _visualizer.IsPressed(PadButtons.LB));
        SetButtonIndicator(BtnRB, TxtRB, _visualizer.IsPressed(PadButtons.RB));
        SetButtonIndicator(BtnBack, TxtBack, _visualizer.IsPressed(PadButtons.Back));
        SetButtonIndicator(BtnStart, TxtStart, _visualizer.IsPressed(PadButtons.Start));
        SetButtonIndicator(BtnLS, TxtLS, _visualizer.IsPressed(PadButtons.LStick));
        SetButtonIndicator(BtnRS, TxtRS, _visualizer.IsPressed(PadButtons.RStick));
        SetButtonIndicator(BtnDUp, TxtDUp, _visualizer.IsPressed(PadButtons.DUp));
        SetButtonIndicator(BtnDDown, TxtDDown, _visualizer.IsPressed(PadButtons.DDown));
        SetButtonIndicator(BtnDLeft, TxtDLeft, _visualizer.IsPressed(PadButtons.DLeft));
        SetButtonIndicator(BtnDRight, TxtDRight, _visualizer.IsPressed(PadButtons.DRight));

        LightbarPanel.Visibility = _visualizer.ShowLightbarSwatch ? Visibility.Visible : Visibility.Collapsed;
        if (_visualizer.ShowLightbarSwatch)
        {
            LightbarHexText.Text = _visualizer.LightbarHexText;
            LightbarSwatch.Background = _visualizer.HasLightbarColor
                ? DesignTokens.CreateWpfBrush(_visualizer.LightbarR, _visualizer.LightbarG, _visualizer.LightbarB)
                : (Brush)FindResource("SurfaceRaisedBrush");
        }

        if (string.IsNullOrWhiteSpace(_visualizer.RumbleStatusText))
        {
            RumbleStatusText.Visibility = Visibility.Collapsed;
        }
        else
        {
            RumbleStatusText.Text = _visualizer.RumbleStatusText;
            RumbleStatusText.Visibility = Visibility.Visible;
        }
    }

    private void SetButtonIndicator(Border border, TextBlock label, bool pressed)
    {
        border.Background = (Brush)FindResource(pressed ? "AccentBrush" : "SurfaceRaisedBrush");
        border.BorderBrush = (Brush)FindResource(pressed ? "AccentBrush" : "LineBrush");
        label.Foreground = (Brush)FindResource(pressed ? "OnAccentBrush" : "TextSecondaryBrush");
    }

    private void OnToggleVisualizerClick(object sender, RoutedEventArgs e)
    {
        if (_visualizer is null)
            return;
        _visualizer.SetExpanded(!_visualizer.IsExpanded);
    }

    private void OnTestRumbleClick(object sender, RoutedEventArgs e) => _visualizer?.TriggerTestRumble();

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
