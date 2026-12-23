using System.Net;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Runtime;

namespace PhantomPad.App.ViewModels;

internal sealed record NetworkAdapterRow(
    string Name,
    string LinkType,
    string AddressAndPort,
    bool IsReady,
    string StatusTag,
    NetworkAdapterStatus Status = NetworkAdapterStatus.Ready);

internal sealed class ConnectViewModel : IDisposable
{
    private readonly StatusViewModel _status;
    private readonly PairViewModel _pair;
    private readonly ITrustedStore _store;
    private readonly IClock _clock;
    private readonly Func<NetworkCheckResult> _runNetworkCheck;
    private readonly Func<ushort> _getPort;
    private readonly Func<bool> _getAllowPublic;
    private readonly Func<bool> _isDriverInstalled;

    private IReadOnlyList<NetworkAdapterRow> _networkRows = [];
    private string _lastConnectedText = "None yet";
    private bool _isDriverMissing;
    private bool _showFirstRunGuide;
    private bool _disposed;

    public ConnectViewModel(
        StatusViewModel status,
        PairViewModel pair,
        ITrustedStore store,
        IClock? clock = null,
        Func<NetworkCheckResult>? runNetworkCheck = null,
        Func<ushort>? getPort = null,
        Func<bool>? getAllowPublic = null,
        Func<bool>? isDriverInstalled = null)
    {
        _status = status ?? throw new ArgumentNullException(nameof(status));
        _pair = pair ?? throw new ArgumentNullException(nameof(pair));
        _store = store ?? throw new ArgumentNullException(nameof(store));
        _clock = clock ?? SystemClock.Instance;
        _runNetworkCheck = runNetworkCheck ?? NetworkInfo.RunNetworkCheck;
        _getPort = getPort ?? (static () => Core.Protocol.ProtocolConstants.DefaultUdpPort);
        _getAllowPublic = getAllowPublic ?? (static () => false);
        _isDriverInstalled = isDriverInstalled ?? (static () => true);

        _status.Changed += OnChildChanged;
        _pair.Changed += OnChildChanged;
        Refresh();
    }

    public event Action? Changed;

    public string StatusLineText => FormatStatusLine();
    public StatusTone StatusTone => ResolveStatusTone();
    public bool IsConnected => _status.State == HostRuntimeState.Connected;
    public bool IsListeningOrConnected =>
        _status.IsPairing || _pair.IsWindowOpen || _status.State is HostRuntimeState.Listening or HostRuntimeState.Connected;
    public string ToggleListeningButtonText => IsListeningOrConnected ? "Pause listening" : "Resume listening";
    public bool ShowDsuStatus =>
        _status.DsuEnabled &&
        (_status.IsDsuStreaming || (_status.State == HostRuntimeState.Connected && _status.IsDsuMotionValid == true));
    public string DsuStatusText => FormatDsuStatus();

    public bool IsPairingOpen => _pair.IsWindowOpen;
    public bool CanStartPairing => !_pair.IsWindowOpen;
    public PairFlowState PairFlowState => _pair.FlowState;
    public bool HasPendingPairRequest => _pair.HasPendingRequest;
    public string PairingDeviceName => _pair.RequestingDeviceName;
    public string PairingCode => _pair.PairingCode;
    public string PairingRemainingText => _pair.RemainingText;
    public string PairingStatusMessage => _pair.StatusMessage;
    public bool ShowPairingFeedback =>
        _pair.IsWindowOpen || _pair.FlowState is PairFlowState.Succeeded or PairFlowState.TimedOut or PairFlowState.Failed or PairFlowState.Declined;

    public IReadOnlyList<NetworkAdapterRow> NetworkRows => _networkRows;
    public string LastConnectedText => _lastConnectedText;
    public bool IsDriverMissing => _isDriverMissing;
    public bool ShowFirstRunGuide => _showFirstRunGuide;

    public void Refresh()
    {
        if (_disposed)
            return;

        NetworkCheckResult check = _runNetworkCheck();
        ushort port = _getPort();
        bool allowPublic = _getAllowPublic();

        var rows = new List<NetworkAdapterRow>(check.Adapters.Count);
        for (int i = 0; i < check.Adapters.Count; i++)
        {
            NetworkAdapterInfo adapter = check.Adapters[i];
            if (!adapter.IsUp || string.IsNullOrWhiteSpace(adapter.IPv4Address) || NetworkInfo.IsVirtualOrTunnelAdapter(adapter))
                continue;

            bool ready = InterfacePolicy.IsAdapterAllowed(adapter, allowPublic);
            NetworkAdapterStatus status = NetworkCheckViewModel.ClassifyAdapterStatus(
                adapter,
                allowPublic,
                check.ConnectedWifiBand,
                check.WifiPowerSave);
            rows.Add(new NetworkAdapterRow(
                Name: adapter.Name,
                LinkType: NetworkCheckViewModel.FormatLinkType(adapter.Type),
                AddressAndPort: $"{adapter.IPv4Address}:{port}",
                IsReady: ready,
                StatusTag: NetworkCheckViewModel.GetStatusLabel(status),
                Status: status));
        }

        _networkRows = rows;
        IReadOnlyList<TrustedDeviceRecord> devices = _store.GetDevices();
        bool hasPairedDevices = HasPairedDevices(devices);
        _isDriverMissing = !_isDriverInstalled();
        _showFirstRunGuide = !hasPairedDevices;
        _lastConnectedText = FormatLastConnected(devices, _clock.UtcNow);
        if (!hasPairedDevices && _pair.FlowState == PairFlowState.Succeeded)
            _pair.Reset();
        Changed?.Invoke();
    }

