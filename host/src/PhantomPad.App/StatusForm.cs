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
        ClientSize = new Size(460, 230);

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(12),
            ColumnCount = 2,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 130));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _stateLabel = new Label { AutoSize = true, Font = new Font(Font, FontStyle.Bold) };
        _deviceLabel = new Label { AutoSize = true };
        _transportLabel = new Label { AutoSize = true };
        _rttLossLabel = new Label { AutoSize = true };
        _padButtonsLabel = new Label { AutoSize = true };
        _padAxesLabel = new Label { AutoSize = true };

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
        panel.Controls.Add(new Label { Text = label, AutoSize = true, Anchor = AnchorStyles.Left }, 0, row);
        panel.Controls.Add(control, 1, row);
    }
}
