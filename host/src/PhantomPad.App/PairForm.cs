using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.ViewModels;

namespace PhantomPad.App;

internal sealed class PairForm : Form
{
    private readonly PairViewModel _viewModel;
    private readonly Label _statusLabel;
    private readonly Label _deviceLabel;
    private readonly Label _codeLabel;
    private readonly Button _openButton;
    private readonly Button _acceptButton;
    private readonly Button _declineButton;
    private readonly Button _closeWindowButton;

    public PairForm(PairViewModel viewModel)
    {
        ArgumentNullException.ThrowIfNull(viewModel);
        _viewModel = viewModel;

        Text = "PhantomPad - Pair Device";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(460, 232);
        DesignTokens.ApplyFormTheme(this);

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(DesignTokens.Space2),
            ColumnCount = 2,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 128));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _statusLabel = new Label { AutoSize = true, MaximumSize = new Size(420, 0) };
        DesignTokens.StylePrimaryLabel(_statusLabel);
        _deviceLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_deviceLabel);
        _codeLabel = new Label { AutoSize = true };
        DesignTokens.StyleAccentLabel(_codeLabel, DesignTokens.FontSizeHeading, FontStyle.Bold);

        _openButton = new Button { Text = "Open 120 s Window", AutoSize = true };
        _acceptButton = new Button { Text = "Accept", AutoSize = true };
        _declineButton = new Button { Text = "Decline", AutoSize = true };
        _closeWindowButton = new Button { Text = "Close Window", AutoSize = true };

        DesignTokens.StylePrimaryButton(_openButton);
        DesignTokens.StylePrimaryButton(_acceptButton);
        DesignTokens.StyleSecondaryButton(_declineButton);
        DesignTokens.StyleSecondaryButton(_closeWindowButton);

        _openButton.Click += (_, _) => OpenWindowRequested?.Invoke();
        _acceptButton.Click += (_, _) => AcceptRequested?.Invoke();
        _declineButton.Click += (_, _) => DeclineRequested?.Invoke();
        _closeWindowButton.Click += (_, _) => CloseWindowRequested?.Invoke();

        AddFullRow(layout, _statusLabel);
        AddRow(layout, "Device:", _deviceLabel);
        AddRow(layout, "6-Digit Code:", _codeLabel);

        var actions = new FlowLayoutPanel
        {
            AutoSize = true,
            FlowDirection = FlowDirection.LeftToRight,
            Margin = new Padding(0, DesignTokens.Space1, 0, 0),
        };
        actions.Controls.Add(_openButton);
        actions.Controls.Add(_acceptButton);
        actions.Controls.Add(_declineButton);
        actions.Controls.Add(_closeWindowButton);
        AddFullRow(layout, actions);

        Controls.Add(layout);

        _viewModel.Changed += Render;
        FormClosed += (_, _) => _viewModel.Changed -= Render;
        Render();
    }

    public event Action? OpenWindowRequested;
    public event Action? AcceptRequested;
    public event Action? DeclineRequested;
    public event Action? CloseWindowRequested;

    private void Render()
    {
        if (IsDisposed)
            return;

        _statusLabel.Text = _viewModel.StatusMessage;
        _deviceLabel.Text = _viewModel.RequestingDeviceName;
        _codeLabel.Text = _viewModel.PairingCode;
        _openButton.Enabled = _viewModel.CanOpenWindow;
        _acceptButton.Enabled = _viewModel.CanAcceptOrDecline;
        _declineButton.Enabled = _viewModel.CanAcceptOrDecline;
        _closeWindowButton.Enabled = _viewModel.CanCloseWindow;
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
