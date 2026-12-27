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
    private readonly Lock _rebindGate = new();
    private readonly Lock _gate = new();
    private readonly DatagramReceiveHandler _cachedReceiveHandler;

    private ITransport? _currentTransport;
    private CancellationTokenSource? _currentRunCts;
    private TaskCompletionSource _stateChangedTcs = CreateSignal();
    private IDisposable? _debounceTimer;
    private IDisposable? _backoffTimer;
    private long _debounceGeneration;
    private long _backoffGeneration;
    private string? _boundSignature;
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

        string? initialSignature = TryRefreshPolicy("initial bind");

        ITransport initial = _transportFactory(_bindEndPoint, _interfacePolicy);
        _currentTransport = initial;
        _currentRunCts = new CancellationTokenSource();
        _lastBoundEndPoint = initial.LocalEndPoint;
        _boundSignature = initialSignature;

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
            _debounceGeneration++;
            _backoffGeneration++;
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
            long gen = ++_debounceGeneration;
            _debounceTimer = _clock.Schedule(DebounceDelay, () => OnDebounceElapsed(gen));
        }
    }

    private void OnDebounceElapsed(long gen)
    {
        ITransport? oldTransport;
        CancellationTokenSource? oldCts;
        string? refreshedSignature;

        lock (_rebindGate)
        {
            lock (_gate)
            {
                if (_disposed || gen != _debounceGeneration)
                    return;

                _debounceTimer = null;
                _backoffGeneration++;
                _backoffTimer?.Dispose();
                _backoffTimer = null;
                Volatile.Write(ref _backoffIndex, 0);
            }

            refreshedSignature = TryRefreshPolicy("network change");

            lock (_gate)
            {
                if (_disposed || gen != _debounceGeneration)
                    return;

                if (_interfacePolicy is not null &&
                    _currentTransport is not null &&
                    _boundSignature is not null &&
                    string.Equals(_boundSignature, refreshedSignature, StringComparison.Ordinal))
                {
                    return;
                }

                oldTransport = _currentTransport;
                Volatile.Write(ref _currentTransport, null);
                oldCts = _currentRunCts;
                _currentRunCts = null;
                SignalStateChangedLocked();
            }

            RebindAfterClose(oldTransport, oldCts, "network change", resetBackoffOnSuccess: true, refreshedSignature);
        }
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

    private void OnBackoffElapsed(string reason, long gen)
    {
        ITransport? oldTransport;
        CancellationTokenSource? oldCts;
        string? refreshedSignature;

        lock (_rebindGate)
        {
            lock (_gate)
            {
                if (_disposed || gen != _backoffGeneration)
                    return;

                _backoffTimer = null;
            }

            refreshedSignature = TryRefreshPolicy(reason);

            lock (_gate)
            {
                if (_disposed || gen != _backoffGeneration)
                    return;

                oldTransport = _currentTransport;
                Volatile.Write(ref _currentTransport, null);
                oldCts = _currentRunCts;
                _currentRunCts = null;
                SignalStateChangedLocked();
            }

            RebindAfterClose(oldTransport, oldCts, reason, resetBackoffOnSuccess: false, refreshedSignature);
        }
    }

    private void RebindAfterClose(
        ITransport? oldTransport,
        CancellationTokenSource? oldCts,
        string reason,
        bool resetBackoffOnSuccess,
        string? attemptedSignature)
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
        ITransport? replacedTransport = null;
        CancellationTokenSource? replacedCts = null;
        EndPoint? boundEndPoint = null;
        lock (_gate)
        {
            if (_disposed)
            {
                disposeNew = true;
            }
            else
            {
                replacedTransport = _currentTransport;
                replacedCts = _currentRunCts;
                Volatile.Write(ref _currentTransport, newTransport);
                _currentRunCts = new CancellationTokenSource();
                _lastBoundEndPoint = newTransport.LocalEndPoint;
                boundEndPoint = _lastBoundEndPoint;
                _boundSignature = attemptedSignature;

                if (resetBackoffOnSuccess)
                    Volatile.Write(ref _backoffIndex, 0);

                SignalStateChangedLocked();
            }
        }

        if (replacedTransport is not null || replacedCts is not null)
            DisposeTransport(replacedTransport, replacedCts);

        if (disposeNew)
        {
            newTransport.Dispose();
            return;
        }

        _log?.Invoke($"UdpTransport rebound ({reason}) on {boundEndPoint}");
    }

    private string? TryRefreshPolicy(string context)
    {
        if (_interfacePolicy is null)
            return null;

        if (_refreshPolicy is not null)
        {
            try
            {
                _refreshPolicy(_interfacePolicy);
            }
            catch (Exception ex)
            {
                _log?.Invoke($"InterfacePolicy refresh failed ({context}): {ex.Message}");
            }
        }

        return _interfacePolicy.Ipv4InterfaceSignature;
    }

    private void ScheduleBackoffLocked(string reason)
    {
        int idx = Volatile.Read(ref _backoffIndex);
        TimeSpan delay = BackoffDelays[Math.Min(idx, BackoffDelays.Length - 1)];
        if (idx < BackoffDelays.Length - 1)
            Volatile.Write(ref _backoffIndex, idx + 1);

        _backoffTimer?.Dispose();
        long gen = ++_backoffGeneration;
        _backoffTimer = _clock.Schedule(delay, () => OnBackoffElapsed(reason, gen));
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
