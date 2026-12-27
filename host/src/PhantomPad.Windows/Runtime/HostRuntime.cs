using System.Net;
using System.Reflection;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.PcInput;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Logging;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Pad;
using PhantomPad.Windows.PcInput;
using PhantomPad.Windows.Trust;

namespace PhantomPad.Windows.Runtime;

public enum HostRuntimeState
{
    Idle = 0,
    Listening = 1,
    Connected = 2,
    Error = 3,
}

public sealed record HostRuntimeOptions
{
    public ushort Port { get; init; } = ProtocolConstants.DefaultUdpPort;
    public string? HostName { get; init; }
    public bool AllowPublic { get; init; }
    public bool DiscoveryArmed { get; init; } = true;
    public bool EnableStatsCsv { get; init; } = true;
    public string? StatsDirectory { get; init; }
    public TimeSpan? SuspendGrace { get; init; }
    public TimeSpan? IdleGrace { get; init; }
    public TimeSpan? LinkLostGrace { get; init; }
    public int? TapHoldMs { get; init; }
    public bool DsuEnabled { get; init; }
    public ushort DsuPort { get; init; } = DsuConstants.DefaultPort;
    public bool PcInputEnabled { get; init; }
    public VirtualControllerType ControllerType { get; init; } = VirtualControllerType.Xbox360;
    public Action<string>? Log { get; init; }
}

public sealed class PairingSessionHandle : IDisposable
{
    private readonly ITransport _transport;
    private readonly CancellationTokenSource _cts;
    private readonly Task _rxTask;
    private readonly Action _onDisposed;
    private int _disposed;

    internal PairingSessionHandle(
        ITransport transport,
        PairingWindow window,
        PairingHost host,
        ITrustedStore store,
        CancellationTokenSource cts,
        Task rxTask,
        Action onDisposed)
    {
        _transport = transport;
        Window = window;
        Host = host;
        Store = store;
        _cts = cts;
        _rxTask = rxTask;
        _onDisposed = onDisposed;
    }

    public PairingWindow Window { get; }
    public PairingHost Host { get; }
    public ITrustedStore Store { get; }
    public EndPoint LocalEndPoint => _transport.LocalEndPoint;
    public Task ReceiveTask => _rxTask;

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0)
            return;

        try { _cts.Cancel(); } catch (ObjectDisposedException) { }
        try { _rxTask.Wait(TimeSpan.FromSeconds(2)); } catch { }
        Window.Dispose();
        Host.Dispose();
        if (_transport is IDisposable disposableTransport)
            disposableTransport.Dispose();
        _cts.Dispose();
        _onDisposed();
    }
}

public sealed class HostRuntime : IDisposable
{
    private readonly ITrustedStore _store;
    private readonly IClock _clock;
    private readonly IVirtualPadBackend _padBackend;
    private readonly IPcInputSink _pcInputSink;
    private readonly Func<IPEndPoint, InterfacePolicy, Action<string>?, ITransport> _transportFactory;
    private readonly Func<IPEndPoint, ITransport> _dsuTransportFactory;
    private readonly RollingFileLogger? _fileLogger;
    private readonly string _hostVersion;
    private readonly int _processId;
    private readonly LiveTelemetryBuffer _telemetry = new();
    private readonly Lock _lifecycleLock = new();
    private readonly Lock _gate = new();

    private HostRuntimeState _state = HostRuntimeState.Idle;
    private VirtualControllerType _controllerType = VirtualControllerType.Xbox360;
    private string? _connectedDeviceName;
    private string? _connectedDeviceId;
    private uint _connectedSessionId;
    private string? _lastError;
    private bool _startMarkerWritten;
    private int _switchingController;

