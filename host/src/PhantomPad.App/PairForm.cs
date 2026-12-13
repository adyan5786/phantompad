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
        ClientSize = new Size(440, 220);

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(12),
            ColumnCount = 2,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 120));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _statusLabel = new Label { AutoSize = true, MaximumSize = new Size(400, 0) };
        _deviceLabel = new Label { AutoSize = true };
        _codeLabel = new Label
        {
            AutoSize = true,
            Font = new Font(Font.FontFamily, 18f, FontStyle.Bold),
            ForeColor = Color.DarkBlue,
        };

        _openButton = new Button { Text = "Open 120 s Window", AutoSize = true };
        _acceptButton = new Button { Text = "Accept", AutoSize = true };
        _declineButton = new Button { Text = "Decline", AutoSize = true };
        _closeWindowButton = new Button { Text = "Close Window", AutoSize = true };

        _openButton.Click += (_, _) => OpenWindowRequested?.Invoke();
        _acceptButton.Click += (_, _) => AcceptRequested?.Invoke();
        _declineButton.Click += (_, _) => DeclineRequested?.Invoke();
        _closeWindowButton.Click += (_, _) => CloseWindowRequested?.Invoke();

        AddFullRow(layout, _statusLabel);
        AddRow(layout, "Device:", _deviceLabel);
        AddRow(layout, "6-Digit Code:", _codeLabel);

        var actions = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.LeftToRight };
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
        panel.Controls.Add(new Label { Text = label, AutoSize = true, Anchor = AnchorStyles.Left }, 0, row);
        panel.Controls.Add(control, 1, row);
    }

    private static void AddFullRow(TableLayoutPanel panel, Control control)
    {
        int row = panel.RowCount++;
        panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        panel.Controls.Add(control, 0, row);
        panel.SetColumnSpan(control, 2);
    }
}
