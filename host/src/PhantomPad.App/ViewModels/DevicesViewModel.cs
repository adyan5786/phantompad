using PhantomPad.Core.Time;
using PhantomPad.Core.Trust;

namespace PhantomPad.App.ViewModels;

internal sealed record TrustedDeviceItem(
    string DeviceId,
    string Name,
    bool Revoked,
    DateTimeOffset LastSeen,
    string LastSeenText = "",
    string LinkText = "")
{
    public string DisplayName => string.IsNullOrWhiteSpace(Name) ? "(unnamed)" : Name;
    public string StatusText => Revoked ? "Revoked" : "Trusted";
}

internal sealed class DevicesViewModel
{
    private readonly ITrustedStore _store;
    private readonly IClock _clock;
    private readonly Func<string, string>? _resolveLink;
    private IReadOnlyList<TrustedDeviceItem> _devices = [];
    private IReadOnlyList<TrustedDeviceItem> _trustedDevices = [];
    private string? _pendingRemoveDeviceId;
    private string _pendingRemoveDeviceName = string.Empty;

    public DevicesViewModel(
        ITrustedStore store,
        IClock? clock = null,
        Func<string, string>? resolveLink = null)
    {
        ArgumentNullException.ThrowIfNull(store);
        _store = store;
        _clock = clock ?? SystemClock.Instance;
        _resolveLink = resolveLink;
        Refresh();
    }

    public event Action? Changed;

    public IReadOnlyList<TrustedDeviceItem> Devices => _devices;
    public IReadOnlyList<TrustedDeviceItem> TrustedDevices => _trustedDevices;

    public string? PendingRemoveDeviceId => _pendingRemoveDeviceId;
    public string PendingRemoveDeviceName => _pendingRemoveDeviceName;
    public bool HasPendingRemove => !string.IsNullOrEmpty(_pendingRemoveDeviceId);
    public string PendingRemoveConfirmationText => HasPendingRemove
        ? $"Remove {_pendingRemoveDeviceName}? This phone must pair again before it can reconnect."
        : string.Empty;

    public void Refresh()
    {
        DateTimeOffset now = _clock.UtcNow;
        TrustedDeviceItem[] all = _store.GetDevices()
            .OrderByDescending(static d => d.LastSeen)
            .ThenBy(static d => d.Name, StringComparer.OrdinalIgnoreCase)
            .Select(d =>
            {
                string link = _resolveLink?.Invoke(d.DeviceId) ?? "Paired";
                if (string.IsNullOrWhiteSpace(link))
                    link = "Paired";
                return new TrustedDeviceItem(
                    d.DeviceId,
                    d.Name,
                    d.Revoked,
                    d.LastSeen,
                    FormatLastSeen(d.LastSeen, now),
                    link);
            })
            .ToArray();

        _devices = all;
        _trustedDevices = all.Where(static d => !d.Revoked).ToArray();

        if (_pendingRemoveDeviceId is not null &&
            !_trustedDevices.Any(d => string.Equals(d.DeviceId, _pendingRemoveDeviceId, StringComparison.Ordinal)))
        {
            _pendingRemoveDeviceId = null;
            _pendingRemoveDeviceName = string.Empty;
        }

        Changed?.Invoke();
    }

    public bool RequestRemove(string deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
            return false;

        TrustedDeviceItem? item = _trustedDevices.FirstOrDefault(
            d => string.Equals(d.DeviceId, deviceId, StringComparison.Ordinal));
        if (item is null)
            return false;

        _pendingRemoveDeviceId = item.DeviceId;
        _pendingRemoveDeviceName = item.DisplayName;
        Changed?.Invoke();
        return true;
    }

    public void CancelRemove()
    {
        if (!HasPendingRemove)
            return;

        _pendingRemoveDeviceId = null;
        _pendingRemoveDeviceName = string.Empty;
        Changed?.Invoke();
    }

    public bool ConfirmRemove()
    {
        if (string.IsNullOrWhiteSpace(_pendingRemoveDeviceId))
            return false;

        string targetId = _pendingRemoveDeviceId;
        _pendingRemoveDeviceId = null;
        _pendingRemoveDeviceName = string.Empty;
        return Revoke(targetId);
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

    public static string ResolveLinkByDeviceId(string deviceId, string? connectedDeviceId) =>
        !string.IsNullOrEmpty(connectedDeviceId) &&
        string.Equals(deviceId, connectedDeviceId, StringComparison.Ordinal)
            ? "Connected"
            : "Paired";

    private static string FormatLastSeen(DateTimeOffset lastSeen, DateTimeOffset now)
    {
        TimeSpan age = now - lastSeen;
        if (age < TimeSpan.FromMinutes(1))
            return "Just now";
        if (age < TimeSpan.FromHours(1))
            return $"{(int)age.TotalMinutes} min ago";
        if (age < TimeSpan.FromDays(1))
            return $"{(int)age.TotalHours} hr ago";
        return lastSeen.LocalDateTime.ToString("yyyy-MM-dd");
    }
}
