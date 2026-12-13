using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.ViewModels;

namespace PhantomPad.App;

internal sealed class StatusForm : Form
{
    private readonly StatusViewModel _viewModel;
    private readonly Label _stateLabel;
    private readonly Label _deviceLabel;
    private readonly Label _transportLabel;
    private readonly Label _rttLossLabel;
    private readonly Label _padButtonsLabel;
    private readonly Label _padAxesLabel;

    public StatusForm(StatusViewModel viewModel)
    {
        ArgumentNullException.ThrowIfNull(viewModel);
        _viewModel = viewModel;

        Text = "PhantomPad - Status";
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
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 140));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _stateLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_stateLabel, DesignTokens.FontSizeSubheading, FontStyle.Bold);
        _deviceLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_deviceLabel);
        _transportLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_transportLabel);
        _rttLossLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_rttLossLabel);
        _padButtonsLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_padButtonsLabel);
        _padAxesLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_padAxesLabel);

        AddRow(layout, "Status:", _stateLabel);
        AddRow(layout, "Connected Device:", _deviceLabel);
        AddRow(layout, "Transport:", _transportLabel);
        AddRow(layout, "Live RTT / Loss:", _rttLossLabel);
        AddRow(layout, "Pad Buttons:", _padButtonsLabel);
        AddRow(layout, "Pad Axes / Trig:", _padAxesLabel);

        Controls.Add(layout);

        _viewModel.Changed += Render;
        FormClosed += (_, _) => _viewModel.Changed -= Render;
        Render();
    }

    private void Render()
    {
        if (IsDisposed)
            return;

        _stateLabel.Text = _viewModel.StateText;
        _deviceLabel.Text = _viewModel.ConnectedDeviceText;
        _transportLabel.Text = _viewModel.TransportText;
        _rttLossLabel.Text = _viewModel.RttAndLossText;
        _padButtonsLabel.Text = _viewModel.PadButtonsText;
        _padAxesLabel.Text = _viewModel.PadAxesText;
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
}
