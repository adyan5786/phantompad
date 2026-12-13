using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.ViewModels;

namespace PhantomPad.App;

internal sealed class NetworkCheckForm : Form
{
    private readonly NetworkCheckViewModel _viewModel;
    private readonly Label _headlineLabel;
    private readonly TextBox _summaryBox;
    private readonly Label _feedbackLabel;
    private readonly Button _markPrivateButton;
    private readonly Button _createFirewallButton;
    private readonly Button _showWifiPowerButton;
    private readonly Button _recheckButton;

    public NetworkCheckForm(NetworkCheckViewModel viewModel)
    {
        ArgumentNullException.ThrowIfNull(viewModel);
        _viewModel = viewModel;

        Text = "PhantomPad - Network Check";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(560, 420);
        DesignTokens.ApplyFormTheme(this);

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(DesignTokens.Space2),
            ColumnCount = 1,
            RowCount = 4,
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        _headlineLabel = new Label
        {
            AutoSize = true,
            MaximumSize = new Size(520, 0),
            Margin = new Padding(0, 0, 0, DesignTokens.Space1),
        };
        DesignTokens.StylePrimaryLabel(_headlineLabel, DesignTokens.FontSizeSubheading, FontStyle.Bold);

        _summaryBox = new TextBox
        {
            Multiline = true,
            ReadOnly = true,
            ScrollBars = ScrollBars.Vertical,
            Dock = DockStyle.Fill,
            BorderStyle = BorderStyle.FixedSingle,
            Margin = new Padding(0, 0, 0, DesignTokens.Space1),
        };
        DesignTokens.StyleInput(_summaryBox);

        var buttonRow = new FlowLayoutPanel
        {
            AutoSize = true,
            WrapContents = true,
            FlowDirection = FlowDirection.LeftToRight,
            Margin = new Padding(0, DesignTokens.Space1, 0, DesignTokens.Space1),
        };

        _markPrivateButton = new Button { Text = "Mark this network Private", AutoSize = true };
        DesignTokens.StylePrimaryButton(_markPrivateButton);
        _markPrivateButton.Click += async (_, _) => await RunActionAsync(_viewModel.MarkNetworkPrivate);

        _createFirewallButton = new Button { Text = "Create firewall rule", AutoSize = true };
        DesignTokens.StyleSecondaryButton(_createFirewallButton);
        _createFirewallButton.Click += async (_, _) => await RunActionAsync(_viewModel.CreateFirewallRule);

        _showWifiPowerButton = new Button { Text = "Show Wi-Fi power settings", AutoSize = true };
        DesignTokens.StyleSecondaryButton(_showWifiPowerButton);
        _showWifiPowerButton.Click += (_, _) => _viewModel.ShowWifiPowerSettings();

        _recheckButton = new Button { Text = "Re-check", AutoSize = true };
        DesignTokens.StyleSecondaryButton(_recheckButton);
        _recheckButton.Click += (_, _) => _viewModel.Refresh();

        buttonRow.Controls.Add(_markPrivateButton);
        buttonRow.Controls.Add(_createFirewallButton);
        buttonRow.Controls.Add(_showWifiPowerButton);
        buttonRow.Controls.Add(_recheckButton);

        _feedbackLabel = new Label
        {
            AutoSize = true,
            MaximumSize = new Size(520, 0),
            Margin = new Padding(0, DesignTokens.Space1 / 2, 0, 0),
        };
        DesignTokens.StylePrimaryLabel(_feedbackLabel, DesignTokens.FontSizeSmall);

        root.Controls.Add(_headlineLabel, 0, 0);
        root.Controls.Add(_summaryBox, 0, 1);
        root.Controls.Add(buttonRow, 0, 2);
        root.Controls.Add(_feedbackLabel, 0, 3);
        Controls.Add(root);

        _viewModel.Changed += OnViewModelChanged;
        FormClosed += (_, _) => _viewModel.Changed -= OnViewModelChanged;
        Render();
    }

    internal Button MarkPrivateButton => _markPrivateButton;
    internal Button CreateFirewallButton => _createFirewallButton;
    internal Button ShowWifiPowerButton => _showWifiPowerButton;

    private async Task RunActionAsync(Action action)
    {
        if (_viewModel.IsBusy)
            return;

        _viewModel.SetBusy(true);
        try
        {
            await Task.Run(action);
        }
        finally
        {
            if (!IsDisposed)
                _viewModel.SetBusy(false);
        }
    }

    private void OnViewModelChanged()
    {
        if (IsDisposed)
            return;

        if (InvokeRequired && IsHandleCreated)
        {
            BeginInvoke(Render);
            return;
        }

        Render();
    }

    private void Render()
    {
        if (IsDisposed)
            return;

        _headlineLabel.Text = _viewModel.HeadlineText;
        _headlineLabel.ForeColor = _viewModel.HasWarnings ? DesignTokens.Warning : DesignTokens.Success;
        _summaryBox.Text = _viewModel.SummaryText;

        _feedbackLabel.Text = _viewModel.FeedbackMessage;
        _feedbackLabel.ForeColor = _viewModel.FeedbackIsError
            ? DesignTokens.Error
            : DesignTokens.Success;

        bool enabled = !_viewModel.IsBusy;
        _markPrivateButton.Enabled = enabled;
        _createFirewallButton.Enabled = enabled;
        _showWifiPowerButton.Enabled = enabled;
        _recheckButton.Enabled = enabled;
    }
}
