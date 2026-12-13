using System.Drawing;
using System.Windows.Forms;
using PhantomPad.Windows.Runtime;
using PhantomPad.Windows.Settings;

namespace PhantomPad.App;

internal sealed class HostStatusForm : Form
{
    private readonly Label _stateLabel;
    private readonly Label _endpointLabel;
    private readonly Label _deviceLabel;
    private readonly Label _pairingLabel;
    private readonly Button _confirmPairButton;
    private readonly Button _declinePairButton;
    private readonly NumericUpDown _portInput;
    private readonly TextBox _hostNameInput;
    private readonly CheckBox _allowPublicCheck;
    private readonly CheckBox _startWithWindowsCheck;
    private readonly Button _toggleListenButton;
    private readonly Button _pairButton;
    private readonly Button _saveSettingsButton;

    public HostStatusForm(
        HostSettings settings,
        HostRuntimeState state,
        string? endpoint,
        string? connectedDevice,
        string? lastError,
        bool startWithWindowsEnabled)
    {
        Text = "PhantomPad Host";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(440, 360);
        DesignTokens.ApplyFormTheme(this);

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(DesignTokens.Space2),
            ColumnCount = 2,
            AutoSize = false,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 140));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _stateLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_stateLabel, DesignTokens.FontSizeSubheading, FontStyle.Bold);
        _endpointLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_endpointLabel);
        _deviceLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_deviceLabel);
        _pairingLabel = new Label { AutoSize = true };
        DesignTokens.StyleAccentLabel(_pairingLabel, DesignTokens.FontSizeBody, FontStyle.Bold);

        _portInput = new NumericUpDown { Minimum = 1, Maximum = 65535, Value = settings.Port, Width = 100 };
        DesignTokens.StyleInput(_portInput);
        _hostNameInput = new TextBox { Text = settings.HostName ?? string.Empty, Width = 220 };
        DesignTokens.StyleInput(_hostNameInput);
        _allowPublicCheck = new CheckBox { Text = "Allow public network interfaces", Checked = settings.AllowPublic, AutoSize = true, ForeColor = DesignTokens.TextPrimary };
        _startWithWindowsCheck = new CheckBox { Text = "Start with Windows", Checked = startWithWindowsEnabled, AutoSize = true, ForeColor = DesignTokens.TextPrimary };

        _confirmPairButton = new Button { Text = "Confirm Pair", Visible = false, AutoSize = true };
        _declinePairButton = new Button { Text = "Decline", Visible = false, AutoSize = true };
        _toggleListenButton = new Button { AutoSize = true };
        _pairButton = new Button { Text = "Pair New Device", AutoSize = true };
        _saveSettingsButton = new Button { Text = "Save Settings", AutoSize = true };

        DesignTokens.StylePrimaryButton(_confirmPairButton);
        DesignTokens.StyleSecondaryButton(_declinePairButton);
        DesignTokens.StyleSecondaryButton(_toggleListenButton);
        DesignTokens.StylePrimaryButton(_pairButton);
        DesignTokens.StyleSecondaryButton(_saveSettingsButton);

        _confirmPairButton.Click += (_, _) => ConfirmPairingRequested?.Invoke();
        _declinePairButton.Click += (_, _) => DeclinePairingRequested?.Invoke();
        _toggleListenButton.Click += (_, _) => ToggleListeningRequested?.Invoke();
        _pairButton.Click += (_, _) => PairRequested?.Invoke();
        _saveSettingsButton.Click += (_, _) => SaveSettingsRequested?.Invoke(new HostSettings
        {
            Port = (ushort)_portInput.Value,
            HostName = string.IsNullOrWhiteSpace(_hostNameInput.Text) ? null : _hostNameInput.Text.Trim(),
            AllowPublic = _allowPublicCheck.Checked,
            StartWithWindows = _startWithWindowsCheck.Checked,
            StartListening = settings.StartListening,
        });

        AddRow(layout, "Status:", _stateLabel);
        AddRow(layout, "Endpoint:", _endpointLabel);
        AddRow(layout, "Device:", _deviceLabel);
        AddRow(layout, "UDP Port:", _portInput);
        AddRow(layout, "Host Name:", _hostNameInput);
        AddFullRow(layout, _allowPublicCheck);
        AddFullRow(layout, _startWithWindowsCheck);
        AddFullRow(layout, _pairingLabel);

        var pairActions = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.LeftToRight };
        pairActions.Controls.Add(_confirmPairButton);
        pairActions.Controls.Add(_declinePairButton);
        AddFullRow(layout, pairActions);

        var mainActions = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.LeftToRight };
        mainActions.Controls.Add(_toggleListenButton);
        mainActions.Controls.Add(_pairButton);
        mainActions.Controls.Add(_saveSettingsButton);
        AddFullRow(layout, mainActions);

        Controls.Add(layout);

        UpdateStatus(state, endpoint, connectedDevice, lastError, isPairing: false);
    }

    public event Action? ToggleListeningRequested;
    public event Action? PairRequested;
    public event Action? ConfirmPairingRequested;
    public event Action? DeclinePairingRequested;
    public event Action<HostSettings>? SaveSettingsRequested;

    public void UpdateStatus(
        HostRuntimeState state,
        string? endpoint,
        string? connectedDevice,
        string? lastError,
        bool isPairing)
    {
        _stateLabel.Text = isPairing
            ? "Pairing (120 s window open)"
            : state switch
            {
                HostRuntimeState.Idle => "Paused (Idle)",
                HostRuntimeState.Listening => "Listening",
                HostRuntimeState.Connected => "Connected",
                HostRuntimeState.Error => $"Error: {lastError ?? "Unknown error"}",
                _ => state.ToString(),
            };

        _endpointLabel.Text = string.IsNullOrWhiteSpace(endpoint) ? "-" : endpoint;
        _deviceLabel.Text = string.IsNullOrWhiteSpace(connectedDevice) ? "None" : connectedDevice;
        _toggleListenButton.Text = state is HostRuntimeState.Listening or HostRuntimeState.Connected
            ? "Pause Listening"
            : "Resume Listening";
    }

    public void SetPairingPrompt(string? message, bool hasActiveRequest)
    {
        _pairingLabel.Text = message ?? string.Empty;
        _confirmPairButton.Visible = hasActiveRequest;
        _declinePairButton.Visible = hasActiveRequest;
    }

    private static void AddRow(TableLayoutPanel panel, string label, Control control)
    {
        int row = panel.RowCount++;
        panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        var caption = new Label
        {
            Text = label,
            AutoSize = true,
            Anchor = AnchorStyles.Left,
            Margin = new Padding(0, 0, DesignTokens.Space1, DesignTokens.Space1),
        };
        DesignTokens.StyleSecondaryLabel(caption);
        control.Margin = new Padding(0, 0, 0, DesignTokens.Space1);
        panel.Controls.Add(caption, 0, row);
        panel.Controls.Add(control, 1, row);
    }

    private static void AddFullRow(TableLayoutPanel panel, Control control)
    {
        int row = panel.RowCount++;
        panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        control.Margin = new Padding(0, 0, 0, DesignTokens.Space1);
        panel.Controls.Add(control, 0, row);
        panel.SetColumnSpan(control, 2);
    }
}