    private CancellationTokenSource? _listenCts;
    private CancellationTokenSource? _dsuCts;
    private Task? _rxTask;
    private ITransport? _transport;
    private ITransport? _dsuTransport;
    private DsuServer? _dsuServer;
    private Task? _dsuRxTask;
    private bool _dsuEnabledPref;
    private ushort _dsuPortPref = DsuConstants.DefaultPort;
    private ManagedVirtualPad? _pad;
    private CompositeMotionSink? _motionSink;
    private SecureLinkHost? _secureHost;
    private RollingStatsCsvLogger? _csvLogger;

    private CancellationTokenSource? _statsCts;
    private Task? _statsTask;
    private PairingSessionHandle? _activePairing;
    private bool _disposed;

    public HostRuntime(
        ITrustedStore? store = null,
        IClock? clock = null,
        Func<IVirtualPad>? padFactory = null,
        Func<IPEndPoint, InterfacePolicy, Action<string>?, ITransport>? transportFactory = null,
        Func<IPEndPoint, ITransport>? dsuTransportFactory = null,
        RollingFileLogger? fileLogger = null,
        IVirtualPadBackend? padBackend = null,
        IPcInputSink? pcInputSink = null)
    {
        _store = store ?? new WindowsTrustedStore();
        _clock = clock ?? SystemClock.Instance;
        _padBackend = padBackend ?? (padFactory is not null ? new FactoryPadBackend(padFactory) : new ViGemPadBackend());
        _pcInputSink = pcInputSink ?? new WindowsPcInputSink();
        _transportFactory = transportFactory ?? CreateDefaultTransport;
        _dsuTransportFactory = dsuTransportFactory ?? CreateLoopbackDsuTransport;
        _fileLogger = fileLogger;
        _hostVersion = GetHostVersion();
        _processId = Environment.ProcessId;
    }

    public static string GetHostVersion()
    {
        Assembly asm = Assembly.GetEntryAssembly() ?? typeof(HostRuntime).Assembly;
        string? infoVer = asm.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
        if (!string.IsNullOrWhiteSpace(infoVer))
        {
            int plusIdx = infoVer.IndexOf('+');
            return plusIdx >= 0 ? infoVer[..plusIdx] : infoVer;
        }

        return asm.GetName().Version?.ToString() ?? "unknown";
    }

    public event Action<HostRuntimeState>? StateChanged;
    public event Action<string>? DeviceConnected;
    public event Action? DeviceDisconnected;
    public event Action<string>? VersionMismatch;
    public event Action<HostStatsSample>? StatsSampled;
    public event Action<string>? ErrorOccurred;
    public event Action<bool>? DsuStreamingChanged;
    public event Action<bool?>? DsuMotionValidChanged;

    public ITrustedStore Store => _store;

    public HostRuntimeState State
    {
        get { lock (_gate) return _state; }
    }

    public string? ConnectedDeviceName
    {
        get { lock (_gate) return _connectedDeviceName; }
    }

    public string? ConnectedDeviceId
    {
        get { lock (_gate) return _connectedDeviceId; }
    }

    public string? LastError
    {
        get { lock (_gate) return _lastError; }
    }

    public EndPoint? LocalEndPoint
    {
        get
        {
            lock (_gate)
                return _transport?.LocalEndPoint ?? _activePairing?.LocalEndPoint;
        }
    }

    public EndPoint? ConnectedEndPoint
    {
        get
        {
            lock (_gate)
                return _secureHost?.ActiveEndPoint;
        }
    }

    public EndPoint? DsuLocalEndPoint
    {
        get
        {
            lock (_gate)
                return _dsuServer?.LocalEndPoint;
        }
    }

    public bool IsDsuActive
    {
        get
        {
            lock (_gate)
                return _dsuServer is not null;
        }
    }

    public bool IsDsuStreaming
    {
        get
        {
            lock (_gate)
                return _dsuServer?.IsStreaming ?? false;
        }
    }

    public bool? IsDsuMotionValid
    {
        get
        {
            lock (_gate)
                return _dsuServer?.IsMotionValid;
        }
    }

