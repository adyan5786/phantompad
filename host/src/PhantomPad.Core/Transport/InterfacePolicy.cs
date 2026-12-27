namespace PhantomPad.Core.Transport;

/// <summary>
/// Thread-safe, lock-free receive-path policy filtering datagrams by receiving interface index.
/// </summary>
public sealed class InterfacePolicy
{
    private readonly Lock _gate = new();
    private IReadOnlyList<NetworkAdapterInfo> _adapters = [];
    private int[] _allowedIndices = [];
    private string _ipv4InterfaceSignature = string.Empty;
    private bool _allowPublicNetworks;

    public InterfacePolicy(bool allowPublicNetworks = false)
    {
        _allowPublicNetworks = allowPublicNetworks;
    }

    public bool AllowPublicNetworks
    {
        get => Volatile.Read(ref _allowPublicNetworks);
        set
        {
            lock (_gate)
            {
                if (_allowPublicNetworks == value)
                    return;

                _allowPublicNetworks = value;
                RebuildAllowedIndicesLocked();
            }
        }
    }

    public string Ipv4InterfaceSignature => Volatile.Read(ref _ipv4InterfaceSignature);

    public void UpdateAdapters(IReadOnlyList<NetworkAdapterInfo> adapters)
    {
        ArgumentNullException.ThrowIfNull(adapters);

        lock (_gate)
        {
            _adapters = adapters;
            Volatile.Write(ref _ipv4InterfaceSignature, ComputeIpv4InterfaceSignature(adapters));
            RebuildAllowedIndicesLocked();
        }
    }

    /// <summary>
    /// 0-alloc hot-path check called on every received datagram.
    /// </summary>
    public bool IsAllowed(int interfaceIndex)
    {
        if (interfaceIndex <= 0)
            return false;

        int[] allowed = Volatile.Read(ref _allowedIndices);
        for (int i = 0; i < allowed.Length; i++)
        {
            if (allowed[i] == interfaceIndex)
                return true;
        }

        return false;
    }

    public static bool IsAdapterAllowed(NetworkAdapterInfo adapter, bool allowPublicNetworks)
    {
        ArgumentNullException.ThrowIfNull(adapter);

        if (!adapter.IsUp || adapter.InterfaceIndex <= 0)
            return false;

        if (adapter.Type == NetworkAdapterType.Tether)
            return true;

        return adapter.Category switch
        {
            NetworkCategory.Private => true,
            NetworkCategory.DomainAuthenticated => true,
            NetworkCategory.Public => allowPublicNetworks,
            _ => false,
        };
    }

    public static string ComputeIpv4InterfaceSignature(IReadOnlyList<NetworkAdapterInfo> adapters)
    {
        ArgumentNullException.ThrowIfNull(adapters);

        var entries = new List<string>(adapters.Count);
        for (int i = 0; i < adapters.Count; i++)
        {
            NetworkAdapterInfo a = adapters[i];
            if (!a.IsUp || a.InterfaceIndex <= 0 || string.IsNullOrEmpty(a.IPv4Address))
                continue;

            entries.Add($"{a.InterfaceIndex}:{a.IPv4Address}/{a.IPv4Mask}:{a.Type}:{a.Category}");
        }

        if (entries.Count == 0)
            return string.Empty;

        entries.Sort(StringComparer.Ordinal);
        return string.Join('|', entries);
    }

    private void RebuildAllowedIndicesLocked()
    {
        bool allowPublic = _allowPublicNetworks;
        var list = new List<int>(_adapters.Count);
        for (int i = 0; i < _adapters.Count; i++)
        {
            NetworkAdapterInfo adapter = _adapters[i];
            if (IsAdapterAllowed(adapter, allowPublic) && !list.Contains(adapter.InterfaceIndex))
                list.Add(adapter.InterfaceIndex);
        }

        Volatile.Write(ref _allowedIndices, [.. list]);
    }
}
