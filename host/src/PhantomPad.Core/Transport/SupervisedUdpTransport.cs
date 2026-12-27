using System.Net;
using System.Net.Sockets;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Time;

namespace PhantomPad.Core.Transport;

public sealed class SupervisedUdpTransport : ITransport
{
    internal static readonly TimeSpan DebounceDelay = TimeSpan.FromMilliseconds(500);
    internal static readonly TimeSpan[] BackoffDelays =
    [
        TimeSpan.FromMilliseconds(250),
        TimeSpan.FromMilliseconds(500),
        TimeSpan.FromSeconds(1),
        TimeSpan.FromSeconds(2),
        TimeSpan.FromSeconds(5),
    ];

    private readonly IPEndPoint _bindEndPoint;
    private readonly InterfacePolicy? _interfacePolicy;
    private readonly Action<InterfacePolicy>? _refreshPolicy;
    private readonly INetworkChangeSource _networkChangeSource;
    private readonly bool _ownsNetworkChangeSource;
    private readonly IClock _clock;
    private readonly Func<IPEndPoint, InterfacePolicy?, ITransport> _transportFactory;
    private readonly Action<string>? _log;
    private readonly Lock _gate = new();
    private readonly DatagramReceiveHandler _cachedReceiveHandler;

    private ITransport? _currentTransport;
    private CancellationTokenSource? _currentRunCts;
    private TaskCompletionSource _stateChangedTcs = CreateSignal();
    private IDisposable? _debounceTimer;
    private IDisposable? _backoffTimer;
    private DatagramReceiveHandler? _activeOnReceive;
    private EndPoint _lastBoundEndPoint;
    private int _backoffIndex;
    private int _running;
    private bool _disposed;

    public SupervisedUdpTransport(
        int port = ProtocolConstants.DefaultUdpPort,
        InterfacePolicy? interfacePolicy = null,
        Action<InterfacePolicy>? refreshPolicy = null,
        INetworkChangeSource? networkChangeSource = null,
        IClock? clock = null,
        Func<IPEndPoint, InterfacePolicy?, ITransport>? transportFactory = null,
        Action<string>? log = null)
        : this(new IPEndPoint(IPAddress.Any, port), interfacePolicy, refreshPolicy, networkChangeSource, clock, transportFactory, log)
    {
    }

    public SupervisedUdpTransport(
        IPEndPoint bindEndPoint,
        InterfacePolicy? interfacePolicy = null,
        Action<InterfacePolicy>? refreshPolicy = null,
        INetworkChangeSource? networkChangeSource = null,
        IClock? clock = null,
        Func<IPEndPoint, InterfacePolicy?, ITransport>? transportFactory = null,
        Action<string>? log = null)
    {
        ArgumentNullException.ThrowIfNull(bindEndPoint);

        _bindEndPoint = bindEndPoint;
        _interfacePolicy = interfacePolicy;
        _refreshPolicy = refreshPolicy;
        _ownsNetworkChangeSource = networkChangeSource is null;
        _networkChangeSource = networkChangeSource ?? new SystemNetworkChangeSource();
        _clock = clock ?? SystemClock.Instance;
        _transportFactory = transportFactory ?? (static (ep, policy) => new UdpTransport(ep, policy));
        _log = log;
        _cachedReceiveHandler = OnReceiveCallback;

        if (_interfacePolicy is not null && _refreshPolicy is not null)
            _refreshPolicy(_interfacePolicy);

        ITransport initial = _transportFactory(_bindEndPoint, _interfacePolicy);
        _currentTransport = initial;
        _currentRunCts = new CancellationTokenSource();
        _lastBoundEndPoint = initial.LocalEndPoint;

        _networkChangeSource.NetworkChanged += OnNetworkChanged;
    }

    public EndPoint LocalEndPoint
    {
        get
        {
            ITransport? current = Volatile.Read(ref _currentTransport);
            return current?.LocalEndPoint ?? _lastBoundEndPoint;
        }
    }

    public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
    {
        ArgumentNullException.ThrowIfNull(remoteEndPoint);
        ObjectDisposedException.ThrowIf(Volatile.Read(ref _disposed), this);

        ITransport? transport = Volatile.Read(ref _currentTransport);
        return transport?.Send(frame, remoteEndPoint) ?? 0;
    }