    public VirtualControllerType ControllerType
    {
        get
        {
            lock (_gate)
                return _controllerType;
        }
    }

    public LiveTelemetrySnapshot GetLiveTelemetry() => _telemetry.Read();

    public bool TrySendTestRumble(ushort durationMs = 200)
    {
        SecureLinkHost? host;
        lock (_gate)
            host = _secureHost;

        return host is not null && host.TrySendRumblePulse(200, 128, durationMs);
    }

    public bool PcInputEnabled
    {
        get
        {
            SecureLinkHost? host;
            lock (_gate)
                host = _secureHost;

            return host?.PcInputEnabled ?? false;
        }
    }

    public void SetPcInputEnabled(bool enabled)
    {
        SecureLinkHost? host;
        lock (_gate)
            host = _secureHost;

        host?.SetPcInputEnabled(enabled);
    }

    public bool TrySetControllerType(VirtualControllerType controllerType)
    {
        lock (_lifecycleLock)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);

            SecureLinkHost? host;
            ManagedVirtualPad? managedPad;
            VirtualControllerType currentType;

            lock (_gate)
            {
                currentType = _controllerType;
                host = _secureHost;
                managedPad = _pad;
            }

            if (host is null || managedPad is null)
            {
                lock (_gate)
                    _controllerType = controllerType;
                return true;
            }

            if (currentType == controllerType)
                return true;

            PadResult<IVirtualPad> created = _padBackend.CreatePad(controllerType);
            if (!created.IsSuccess || created.Value is null)
            {
                string msg = $"Failed to create {controllerType} virtual controller: {created.Error}.";
                lock (_gate)
                    _lastError = msg;
                ErrorOccurred?.Invoke(msg);
                return false;
            }

            IVirtualPad newPad = created.Value;
            string? activeDeviceId = host.PadLifecycle.ActiveDeviceId;
            bool wasPlugged = host.PadLifecycle.IsPlugged;