    public void UpdatePairingRemaining(TimeSpan remaining) => _pair.UpdateRemaining(remaining);

    public void CancelPairing() => _pair.OnCancelled();

    public void Dispose()
    {
        if (_disposed)
            return;
        _disposed = true;
        _status.Changed -= OnChildChanged;
        _pair.Changed -= OnChildChanged;
    }

    private void OnChildChanged()
    {
        if (_disposed)
            return;
        if (_pair.FlowState == PairFlowState.Succeeded || _status.State == HostRuntimeState.Connected)
        {
            IReadOnlyList<TrustedDeviceRecord> devices = _store.GetDevices();
            _showFirstRunGuide = !HasPairedDevices(devices);
            _lastConnectedText = FormatLastConnected(devices, _clock.UtcNow);
        }
        Changed?.Invoke();
    }

    private StatusTone ResolveStatusTone()
    {
        if (_status.State == HostRuntimeState.Connected)
            return StatusTone.Success;

        if (_pair.IsWindowOpen || _status.IsPairing)
            return StatusTone.Success;

        if (_status.State == HostRuntimeState.Error)
        {
            return _isDriverMissing || StatusViewModel.IsNeedsAttentionError(_status.LastError)
                ? StatusTone.Warning
                : StatusTone.Error;
        }

        if (_isDriverMissing)
            return StatusTone.Warning;

        return StatusTone.Neutral;
    }

    private string FormatStatusLine()
    {
        if (_pair.IsWindowOpen || _status.IsPairing)
            return _pair.HasPendingRequest ? "Pairing..." : "Pairing — waiting for phone";

        return _status.State switch
        {
            HostRuntimeState.Connected => FormatConnectedStatus(),
            HostRuntimeState.Listening => "Waiting for a phone",
            HostRuntimeState.Idle => "Paused",
            HostRuntimeState.Error => _status.StateText,
            _ => _status.StateText,
        };
    }

    private string FormatDsuStatus()
    {
        if (!_status.DsuEnabled)
            return "DSU: off";

        if (_status.State == HostRuntimeState.Connected && _status.IsDsuMotionValid == false)
            return "DSU: the phone is not sending motion. On your phone open Settings, Motion and choose Emulators (DSU).";

        return _status.IsDsuStreaming
            ? "DSU: streaming"
            : "DSU: waiting for an emulator";
    }

    private string FormatConnectedStatus()
    {
        string phone = _status.ConnectedDeviceText;
        string link = ResolveConnectedLinkType();
        string delay = _status.DelayMs is double ms ? $"{ms:F1} ms delay" : "-";
        return $"Connected: {phone}, {link}, {delay}";
    }

    private string ResolveConnectedLinkType()
    {
        string? endpoint = _status.ConnectedEndPoint;
        if (!string.IsNullOrWhiteSpace(endpoint) && IPEndPoint.TryParse(endpoint, out IPEndPoint? remote))
        {
            string remoteIp = remote.Address.ToString();
            string? prefix = GetSubnetPrefix(remoteIp);
            if (prefix is not null)
            {
                for (int i = 0; i < _networkRows.Count; i++)
                {
                    if (_networkRows[i].AddressAndPort.StartsWith(prefix, StringComparison.Ordinal))
                        return _networkRows[i].LinkType;
                }
            }
        }

        return _networkRows.Count == 1 ? _networkRows[0].LinkType : "Local network";
    }

    private static string? GetSubnetPrefix(string ip)
    {
        int lastDot = ip.LastIndexOf('.');
        return lastDot > 0 ? ip[..(lastDot + 1)] : null;
    }

    private static bool HasPairedDevices(IReadOnlyList<TrustedDeviceRecord> devices)
    {
        for (int i = 0; i < devices.Count; i++)
        {
            if (!devices[i].Revoked)
                return true;
        }
        return false;
    }

    private static string FormatLastConnected(IReadOnlyList<TrustedDeviceRecord> devices, DateTimeOffset now)
    {
        TrustedDeviceRecord? latest = null;
        for (int i = 0; i < devices.Count; i++)
        {
            TrustedDeviceRecord d = devices[i];
            if (d.Revoked)
                continue;
            if (latest is null || d.LastSeen > latest.LastSeen)
                latest = d;
        }

        if (latest is null)
            return "None yet";

        TimeSpan age = now - latest.LastSeen;
        if (age < TimeSpan.FromMinutes(1))
            return $"{latest.Name} (just now)";
        if (age < TimeSpan.FromHours(1))
            return $"{latest.Name} ({(int)age.TotalMinutes} min ago)";
        if (age < TimeSpan.FromDays(1))
            return $"{latest.Name} ({(int)age.TotalHours} hr ago)";
        return $"{latest.Name} ({latest.LastSeen.LocalDateTime:yyyy-MM-dd})";
    }
}