    public async Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(onReceive);
        ObjectDisposedException.ThrowIf(Volatile.Read(ref _disposed), this);

        if (Interlocked.CompareExchange(ref _running, 1, 0) != 0)
            throw new InvalidOperationException("Receive loop is already running.");

        _activeOnReceive = onReceive;
        try
        {
            while (!cancellationToken.IsCancellationRequested && !Volatile.Read(ref _disposed))
            {
                ITransport? transport;
                CancellationTokenSource? runCts;
                Task waitTask;

                lock (_gate)
                {
                    if (_disposed)
                        break;

                    transport = _currentTransport;
                    runCts = _currentRunCts;
                    waitTask = _stateChangedTcs.Task;
                }

                if (transport is null || runCts is null)
                {
                    try
                    {
                        await waitTask.WaitAsync(cancellationToken).ConfigureAwait(false);
                    }
                    catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested || Volatile.Read(ref _disposed))
                    {
                        break;
                    }

                    continue;
                }

                using var linkedCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, runCts.Token);
                try
                {
                    await transport.RunAsync(_cachedReceiveHandler, linkedCts.Token).ConfigureAwait(false);
                }
                catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested || Volatile.Read(ref _disposed))
                {
                    break;
                }
                catch (OperationCanceledException) when (runCts.IsCancellationRequested)
                {
                    continue;
                }
                catch (ObjectDisposedException) when (runCts.IsCancellationRequested || Volatile.Read(ref _disposed))
                {
                    continue;
                }
                catch (SocketException ex) when (IsPersistentSocketError(ex.SocketErrorCode))
                {
                    HandlePersistentSocketError(transport, ex.SocketErrorCode);
                }
            }
        }
        finally
        {
            _activeOnReceive = null;
            Volatile.Write(ref _running, 0);
        }
    }

    public void Dispose()
    {
        ITransport? oldTransport;
        CancellationTokenSource? oldCts;

        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            _debounceTimer?.Dispose();
            _debounceTimer = null;
            _backoffTimer?.Dispose();
            _backoffTimer = null;

            oldTransport = _currentTransport;
            Volatile.Write(ref _currentTransport, null);
            oldCts = _currentRunCts;
            _currentRunCts = null;
            SignalStateChangedLocked();
        }

        _networkChangeSource.NetworkChanged -= OnNetworkChanged;
        if (_ownsNetworkChangeSource)
            _networkChangeSource.Dispose();

        DisposeTransport(oldTransport, oldCts);
    }

    private void OnReceiveCallback(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint, int interfaceIndex)
    {
        if (Volatile.Read(ref _backoffIndex) != 0)
            Volatile.Write(ref _backoffIndex, 0);

        _activeOnReceive?.Invoke(frame, remoteEndPoint, interfaceIndex);
    }

    private void OnNetworkChanged(object? sender, EventArgs e)
    {
        lock (_gate)
        {
            if (_disposed)
                return;

            _debounceTimer?.Dispose();
            _debounceTimer = _clock.Schedule(DebounceDelay, OnDebounceElapsed);
        }
    }

    private void OnDebounceElapsed()
    {
        ITransport? oldTransport;
        CancellationTokenSource? oldCts;

        lock (_gate)
        {
            if (_disposed)
                return;

            _debounceTimer = null;
            _backoffTimer?.Dispose();
            _backoffTimer = null;
            Volatile.Write(ref _backoffIndex, 0);

            if (_interfacePolicy is not null && _refreshPolicy is not null)
            {
                string previousSignature = _interfacePolicy.Ipv4InterfaceSignature;
                _refreshPolicy(_interfacePolicy);
                if (_currentTransport is not null &&
                    string.Equals(previousSignature, _interfacePolicy.Ipv4InterfaceSignature, StringComparison.Ordinal))
                {
                    return;
                }
            }

            oldTransport = _currentTransport;
            Volatile.Write(ref _currentTransport, null);
            oldCts = _currentRunCts;
            _currentRunCts = null;
            SignalStateChangedLocked();
        }

        RebindAfterClose(oldTransport, oldCts, "network change", resetBackoffOnSuccess: true);
    }

    private void HandlePersistentSocketError(ITransport failedTransport, SocketError errorCode)
    {
        ITransport? oldTransport = null;
        CancellationTokenSource? oldCts = null;

        lock (_gate)
        {
            if (_disposed || !ReferenceEquals(_currentTransport, failedTransport))
                return;

            oldTransport = _currentTransport;
            Volatile.Write(ref _currentTransport, null);
            oldCts = _currentRunCts;
            _currentRunCts = null;

            if (_backoffTimer is null)
                ScheduleBackoffLocked($"socket error {errorCode}");

            SignalStateChangedLocked();
        }

        DisposeTransport(oldTransport, oldCts);
    }

    private void OnBackoffElapsed(string reason)
    {
        ITransport? oldTransport;
        CancellationTokenSource? oldCts;

        lock (_gate)
        {
            if (_disposed)
                return;

            _backoffTimer = null;
            if (_interfacePolicy is not null && _refreshPolicy is not null)
                _refreshPolicy(_interfacePolicy);

            oldTransport = _currentTransport;
            Volatile.Write(ref _currentTransport, null);
            oldCts = _currentRunCts;
            _currentRunCts = null;
            SignalStateChangedLocked();
        }

        RebindAfterClose(oldTransport, oldCts, reason, resetBackoffOnSuccess: false);
    }

    private void RebindAfterClose(
        ITransport? oldTransport,
        CancellationTokenSource? oldCts,
        string reason,
        bool resetBackoffOnSuccess)
    {
        DisposeTransport(oldTransport, oldCts);

        if (Volatile.Read(ref _disposed))
            return;

        ITransport newTransport;
        try
        {
            newTransport = _transportFactory(_bindEndPoint, _interfacePolicy);
        }
        catch (Exception ex) when (ex is SocketException or InvalidOperationException)
        {
            bool shouldLog = false;
            lock (_gate)
            {
                if (!_disposed)
                {
                    shouldLog = true;
                    ScheduleBackoffLocked(reason);
                    SignalStateChangedLocked();
                }
            }

            if (shouldLog)
                _log?.Invoke($"UdpTransport rebind failed ({reason}): {ex.Message}");
            return;
        }

        bool disposeNew = false;
        EndPoint? boundEndPoint = null;
        lock (_gate)
        {
            if (_disposed)
            {
                disposeNew = true;
            }
            else
            {
                Volatile.Write(ref _currentTransport, newTransport);
                _currentRunCts = new CancellationTokenSource();
                _lastBoundEndPoint = newTransport.LocalEndPoint;
                boundEndPoint = _lastBoundEndPoint;

                if (resetBackoffOnSuccess)
                    Volatile.Write(ref _backoffIndex, 0);

                SignalStateChangedLocked();
            }
        }

        if (disposeNew)
        {
            newTransport.Dispose();
            return;
        }

        _log?.Invoke($"UdpTransport rebound ({reason}) on {boundEndPoint}");
    }

    private void ScheduleBackoffLocked(string reason)
    {
        int idx = Volatile.Read(ref _backoffIndex);
        TimeSpan delay = BackoffDelays[Math.Min(idx, BackoffDelays.Length - 1)];
        if (idx < BackoffDelays.Length - 1)
            Volatile.Write(ref _backoffIndex, idx + 1);

        _backoffTimer?.Dispose();
        _backoffTimer = _clock.Schedule(delay, () => OnBackoffElapsed(reason));
    }

    private void SignalStateChangedLocked()
    {
        _stateChangedTcs.TrySetResult();
        _stateChangedTcs = CreateSignal();
    }

    private static TaskCompletionSource CreateSignal() =>
        new(TaskCreationOptions.RunContinuationsAsynchronously);

    private static void DisposeTransport(ITransport? transport, CancellationTokenSource? cts)
    {
        if (cts is not null)
        {
            try
            {
                cts.Cancel();
            }
            catch (ObjectDisposedException)
            {
            }

            cts.Dispose();
        }

        transport?.Dispose();
    }

    private static bool IsPersistentSocketError(SocketError error) => error is
        SocketError.NetworkDown or
        SocketError.NetworkReset or
        SocketError.NetworkUnreachable or
        SocketError.HostUnreachable or
        SocketError.Shutdown or
        SocketError.NotConnected or
        SocketError.ConnectionAborted;
}
