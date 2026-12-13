using PhantomPad.Core.Trust;

namespace PhantomPad.App.ViewModels;

internal sealed record TrustedDeviceItem(
    string DeviceId,
    string Name,
    bool Revoked,
    DateTimeOffset LastSeen)
{
    public string DisplayName => string.IsNullOrWhiteSpace(Name) ? "(unnamed)" : Name;
    public string StatusText => Revoked ? "Revoked" : "Trusted";
}

internal sealed class DevicesViewModel
{
    private readonly ITrustedStore _store;
    private IReadOnlyList<TrustedDeviceItem> _devices = [];

    public DevicesViewModel(ITrustedStore store)
    {
        ArgumentNullException.ThrowIfNull(store);
        _store = store;
        Refresh();
    }

    public event Action? Changed;

    public IReadOnlyList<TrustedDeviceItem> Devices => _devices;

    public void Refresh()
    {
        _devices = _store.GetDevices()
            .OrderByDescending(static d => d.LastSeen)
            .ThenBy(static d => d.Name, StringComparer.OrdinalIgnoreCase)
            .Select(static d => new TrustedDeviceItem(d.DeviceId, d.Name, d.Revoked, d.LastSeen))
            .ToArray();

        Changed?.Invoke();
    }

    public bool Revoke(string deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
            return false;

        if (!_store.RevokeDevice(deviceId))
            return false;

        Refresh();
        return true;
    }

    public bool Rename(string deviceId, string newName)
    {
        if (string.IsNullOrWhiteSpace(deviceId) || string.IsNullOrWhiteSpace(newName))
            return false;

        if (!_store.TryGetDevice(deviceId, out TrustedDeviceRecord? existing) || existing is null)
            return false;

        var updated = new TrustedDeviceRecord(
            existing.DeviceId,
            newName.Trim(),
            existing.PublicKey,
            existing.CreatedAt,
            existing.LastSeen,
            existing.Revoked);

        _store.SaveDevice(updated);
        Refresh();
        return true;
    }
}
