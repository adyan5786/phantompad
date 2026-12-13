using System.Drawing;
using System.Windows.Forms;
using PhantomPad.App.ViewModels;

namespace PhantomPad.App;

internal sealed class DevicesForm : Form
{
    private readonly DevicesViewModel _viewModel;
    private readonly ListView _deviceList;
    private readonly TextBox _renameBox;
    private readonly Button _renameButton;
    private readonly Button _revokeButton;
    private readonly Button _refreshButton;

    public DevicesForm(DevicesViewModel viewModel)
    {
        ArgumentNullException.ThrowIfNull(viewModel);
        _viewModel = viewModel;

        Text = "PhantomPad - Trusted Devices";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(540, 336);
        Padding = new Padding(DesignTokens.Space2);
        DesignTokens.ApplyFormTheme(this);

        _deviceList = new ListView
        {
            Dock = DockStyle.Fill,
            View = View.Details,
            FullRowSelect = true,
            MultiSelect = false,
            HideSelection = false,
        };
        DesignTokens.StyleListView(_deviceList);
        _deviceList.Columns.Add("Name", 160);
        _deviceList.Columns.Add("Status", 80);
        _deviceList.Columns.Add("Device ID", 130);
        _deviceList.Columns.Add("Last Seen", 120);

        _renameBox = new TextBox { Width = 180, Margin = new Padding(0, 2, DesignTokens.Space1, 0) };
        DesignTokens.StyleInput(_renameBox);
        _renameButton = new Button { Text = "Rename", AutoSize = true, Enabled = false };
        _revokeButton = new Button { Text = "Revoke", AutoSize = true, Enabled = false };
        _refreshButton = new Button { Text = "Refresh", AutoSize = true };
        DesignTokens.StylePrimaryButton(_renameButton);
        DesignTokens.StyleSecondaryButton(_revokeButton);
        DesignTokens.StyleSecondaryButton(_refreshButton);

        _deviceList.SelectedIndexChanged += (_, _) => UpdateSelectionControls();
        _renameButton.Click += (_, _) =>
        {
            if (SelectedDevice is { } item)
                _viewModel.Rename(item.DeviceId, _renameBox.Text);
        };
        _revokeButton.Click += (_, _) =>
        {
            if (SelectedDevice is { } item)
                _viewModel.Revoke(item.DeviceId);
        };
        _refreshButton.Click += (_, _) => _viewModel.Refresh();

        var bottomBar = new FlowLayoutPanel
        {
            Dock = DockStyle.Bottom,
            AutoSize = true,
            Padding = new Padding(0, DesignTokens.Space1, 0, 0),
            FlowDirection = FlowDirection.LeftToRight,
        };
        bottomBar.Controls.Add(_renameBox);
        bottomBar.Controls.Add(_renameButton);
        bottomBar.Controls.Add(_revokeButton);
        bottomBar.Controls.Add(_refreshButton);

        Controls.Add(_deviceList);
        Controls.Add(bottomBar);

        _viewModel.Changed += Render;
        FormClosed += (_, _) => _viewModel.Changed -= Render;
        Render();
    }

    private TrustedDeviceItem? SelectedDevice =>
        _deviceList.SelectedItems.Count > 0 ? _deviceList.SelectedItems[0].Tag as TrustedDeviceItem : null;

    private void Render()
    {
        if (IsDisposed)
            return;

        _deviceList.BeginUpdate();
        _deviceList.Items.Clear();
        foreach (TrustedDeviceItem device in _viewModel.Devices)
        {
            var row = new ListViewItem(device.DisplayName) { Tag = device };
            row.SubItems.Add(device.StatusText);
            row.SubItems.Add(device.DeviceId);
            row.SubItems.Add(device.LastSeen.ToLocalTime().ToString("yyyy-MM-dd HH:mm"));
            _deviceList.Items.Add(row);
        }
        _deviceList.EndUpdate();
        UpdateSelectionControls();
    }

    private void UpdateSelectionControls()
    {
        TrustedDeviceItem? selected = SelectedDevice;
        bool hasSelection = selected is not null;
        _renameButton.Enabled = hasSelection;
        _revokeButton.Enabled = selected is { Revoked: false };
        if (selected is not null)
            _renameBox.Text = selected.Name;
        else
            _renameBox.Clear();
    }
}