            Interlocked.Exchange(ref _switchingController, 1);
            IVirtualPad? oldPad = null;
            try
            {
                if (activeDeviceId is not null || wasPlugged)
                    host.PadLifecycle.OnSessionEnded(SessionEndReason.User);

                try
                {
                    oldPad = managedPad.Swap(newPad);
                }
                catch
                {
                    newPad.Dispose();
                    if (activeDeviceId is not null)
                        host.PadLifecycle.OnSessionStarted(activeDeviceId);
                    throw;
                }

                lock (_gate)
                    _controllerType = controllerType;

                if (activeDeviceId is not null)
                {
                    PadResult plugResult = host.PadLifecycle.OnSessionStarted(activeDeviceId);
                    if (!plugResult.IsSuccess)
                    {
                        IVirtualPad failedNewPad = managedPad.Swap(oldPad);
                        oldPad = null;
                        failedNewPad.Dispose();
                        host.PadLifecycle.OnSessionStarted(activeDeviceId);

                        string msg = $"Failed to plug {controllerType} virtual controller: {plugResult.Error}.";
                        lock (_gate)
                        {
                            _controllerType = currentType;
                            _lastError = msg;
                        }

                        if (currentType == VirtualControllerType.DualShock4)
                            PauseDsuServer();
                        else if (currentType == VirtualControllerType.Xbox360)
                            TryResumeDsuServer(isSessionActive: true);

                        ErrorOccurred?.Invoke(msg);
                        return false;
                    }
                }

                if (controllerType == VirtualControllerType.DualShock4)
                {
                    PauseDsuServer();
                }
                else if (controllerType == VirtualControllerType.Xbox360)
                {
                    TryResumeDsuServer(isSessionActive: activeDeviceId is not null);
                }

                return true;
            }
            finally
            {
                oldPad?.Dispose();
                Interlocked.Exchange(ref _switchingController, 0);
            }
        }
    }

    public bool TryStartListening(HostRuntimeOptions options)
    {
        ArgumentNullException.ThrowIfNull(options);
        lock (_lifecycleLock)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);

            StopAllLocked();

            ManagedVirtualPad? pad = null;
            CompositeMotionSink? motionSink = null;
            ITransport? transport = null;
            ITransport? dsuTransport = null;
            DsuServer? dsuServer = null;
            SecureLinkHost? host = null;
            RollingStatsCsvLogger? csvLogger = null;
            CancellationTokenSource? cts = null;
            CancellationTokenSource? dsuCts = null;

            try
            {
                _ = _store.GetOrCreateHostIdentity();

                var policy = new InterfacePolicy(options.AllowPublic);
                PadResult<IVirtualPad> createdPad = _padBackend.CreatePad(options.ControllerType);
                if (!createdPad.IsSuccess || createdPad.Value is null)
                    throw new InvalidOperationException($"Failed to create {options.ControllerType} virtual controller: {createdPad.Error}.");

                _telemetry.Reset();
                pad = new ManagedVirtualPad(createdPad.Value, _telemetry);
                transport = _transportFactory(new IPEndPoint(IPAddress.Any, options.Port), policy, options.Log);

                bool shouldRunDsu = options.DsuEnabled && options.ControllerType == VirtualControllerType.Xbox360;
                if (shouldRunDsu)
                {
                    dsuTransport = _dsuTransportFactory(new IPEndPoint(IPAddress.Loopback, options.DsuPort));
                    dsuServer = new DsuServer(dsuTransport, _clock, new DsuServerOptions
                    {
                        Port = options.DsuPort,
                    });
                    dsuServer.StreamingChanged += OnDsuStreamingChanged;
                    dsuServer.MotionValidChanged += OnDsuMotionValidChanged;
                }

                motionSink = new CompositeMotionSink(dsuServer, pad);

                var hostOptions = new SecureLinkHostOptions
                {
                    HostName = options.HostName,
                    UdpPort = options.Port,
                    DiscoveryArmed = options.DiscoveryArmed,
                    MotionSink = motionSink,
                    PcInputSink = _pcInputSink,
                    PcInputEnabled = options.PcInputEnabled,
                    ReceiverOptions = options.TapHoldMs is int tapHoldMs
                        ? new StateReceiverOptions { TapHoldMs = tapHoldMs }
                        : null,
                    LifecycleOptions = new PadLifecycleOptions
                    {
                        SuspendGrace = options.SuspendGrace ?? PhantomPad.Core.PhantomPadDefaults.SuspendGrace,
                        IdleGrace = options.IdleGrace ?? PhantomPad.Core.PhantomPadDefaults.IdleGrace,
                        LinkLostGrace = options.LinkLostGrace ?? PhantomPad.Core.PhantomPadDefaults.LinkLostGrace,
                    },
                };
                host = new SecureLinkHost(transport, _store, pad, _clock, hostOptions);

                if (options.EnableStatsCsv)
                {
                    string logDir = string.IsNullOrWhiteSpace(options.StatsDirectory)
                        ? RollingStatsCsvLogger.GetDefaultLogDirectory()
                        : options.StatsDirectory;
                    csvLogger = new RollingStatsCsvLogger(logDir, _clock);
                }

                cts = new CancellationTokenSource();
                host.DeviceConnected += OnHostDeviceConnected;
                host.SessionEnded += OnHostSessionEnded;
                host.PadLifecycle.Unplugged += OnPadUnplugged;
                host.VersionMismatch += msg => VersionMismatch?.Invoke(msg);

                Task rxTask = transport.RunAsync(host.OnDatagramReceived, cts.Token);
                Task? dsuRxTask = null;
                if (dsuServer is not null)
                {
                    dsuCts = new CancellationTokenSource();
                    dsuRxTask = dsuServer.RunAsync(dsuCts.Token);
                }

                bool writeStartMarker;
                lock (_gate)
                {
                    _pad = pad;
                    _motionSink = motionSink;
                    _transport = transport;
                    _dsuTransport = dsuTransport;
                    _dsuServer = dsuServer;
                    _dsuRxTask = dsuRxTask;
                    _dsuCts = dsuCts;
                    _dsuEnabledPref = options.DsuEnabled;
                    _dsuPortPref = options.DsuPort;
                    _secureHost = host;
                    _csvLogger = csvLogger;
                    _listenCts = cts;
                    _rxTask = rxTask;
                    _controllerType = options.ControllerType;
                    _connectedDeviceName = null;
                    _connectedDeviceId = null;
                    _connectedSessionId = 0;
                    _lastError = null;
                    writeStartMarker = !_startMarkerWritten;
                    _startMarkerWritten = true;
                }

                if (writeStartMarker)
                    _fileLogger?.WriteStartMarker(_hostVersion, _processId);

                SetState(HostRuntimeState.Listening);
                return true;
            }
            catch (Exception ex)
            {
                dsuCts?.Dispose();
                cts?.Dispose();
                host?.Dispose();
                if (dsuServer is not null)
                {
                    dsuServer.StreamingChanged -= OnDsuStreamingChanged;
                    dsuServer.MotionValidChanged -= OnDsuMotionValidChanged;
                    dsuServer.Dispose();
                }
                csvLogger?.Dispose();
                if (dsuTransport is IDisposable ddt)
                    ddt.Dispose();
                if (transport is IDisposable dt)
                    dt.Dispose();
                if (pad is IDisposable dp)
                    dp.Dispose();

                lock (_gate)
                    _lastError = ex.Message;

                SetState(HostRuntimeState.Error);
                ErrorOccurred?.Invoke(ex.Message);
                return false;
            }
        }
    }

    public void StopListening() => StopAll();

    public HostStatsSample? TakeStatsSample()
    {
        SecureLinkHost? host;
        RollingStatsCsvLogger? logger;
        lock (_gate)
        {
            host = _secureHost;
            logger = _csvLogger;
        }

        if (host is null)
            return null;

        HostStatsSample sample = host.TakeStatsSample();
        logger?.WriteSample(in sample);
        return sample;
    }

    public PairingSessionHandle StartPairing(HostRuntimeOptions options)
    {
        ArgumentNullException.ThrowIfNull(options);
        lock (_lifecycleLock)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);

            StopAllLocked();

        ITransport? transport = null;
        PairingWindow? window = null;
        PairingHost? pairingHost = null;
        CancellationTokenSource? cts = null;

        try
        {
            _ = _store.GetOrCreateHostIdentity();

            var policy = new InterfacePolicy(options.AllowPublic);
            transport = _transportFactory(new IPEndPoint(IPAddress.Any, options.Port), policy, options.Log);
            window = new PairingWindow(_clock);
            pairingHost = new PairingHost(transport, _store, window, _clock, options.HostName);
            cts = new CancellationTokenSource();

            Task rxTask = transport.RunAsync(pairingHost.OnDatagramReceived, cts.Token);
            PairingSessionHandle handle = new(transport, window, pairingHost, _store, cts, rxTask, () =>
            {
                lock (_gate)
                    _activePairing = null;
            });

            lock (_gate)
            {
                _activePairing = handle;
                _lastError = null;
            }

            return handle;
        }
        catch (Exception ex)
        {
            cts?.Dispose();
            window?.Dispose();
            pairingHost?.Dispose();
            if (transport is IDisposable dt)
                dt.Dispose();

            lock (_gate)
                _lastError = ex.Message;

            SetState(HostRuntimeState.Error);
            ErrorOccurred?.Invoke(ex.Message);
            throw;
        }
        }
    }

    public void Dispose()
    {
        bool writeStopMarker;
        lock (_gate)
        {
            if (_disposed)
                return;
            _disposed = true;
            writeStopMarker = _startMarkerWritten;
        }

        StopAll();
        if (writeStopMarker)
            _fileLogger?.WriteStopMarker(_hostVersion, _processId);
    }

    private void OnHostDeviceConnected(string deviceName)
    {
        lock (_gate)
        {
            if (_secureHost is null)
                return;

            string? activeDeviceId = _secureHost.ActiveDeviceId;
            uint activeSessionId = _secureHost.SessionId;
            if (_state == HostRuntimeState.Connected)
            {
                if (activeDeviceId is not null)
                {
                    if (string.Equals(_connectedDeviceId, activeDeviceId, StringComparison.Ordinal))
                        return;
                }
                else if (activeSessionId != 0 && _connectedSessionId == activeSessionId)
                {
                    return;
                }
            }

            _connectedDeviceName = deviceName;
            _connectedDeviceId = activeDeviceId;
            _connectedSessionId = activeSessionId;
        }

        StartStatsLoop();
        SetState(HostRuntimeState.Connected);
        DeviceConnected?.Invoke(deviceName);
    }

    private void OnHostSessionEnded()
    {
        lock (_gate)
        {
            _connectedDeviceName = null;
            _connectedDeviceId = null;
            _connectedSessionId = 0;
        }
    }

    private void OnPadUnplugged()
    {
        if (Volatile.Read(ref _switchingController) != 0)
            return;

        bool wasConnected;
        lock (_gate)
        {
            wasConnected = _connectedDeviceName is not null || _state == HostRuntimeState.Connected;
            _connectedDeviceName = null;
            _connectedDeviceId = null;
            _connectedSessionId = 0;
            if (_secureHost is null)
                return;
        }

        StopStatsLoop();
        if (wasConnected)
        {
            SetState(HostRuntimeState.Listening);
            DeviceDisconnected?.Invoke();
        }
    }

    private void StartStatsLoop()
    {
        StopStatsLoop();
        var cts = new CancellationTokenSource();
        Task task = RunStatsLoopAsync(cts.Token);
        lock (_gate)
        {
            _statsCts = cts;
            _statsTask = task;
        }
    }

    private void StopStatsLoop()
    {
        CancellationTokenSource? cts;
        Task? task;
        lock (_gate)
        {
            cts = _statsCts;
            task = _statsTask;
            _statsCts = null;
            _statsTask = null;
        }

        if (cts is null)
            return;

        try { cts.Cancel(); } catch (ObjectDisposedException) { }
        if (task is not null)
        {
            try { task.Wait(TimeSpan.FromSeconds(1)); } catch { }
        }
        cts.Dispose();
    }

    private async Task RunStatsLoopAsync(CancellationToken ct)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(1));
        try
        {
            while (await timer.WaitForNextTickAsync(ct).ConfigureAwait(false))
            {
                HostStatsSample? sample = TakeStatsSample();
                if (sample is HostStatsSample s)
                    StatsSampled?.Invoke(s);
            }
        }
        catch (OperationCanceledException)
        {
        }
    }

    private void PauseDsuServer()
    {
        CompositeMotionSink? motionSink;
        CancellationTokenSource? dsuCts;
        Task? dsuRxTask;
        DsuServer? dsuServer;
        ITransport? dsuTransport;

        lock (_gate)
        {
            motionSink = _motionSink;
            dsuCts = _dsuCts;
            _dsuCts = null;
            dsuRxTask = _dsuRxTask;
            _dsuRxTask = null;
            dsuServer = _dsuServer;
            _dsuServer = null;
            dsuTransport = _dsuTransport;
            _dsuTransport = null;
        }

        motionSink?.SetDsuSink(null);

        if (dsuServer is null && dsuCts is null && dsuTransport is null)
            return;

        if (dsuCts is not null)
        {
            try { dsuCts.Cancel(); } catch (ObjectDisposedException) { }
        }
        if (dsuRxTask is not null)
        {
            try { dsuRxTask.Wait(TimeSpan.FromSeconds(2)); } catch { }
        }
        dsuCts?.Dispose();

        if (dsuServer is not null)
        {
            dsuServer.StreamingChanged -= OnDsuStreamingChanged;
            dsuServer.MotionValidChanged -= OnDsuMotionValidChanged;
            dsuServer.Dispose();
        }
        if (dsuTransport is IDisposable ddt)
            ddt.Dispose();

        DsuStreamingChanged?.Invoke(false);
        DsuMotionValidChanged?.Invoke(null);
    }

    private void TryResumeDsuServer(bool isSessionActive)
    {
        bool dsuEnabledPref;
        ushort dsuPortPref;
        CompositeMotionSink? motionSink;

        lock (_gate)
        {
            if (_dsuServer is not null)
                return;
            dsuEnabledPref = _dsuEnabledPref;
            dsuPortPref = _dsuPortPref;
            motionSink = _motionSink;
        }

        if (!dsuEnabledPref || motionSink is null)
            return;

        ITransport? dsuTransport = null;
        DsuServer? dsuServer = null;
        CancellationTokenSource? dsuCts = null;
        try
        {
            dsuTransport = _dsuTransportFactory(new IPEndPoint(IPAddress.Loopback, dsuPortPref));
            dsuServer = new DsuServer(dsuTransport, _clock, new DsuServerOptions
            {
                Port = dsuPortPref,
            });
            dsuServer.StreamingChanged += OnDsuStreamingChanged;
            dsuServer.MotionValidChanged += OnDsuMotionValidChanged;
            dsuCts = new CancellationTokenSource();
            Task dsuRxTask = dsuServer.RunAsync(dsuCts.Token);

            if (isSessionActive)
                dsuServer.OnSessionStateChanged(true);

            bool shouldPublish;
            lock (_gate)
            {
                shouldPublish = !_disposed &&
                                _dsuServer is null &&
                                _dsuEnabledPref &&
                                _controllerType == VirtualControllerType.Xbox360 &&
                                _secureHost is not null &&
                                ReferenceEquals(_motionSink, motionSink);
                if (shouldPublish)
                {
                    _dsuTransport = dsuTransport;
                    _dsuServer = dsuServer;
                    _dsuRxTask = dsuRxTask;
                    _dsuCts = dsuCts;
                }
            }

            if (!shouldPublish)
            {
                try { dsuCts.Cancel(); } catch (ObjectDisposedException) { }
                try { dsuRxTask.Wait(TimeSpan.FromSeconds(2)); } catch { }
                dsuCts.Dispose();
                dsuServer.StreamingChanged -= OnDsuStreamingChanged;
                dsuServer.MotionValidChanged -= OnDsuMotionValidChanged;
                dsuServer.Dispose();
                if (dsuTransport is IDisposable ddt)
                    ddt.Dispose();
                return;
            }

            motionSink.SetDsuSink(dsuServer);
        }
        catch (Exception ex)
        {
            dsuCts?.Dispose();
            if (dsuServer is not null)
            {
                dsuServer.StreamingChanged -= OnDsuStreamingChanged;
                dsuServer.MotionValidChanged -= OnDsuMotionValidChanged;
                dsuServer.Dispose();
            }
            if (dsuTransport is IDisposable ddt)
                ddt.Dispose();

            lock (_gate)
                _lastError = ex.Message;
            ErrorOccurred?.Invoke(ex.Message);
        }
    }

    private void StopAll()
    {
        lock (_lifecycleLock)
        {
            StopAllLocked();
        }
    }

    private void StopAllLocked()
    {
        StopStatsLoop();

        PairingSessionHandle? pairing;
        CancellationTokenSource? listenCts;
        CancellationTokenSource? dsuCts;
        Task? rxTask;
        Task? dsuRxTask;
        SecureLinkHost? host;
        DsuServer? dsuServer;
        ITransport? transport;
        ITransport? dsuTransport;
        IVirtualPad? pad;
        CompositeMotionSink? motionSink;
        RollingStatsCsvLogger? csvLogger;

        lock (_gate)
        {
            pairing = _activePairing;
            _activePairing = null;
            listenCts = _listenCts;
            _listenCts = null;
            dsuCts = _dsuCts;
            _dsuCts = null;
            rxTask = _rxTask;
            _rxTask = null;
            dsuRxTask = _dsuRxTask;
            _dsuRxTask = null;
            host = _secureHost;
            _secureHost = null;
            dsuServer = _dsuServer;
            _dsuServer = null;
            transport = _transport;
            _transport = null;
            dsuTransport = _dsuTransport;
            _dsuTransport = null;
            pad = _pad;
            _pad = null;
            motionSink = _motionSink;
            _motionSink = null;
            csvLogger = _csvLogger;
            _csvLogger = null;
            _connectedDeviceName = null;
            _connectedDeviceId = null;
            _connectedSessionId = 0;
        }
        motionSink?.SetDsuSink(null);
        _telemetry.Reset();

        pairing?.Dispose();

        if (listenCts is not null)
        {
            try { listenCts.Cancel(); } catch (ObjectDisposedException) { }
        }
        if (dsuCts is not null)
        {
            try { dsuCts.Cancel(); } catch (ObjectDisposedException) { }
        }
        if (rxTask is not null)
        {
            try { rxTask.Wait(TimeSpan.FromSeconds(2)); } catch { }
        }
        if (dsuRxTask is not null)
        {
            try { dsuRxTask.Wait(TimeSpan.FromSeconds(2)); } catch { }
        }
        dsuCts?.Dispose();
        listenCts?.Dispose();
        host?.Dispose();
        if (dsuServer is not null)
        {
            dsuServer.StreamingChanged -= OnDsuStreamingChanged;
            dsuServer.MotionValidChanged -= OnDsuMotionValidChanged;
            dsuServer.Dispose();
        }
        csvLogger?.Dispose();
        if (dsuTransport is IDisposable ddt)
            ddt.Dispose();
        if (transport is IDisposable dt)
            dt.Dispose();
        if (pad is IDisposable dp)
            dp.Dispose();

        if (!_disposed)
            SetState(HostRuntimeState.Idle);
    }

    private void OnDsuStreamingChanged(bool streaming) => DsuStreamingChanged?.Invoke(streaming);
    private void OnDsuMotionValidChanged(bool? motionValid) => DsuMotionValidChanged?.Invoke(motionValid);

    private void SetState(HostRuntimeState next)
    {
        bool changed;
        lock (_gate)
        {
            changed = _state != next;
            _state = next;
            if (next != HostRuntimeState.Connected)
            {
                _connectedDeviceName = null;
                _connectedDeviceId = null;
                _connectedSessionId = 0;
            }
        }

        if (changed)
            StateChanged?.Invoke(next);
    }

    private static ITransport CreateDefaultTransport(IPEndPoint bindEndPoint, InterfacePolicy policy, Action<string>? log) =>
        new SupervisedUdpTransport(
            bindEndPoint,
            policy,
            refreshPolicy: static p => p.UpdateAdapters(NetworkInfo.GetAdapters()),
            log: log);

    private static ITransport CreateLoopbackDsuTransport(IPEndPoint bindEndPoint) =>
        new UdpTransport(new IPEndPoint(IPAddress.Loopback, bindEndPoint.Port));

    private sealed class FactoryPadBackend(Func<IVirtualPad> factory) : IVirtualPadBackend
    {
        public string Name => "Factory";
        public PadResult CheckDriverAvailable() => PadResult.Ok();
        public PadResult<IVirtualPad> CreatePad(VirtualControllerType type) =>
            PadResult<IVirtualPad>.Ok(factory());
    }
}
