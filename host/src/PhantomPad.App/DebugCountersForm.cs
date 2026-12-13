#if DEBUG
using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.ViewModels;

namespace PhantomPad.App;

internal sealed class DebugCountersForm : Form
{
    private readonly DebugCountersViewModel _viewModel;
    private readonly System.Windows.Forms.Timer _timer;
    private readonly Label _workingSetLabel;
    private readonly Label _cpuLabel;
    private readonly Label _allocsLabel;
    private readonly Label _gcLabel;

    public DebugCountersForm(DebugCountersViewModel viewModel)
    {
        ArgumentNullException.ThrowIfNull(viewModel);
        _viewModel = viewModel;

        Text = "PhantomPad - Debug Counters";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(420, 176);
        DesignTokens.ApplyFormTheme(this);

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(DesignTokens.Space2),
            ColumnCount = 2,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 140));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _workingSetLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_workingSetLabel, DesignTokens.FontSizeSubheading, FontStyle.Bold);
        _cpuLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_cpuLabel);
        _allocsLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_allocsLabel);
        _gcLabel = new Label { AutoSize = true };
        DesignTokens.StylePrimaryLabel(_gcLabel);

        AddRow(layout, "Working Set:", _workingSetLabel);
        AddRow(layout, "CPU:", _cpuLabel);
        AddRow(layout, "Allocations/s:", _allocsLabel);
        AddRow(layout, "GC Collections:", _gcLabel);

        Controls.Add(layout);

        _timer = new System.Windows.Forms.Timer { Interval = 1000 };
        _timer.Tick += (_, _) => _viewModel.Sample();

        _viewModel.Changed += Render;
        FormClosed += (_, _) =>
        {
            _timer.Stop();
            _timer.Dispose();
            _viewModel.Changed -= Render;
        };

        _viewModel.Sample();
        _timer.Start();
    }

    private void Render()
    {
        if (IsDisposed)
            return;

        _workingSetLabel.Text = _viewModel.WorkingSetText;
        _cpuLabel.Text = _viewModel.CpuText;
        _allocsLabel.Text = _viewModel.AllocationsPerSecText;
        _gcLabel.Text = _viewModel.GcCollectionsText;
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
#endif
