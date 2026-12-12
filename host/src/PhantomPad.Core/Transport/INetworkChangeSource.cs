using System.Net.NetworkInformation;

namespace PhantomPad.Core.Transport;

public interface INetworkChangeSource : IDisposable
{
    event EventHandler? NetworkChanged;
}

public sealed class SystemNetworkChangeSource : INetworkChangeSource
{
    private int _disposed;

    public SystemNetworkChangeSource()
    {
        NetworkChange.NetworkAddressChanged += OnNetworkChanged;
        NetworkChange.NetworkAvailabilityChanged += OnNetworkChanged;
    }

    public event EventHandler? NetworkChanged;

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0)
            return;

        NetworkChange.NetworkAddressChanged -= OnNetworkChanged;
        NetworkChange.NetworkAvailabilityChanged -= OnNetworkChanged;
    }

    private void OnNetworkChanged(object? sender, EventArgs e)
    {
        if (Volatile.Read(ref _disposed) == 0)
            NetworkChanged?.Invoke(this, e);
    }
}
