using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.ViewModels;
using PhantomPad.Windows.Settings;

namespace PhantomPad.App;

internal sealed class SettingsForm : Form
{
    private readonly SettingsViewModel _viewModel;
    private readonly TextBox _portBox;
    private readonly TextBox _suspendGraceBox;
    private readonly TextBox _idleGraceBox;
    private readonly TextBox _linkLostGraceBox;
    private readonly TextBox _tapHoldBox;
    private readonly CheckBox _startWithWindowsCheck;
    private readonly CheckBox _allowPublicCheck;
    private readonly Label _privacyLabel;
    private readonly Label _feedbackLabel;
    private bool _syncing;

    public SettingsForm(SettingsViewModel viewModel)
    {
        ArgumentNullException.ThrowIfNull(viewModel);
        _viewModel = viewModel;

        Text = "PhantomPad - Settings";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(480, 410);
        DesignTokens.ApplyFormTheme(this);

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(DesignTokens.Space2),
            ColumnCount = 2,
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 180));
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _portBox = CreateInputBox(120);
        _suspendGraceBox = CreateInputBox(120);
        _idleGraceBox = CreateInputBox(120);
        _linkLostGraceBox = CreateInputBox(120);
        _tapHoldBox = CreateInputBox(120);

        _startWithWindowsCheck = new CheckBox
        {
            Text = "Start PhantomPad with Windows",
            AutoSize = true,
            ForeColor = DesignTokens.TextPrimary,
        };

        _allowPublicCheck = new CheckBox
        {
            Text = "Allow Public networks (not recommended)",
            AutoSize = true,
            ForeColor = DesignTokens.Warning,
        };

        AddRow(root, "UDP port:", _portBox);
        AddRow(root, "Suspend grace (s):", _suspendGraceBox);
        AddRow(root, "Idle grace (s):", _idleGraceBox);
        AddRow(root, "Link-lost grace (s):", _linkLostGraceBox);
        AddRow(root, "Tap hold (ms):", _tapHoldBox);
        AddFullRow(root, _startWithWindowsCheck);

        var advancedHeader = new Label
        {
            Text = "Advanced",
            AutoSize = true,
            Margin = new Padding(0, DesignTokens.Space1, 0, DesignTokens.Space1 / 2),
        };
        DesignTokens.StyleSecondaryLabel(advancedHeader);
        advancedHeader.Font = DesignTokens.CreateFont(DesignTokens.FontSizeSmall, FontStyle.Bold);
        AddFullRow(root, advancedHeader);
        AddFullRow(root, _allowPublicCheck);

        var buttonRow = new FlowLayoutPanel
        {
            AutoSize = true,
            FlowDirection = FlowDirection.LeftToRight,
            Margin = new Padding(0, DesignTokens.Space1, 0, DesignTokens.Space1),
        };
        var saveButton = new Button { Text = "Save & Apply", AutoSize = true };
        DesignTokens.StylePrimaryButton(saveButton);
        saveButton.Click += OnSaveClick;

        var copyDiagnosticsButton = new Button { Text = "Copy diagnostics", AutoSize = true };
        DesignTokens.StyleSecondaryButton(copyDiagnosticsButton);
        copyDiagnosticsButton.Click += (_, _) => CopyDiagnosticsRequested?.Invoke();

        buttonRow.Controls.Add(saveButton);
        buttonRow.Controls.Add(copyDiagnosticsButton);
        AddFullRow(root, buttonRow);

        _privacyLabel = new Label
        {
            Text = _viewModel.PrivacyNotice,
            AutoSize = true,
            MaximumSize = new Size(440, 0),
            Margin = new Padding(0, 0, 0, DesignTokens.Space1),
        };
        DesignTokens.StyleSecondaryLabel(_privacyLabel);
        _privacyLabel.Font = DesignTokens.CreateFont(DesignTokens.FontSizeSmall);
        AddFullRow(root, _privacyLabel);

        _feedbackLabel = new Label
        {
            AutoSize = true,
            MaximumSize = new Size(440, 0),
            Margin = new Padding(0, 0, 0, 0),
        };
        DesignTokens.StylePrimaryLabel(_feedbackLabel, DesignTokens.FontSizeSmall);
        AddFullRow(root, _feedbackLabel);

        Controls.Add(root);

        _viewModel.Changed += Render;
        FormClosed += (_, _) => _viewModel.Changed -= Render;
        Render();
    }

    public event Action? SaveRequested;
    public event Action? CopyDiagnosticsRequested;

    private void OnSaveClick(object? sender, EventArgs e)
    {
        _viewModel.PortText = _portBox.Text;
        _viewModel.SuspendGraceSecText = _suspendGraceBox.Text;
        _viewModel.IdleGraceSecText = _idleGraceBox.Text;
        _viewModel.LinkLostGraceSecText = _linkLostGraceBox.Text;
        _viewModel.TapHoldMsText = _tapHoldBox.Text;
        _viewModel.StartWithWindows = _startWithWindowsCheck.Checked;
        _viewModel.AllowPublic = _allowPublicCheck.Checked;

        SaveRequested?.Invoke();
    }

    private void Render()
    {
        if (IsDisposed || _syncing)
            return;

        _syncing = true;
        try
        {
            _portBox.Text = _viewModel.PortText;
            _suspendGraceBox.Text = _viewModel.SuspendGraceSecText;
            _idleGraceBox.Text = _viewModel.IdleGraceSecText;
            _linkLostGraceBox.Text = _viewModel.LinkLostGraceSecText;
            _tapHoldBox.Text = _viewModel.TapHoldMsText;
            _startWithWindowsCheck.Checked = _viewModel.StartWithWindows;
            _allowPublicCheck.Checked = _viewModel.AllowPublic;

            _feedbackLabel.Text = _viewModel.FeedbackMessage ?? string.Empty;
            _feedbackLabel.ForeColor = _viewModel.FeedbackIsError
                ? DesignTokens.Error
                : DesignTokens.Success;
        }
        finally
        {
            _syncing = false;
        }
    }

    private static TextBox CreateInputBox(int width)
    {
        var box = new TextBox { Width = width, BorderStyle = BorderStyle.FixedSingle };
        DesignTokens.StyleInput(box);
        return box;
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
