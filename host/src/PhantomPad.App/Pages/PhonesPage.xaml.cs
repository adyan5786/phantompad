using System.Windows;
using PhantomPad.App.ViewModels;

namespace PhantomPad.App.Pages;

public partial class PhonesPage : System.Windows.Controls.UserControl
{
    private readonly DevicesViewModel? _vm;
    private string? _renamingDeviceId;

    public PhonesPage() => InitializeComponent();

    internal PhonesPage(DevicesViewModel vm)
    {
        _vm = vm ?? throw new ArgumentNullException(nameof(vm));
        InitializeComponent();
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        if (_vm is null)
            return;

        _vm.Changed += Refresh;
        _vm.Refresh();
        Refresh();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        if (_vm is not null)
            _vm.Changed -= Refresh;
    }

    private void Refresh()
    {
        if (_vm is null)
            return;

        IReadOnlyList<TrustedDeviceItem> phones = _vm.TrustedDevices;
        PhonesList.ItemsSource = phones;
        EmptyPhonesText.Visibility = phones.Count == 0 ? Visibility.Visible : Visibility.Collapsed;

        if (_vm.HasPendingRemove)
        {
            RemoveConfirmText.Text = _vm.PendingRemoveConfirmationText;
            RemoveConfirmPanel.Visibility = Visibility.Visible;
        }
        else
        {
            RemoveConfirmPanel.Visibility = Visibility.Collapsed;
        }

        if (_renamingDeviceId is not null &&
            !phones.Any(p => string.Equals(p.DeviceId, _renamingDeviceId, StringComparison.Ordinal)))
        {
            CloseRenamePanel();
        }
    }

    private void OnRenameClick(object sender, RoutedEventArgs e)
    {
        if (_vm is null || sender is not System.Windows.Controls.Button { Tag: string deviceId })
            return;

        TrustedDeviceItem? item = _vm.TrustedDevices.FirstOrDefault(
            d => string.Equals(d.DeviceId, deviceId, StringComparison.Ordinal));
        if (item is null)
            return;

        _vm.CancelRemove();
        _renamingDeviceId = item.DeviceId;
        RenameTitleText.Text = $"Rename {item.DisplayName}";
        RenameInput.Text = item.Name;
        RenamePanel.Visibility = Visibility.Visible;
        RenameInput.Focus();
        RenameInput.SelectAll();
    }

    private void OnSaveRenameClick(object sender, RoutedEventArgs e)
    {
        if (_vm is null || string.IsNullOrWhiteSpace(_renamingDeviceId))
            return;

        if (_vm.Rename(_renamingDeviceId, RenameInput.Text))
            CloseRenamePanel();
    }

    private void OnCancelRenameClick(object sender, RoutedEventArgs e) => CloseRenamePanel();

    private void CloseRenamePanel()
    {
        _renamingDeviceId = null;
        RenameInput.Text = string.Empty;
        RenamePanel.Visibility = Visibility.Collapsed;
    }

    private void OnRemoveClick(object sender, RoutedEventArgs e)
    {
        if (_vm is null || sender is not System.Windows.Controls.Button { Tag: string deviceId })
            return;

        CloseRenamePanel();
        _vm.RequestRemove(deviceId);
    }

    private void OnConfirmRemoveClick(object sender, RoutedEventArgs e) => _vm?.ConfirmRemove();

    private void OnCancelRemoveClick(object sender, RoutedEventArgs e) => _vm?.CancelRemove();
}
