using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using PhantomPad.App.ViewModels;
using PhantomPad.Core.Pad;
using Brush = System.Windows.Media.Brush;
using Cursor = System.Windows.Input.Cursor;
using Cursors = System.Windows.Input.Cursors;
using KeyEventArgs = System.Windows.Input.KeyEventArgs;
using MouseEventArgs = System.Windows.Input.MouseEventArgs;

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

public partial class SettingsPage : System.Windows.Controls.UserControl
{
    private readonly SettingsViewModel? _vm;
    private readonly LiveInputVisualizerViewModel? _visualizer;
    private readonly Action? _saveSettings;
    private readonly Action? _copyDiagnostics;
    private readonly Action? _refreshSettings;
    private readonly MiddleClickAutoScrollController _autoScroll = new();
    private DispatcherTimer? _autoScrollTimer;
    private Cursor? _previousCursor;
    private bool _isSyncing;

    public SettingsPage() => InitializeComponent();

    internal SettingsPage(
        SettingsViewModel vm,
        Action saveSettings,
        Action copyDiagnostics,
        Action refreshSettings,
        LiveInputVisualizerViewModel? visualizer = null)
    {
        _vm = vm ?? throw new ArgumentNullException(nameof(vm));
        _saveSettings = saveSettings ?? throw new ArgumentNullException(nameof(saveSettings));
        _copyDiagnostics = copyDiagnostics ?? throw new ArgumentNullException(nameof(copyDiagnostics));
        _refreshSettings = refreshSettings ?? throw new ArgumentNullException(nameof(refreshSettings));
        _visualizer = visualizer;

        InitializeComponent();
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        if (_vm is null)
            return;

        _vm.Changed += OnViewModelChanged;
        if (_visualizer is not null)
        {
            _visualizer.Changed += RefreshVisualizer;
            _visualizer.SetOnSettingsPage(true);
        }
        _refreshSettings?.Invoke();
        SyncInputsFromViewModel();
        RefreshFeedback();
        RefreshVisualizer();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        StopAutoScroll();
        if (_vm is not null)
            _vm.Changed -= OnViewModelChanged;
        if (_visualizer is not null)
        {
            _visualizer.Changed -= RefreshVisualizer;
            _visualizer.SetOnSettingsPage(false);
            _visualizer.SetExpanded(false);
        }
    }

    private void OnScrollViewerPreviewMouseDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ChangedButton == MouseButton.Middle)
        {
            double y = e.GetPosition(SettingsScrollViewer).Y;
            if (_autoScroll.Toggle(y))
            {
                _previousCursor = SettingsScrollViewer.Cursor;
                SettingsScrollViewer.Cursor = Cursors.ScrollNS;
                SettingsScrollViewer.CaptureMouse();
                StartAutoScrollTimer();
            }
            else
            {
                StopAutoScroll();
            }
            e.Handled = true;
            return;
        }

        if (_autoScroll.IsActive)
        {
            StopAutoScroll();
            e.Handled = true;
        }
    }

    private void OnScrollViewerPreviewMouseMove(object sender, MouseEventArgs e)
    {
        if (!_autoScroll.IsActive)
            return;

        _autoScroll.UpdatePointer(e.GetPosition(SettingsScrollViewer).Y);
    }

    private void OnScrollViewerMouseLeave(object sender, MouseEventArgs e)
    {
        if (_autoScroll.IsActive)
            StopAutoScroll();
    }

    private void OnScrollViewerLostMouseCapture(object sender, MouseEventArgs e)
    {
        if (_autoScroll.IsActive)
            StopAutoScroll();
    }

    private void OnScrollViewerPreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (_autoScroll.IsActive && e.Key == Key.Escape)
        {
            StopAutoScroll();
            e.Handled = true;
        }
    }

    private void StartAutoScrollTimer()
    {
        if (_autoScrollTimer is null)
        {
            _autoScrollTimer = new DispatcherTimer(DispatcherPriority.Render, Dispatcher)
            {
                Interval = TimeSpan.FromMilliseconds(16),
            };
            _autoScrollTimer.Tick += OnAutoScrollTick;
        }
        _autoScrollTimer.Start();
    }

    private void OnAutoScrollTick(object? sender, EventArgs e)
    {
        double delta = _autoScroll.ComputeTickDelta();
        if (delta == 0.0)
            return;

        SettingsScrollViewer.ScrollToVerticalOffset(SettingsScrollViewer.VerticalOffset + delta);
    }

    private void StopAutoScroll()
    {
        bool wasActive = _autoScroll.IsActive;
        _autoScroll.Cancel();
        _autoScrollTimer?.Stop();
        if (wasActive)
        {
            SettingsScrollViewer.Cursor = _previousCursor;
            if (SettingsScrollViewer.IsMouseCaptured)
                SettingsScrollViewer.ReleaseMouseCapture();
        }
    }

    private void OnViewModelChanged()
    {
        if (_vm is null)
            return;

        SyncStartWithWindows();
        RefreshFeedback();
        RefreshGlobalHotkeyWarning();
    }

    private void SyncInputsFromViewModel()
    {
        if (_vm is null)
            return;

        _isSyncing = true;
        try
        {
            StartWithWindowsToggle.IsChecked = _vm.StartWithWindows;
            PcInputEnabledToggle.IsChecked = _vm.PcInputEnabled;
            GlobalHotkeysEnabledToggle.IsChecked = _vm.GlobalHotkeysEnabled;
            GlobalHotkeyList.ItemsSource = _vm.GlobalHotkeyShortcuts;
            PortBox.Text = _vm.PortText;
            SuspendGraceBox.Text = _vm.SuspendGraceSecText;
            IdleGraceBox.Text = _vm.IdleGraceSecText;
            LinkLostGraceBox.Text = _vm.LinkLostGraceSecText;
            TapHoldBox.Text = _vm.TapHoldMsText;
            DsuEnabledToggle.IsChecked = _vm.DsuEnabled;
            DsuPortBox.Text = _vm.DsuPortText;
            ControllerXboxRadio.IsChecked = _vm.ControllerType == VirtualControllerType.Xbox360;
            ControllerDs4Radio.IsChecked = _vm.IsDualShock4Selected;
            XboxDsuPanel.Visibility = _vm.ShowDsuPanel ? Visibility.Visible : Visibility.Collapsed;
            PrivacyNoticeText.Text = _vm.PrivacyNotice;
            RefreshGlobalHotkeyWarning();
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
            PcInputEnabledToggle.IsChecked = _vm.PcInputEnabled;
            GlobalHotkeysEnabledToggle.IsChecked = _vm.GlobalHotkeysEnabled;
            ControllerXboxRadio.IsChecked = _vm.ControllerType == VirtualControllerType.Xbox360;
            ControllerDs4Radio.IsChecked = _vm.IsDualShock4Selected;
            XboxDsuPanel.Visibility = _vm.ShowDsuPanel ? Visibility.Visible : Visibility.Collapsed;
        }
        finally
        {
            _isSyncing = false;
        }
    }

    private void RefreshGlobalHotkeyWarning()
    {
        if (_vm is null)
            return;

        if (string.IsNullOrWhiteSpace(_vm.GlobalHotkeyWarning))
        {
            GlobalHotkeyWarningBanner.Visibility = Visibility.Collapsed;
            return;
        }

        GlobalHotkeyWarningText.Text = _vm.GlobalHotkeyWarning;
        GlobalHotkeyWarningBanner.Visibility = Visibility.Visible;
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
        SetButtonIndicator(BtnGuide, TxtGuide, _visualizer.IsGuidePressed);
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

    private void PushInputsToViewModel()
    {
        if (_vm is null)
            return;

        _vm.StartWithWindows = StartWithWindowsToggle.IsChecked == true;
        _vm.PcInputEnabled = PcInputEnabledToggle.IsChecked == true;
        _vm.GlobalHotkeysEnabled = GlobalHotkeysEnabledToggle.IsChecked == true;
        _vm.PortText = PortBox.Text;
        _vm.SuspendGraceSecText = SuspendGraceBox.Text;
        _vm.IdleGraceSecText = IdleGraceBox.Text;
        _vm.LinkLostGraceSecText = LinkLostGraceBox.Text;
        _vm.TapHoldMsText = TapHoldBox.Text;
        _vm.DsuEnabled = DsuEnabledToggle.IsChecked == true;
        _vm.DsuPortText = DsuPortBox.Text;
        _vm.ControllerType = ControllerDs4Radio.IsChecked == true
            ? VirtualControllerType.DualShock4
            : VirtualControllerType.Xbox360;
    }

    private void OnControllerTypeChanged(object sender, RoutedEventArgs e)
    {
        if (_isSyncing || _vm is null)
            return;

        PushInputsToViewModel();
        XboxDsuPanel.Visibility = _vm.ShowDsuPanel ? Visibility.Visible : Visibility.Collapsed;
        _saveSettings?.Invoke();
    }

    private void OnStartWithWindowsChanged(object sender, RoutedEventArgs e)
    {
        if (_isSyncing || _vm is null)
            return;

        PushInputsToViewModel();
        _saveSettings?.Invoke();
    }

    private void OnPcInputEnabledChanged(object sender, RoutedEventArgs e)
    {
        if (_isSyncing || _vm is null)
            return;

        PushInputsToViewModel();
        _saveSettings?.Invoke();
    }

    private void OnGlobalHotkeysEnabledChanged(object sender, RoutedEventArgs e)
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
