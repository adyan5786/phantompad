using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using PhantomPad.Core.Protocol;

namespace PhantomPad.Tools.FaultProxy;

public sealed record FaultProxyOptions
{
    public IPEndPoint ListenEndPoint { get; init; } = new(IPAddress.Loopback, 45822);

    public IPEndPoint TargetEndPoint { get; init; } = new(IPAddress.Loopback, ProtocolConstants.DefaultUdpPort);

    public int Seed { get; init; } = 1;

    public double LossPercent { get; init; }

    public int BaseDelayMs { get; init; }

    public int JitterMs { get; init; }

    public double ReorderPercent { get; init; }

    public int ReorderMaxDelayMs { get; init; } = 40;

    public double DuplicatePercent { get; init; }

    public int DuplicateMaxDelayMs { get; init; } = 15;
}

public sealed class UdpFaultProxy : IDisposable
{
    private const int SioUdpConnReset = -1744830452;

    private readonly FaultProxyOptions _options;
    private readonly Socket _clientSocket;
    private readonly Socket _hostSocket;
    private readonly object _rngGate = new();
    private ulong _rngState;
    private EndPoint? _lastClientEndPoint;
    private long _blackoutUntilTimestamp;

    private long _forwarded;
    private long _droppedLoss;
    private long _droppedBlackout;
    private long _duplicated;
    private long _reordered;
    private volatile bool _disposed;

    public UdpFaultProxy(FaultProxyOptions? options = null)
    {
        options ??= new FaultProxyOptions();
        ValidatePercent(options.LossPercent, nameof(options.LossPercent));
        ValidatePercent(options.ReorderPercent, nameof(options.ReorderPercent));
        ValidatePercent(options.DuplicatePercent, nameof(options.DuplicatePercent));
        if (options.BaseDelayMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.BaseDelayMs, "BaseDelayMs cannot be negative.");
        if (options.JitterMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.JitterMs, "JitterMs cannot be negative.");
        if (options.ReorderMaxDelayMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.ReorderMaxDelayMs, "ReorderMaxDelayMs cannot be negative.");
        if (options.DuplicateMaxDelayMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.DuplicateMaxDelayMs, "DuplicateMaxDelayMs cannot be negative.");

        _options = options;
        _rngState = ((ulong)(uint)options.Seed) + 0x9E3779B97F4A7C15UL;

        _clientSocket = CreateUdpSocket(options.ListenEndPoint);
        try
        {
            _hostSocket = CreateUdpSocket(new IPEndPoint(options.TargetEndPoint.AddressFamily == AddressFamily.InterNetworkV6
                ? IPAddress.IPv6Any
                : IPAddress.Any, 0));
        }
        catch
        {
            _clientSocket.Dispose();
            throw;
        }

        ListenEndPoint = (IPEndPoint)_clientSocket.LocalEndPoint!;
    }

    public IPEndPoint ListenEndPoint { get; }

    public IPEndPoint TargetEndPoint => _options.TargetEndPoint;

    public long ForwardedCount => Interlocked.Read(ref _forwarded);

    public long DroppedLossCount => Interlocked.Read(ref _droppedLoss);

    public long DroppedBlackoutCount => Interlocked.Read(ref _droppedBlackout);

    public long DuplicatedCount => Interlocked.Read(ref _duplicated);

    public long ReorderedCount => Interlocked.Read(ref _reordered);

    public void TriggerBlackout(TimeSpan duration)
    {
        if (duration <= TimeSpan.Zero)
            return;

        long until = Stopwatch.GetTimestamp() + (long)(duration.TotalSeconds * Stopwatch.Frequency);
        Interlocked.Exchange(ref _blackoutUntilTimestamp, until);
    }

    public async Task RunAsync(CancellationToken cancellationToken = default)
    {
        ObjectDisposedException.ThrowIf(_disposed, this);

        Task phoneToHost = PumpAsync(
            _clientSocket,
            fromPhone: true,
            cancellationToken);

        Task hostToPhone = PumpAsync(
            _hostSocket,
            fromPhone: false,
            cancellationToken);

        await Task.WhenAll(phoneToHost, hostToPhone).ConfigureAwait(false);
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        _clientSocket.Dispose();
        _hostSocket.Dispose();
    }

    private async Task PumpAsync(Socket rxSocket, bool fromPhone, CancellationToken cancellationToken)
    {
        byte[] rxBuf = new byte[ProtocolConstants.MaxFrameSize + 1];
        EndPoint remoteTemplate = rxSocket.AddressFamily == AddressFamily.InterNetworkV6
            ? new IPEndPoint(IPAddress.IPv6Any, 0)
            : new IPEndPoint(IPAddress.Any, 0);

        while (!cancellationToken.IsCancellationRequested && !_disposed)
        {
            SocketReceiveFromResult result;
            try
            {
                result = await rxSocket.ReceiveFromAsync(rxBuf, SocketFlags.None, remoteTemplate, cancellationToken).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested || _disposed)
            {
                break;
            }
            catch (ObjectDisposedException) when (_disposed)
            {
                break;
            }
            catch (SocketException ex) when (ex.SocketErrorCode is SocketError.ConnectionReset or SocketError.MessageSize or SocketError.Interrupted or SocketError.OperationAborted)
            {
                if (_disposed || cancellationToken.IsCancellationRequested)
                    break;
                continue;
            }

            if (result.ReceivedBytes <= 0 || result.ReceivedBytes > ProtocolConstants.MaxFrameSize)
                continue;

            EndPoint? destination;
            Socket txSocket;
            if (fromPhone)
            {
                Volatile.Write(ref _lastClientEndPoint, result.RemoteEndPoint);
                destination = _options.TargetEndPoint;
                txSocket = _hostSocket;
            }
            else
            {
                destination = Volatile.Read(ref _lastClientEndPoint);
                if (destination is null)
                    continue;
                txSocket = _clientSocket;
            }

            if (Stopwatch.GetTimestamp() < Interlocked.Read(ref _blackoutUntilTimestamp))
            {
                Interlocked.Increment(ref _droppedBlackout);
                continue;
            }

            FaultDecision decision = NextDecision();
            if (decision.Drop)
            {
                Interlocked.Increment(ref _droppedLoss);
                continue;
            }

            byte[] packet = rxBuf.AsSpan(0, result.ReceivedBytes).ToArray();
            if (decision.Reordered)
                Interlocked.Increment(ref _reordered);

            if (decision.DelayMs == 0)
            {
                SendPacket(txSocket, packet, destination);
            }
            else
            {
                _ = SendDelayedAsync(txSocket, packet, destination, decision.DelayMs, cancellationToken);
            }

            if (decision.Duplicate)
            {
                Interlocked.Increment(ref _duplicated);
                _ = SendDelayedAsync(txSocket, packet, destination, decision.DuplicateDelayMs, cancellationToken);
            }
        }
    }

    private async Task SendDelayedAsync(Socket txSocket, byte[] packet, EndPoint destination, int delayMs, CancellationToken cancellationToken)
    {
        try
        {
            await Task.Delay(delayMs, cancellationToken).ConfigureAwait(false);
            if (!_disposed && Stopwatch.GetTimestamp() >= Interlocked.Read(ref _blackoutUntilTimestamp))
                SendPacket(txSocket, packet, destination);
        }
        catch (OperationCanceledException)
        {
        }
    }

    private void SendPacket(Socket txSocket, byte[] packet, EndPoint destination)
    {
        if (_disposed)
            return;

        try
        {
            txSocket.SendTo(packet, SocketFlags.None, destination);
            Interlocked.Increment(ref _forwarded);
        }
        catch (ObjectDisposedException)
        {
        }
        catch (SocketException)
        {
        }
    }

    private FaultDecision NextDecision()
    {
        lock (_rngGate)
        {
            double lossDraw = NextUnitDoubleLocked() * 100.0;
            int jitterDraw = NextIntLocked(_options.JitterMs + 1);
            double reorderDraw = NextUnitDoubleLocked() * 100.0;
            int reorderDelay = _options.ReorderMaxDelayMs > 0 ? NextIntLocked(1, _options.ReorderMaxDelayMs + 1) : 0;
            double dupDraw = NextUnitDoubleLocked() * 100.0;
            int dupDelay = _options.DuplicateMaxDelayMs > 0 ? NextIntLocked(1, _options.DuplicateMaxDelayMs + 1) : 0;

            if (lossDraw < _options.LossPercent)
                return new FaultDecision(true, 0, false, false, 0);

            int delayMs = _options.BaseDelayMs + jitterDraw;
            bool reordered = reorderDraw < _options.ReorderPercent;
            if (reordered)
                delayMs += reorderDelay;

            bool duplicate = dupDraw < _options.DuplicatePercent;
            return new FaultDecision(false, delayMs, reordered, duplicate, delayMs + dupDelay);
        }
    }

    private ulong NextUInt64Locked()
    {
        _rngState += 0x9E3779B97F4A7C15UL;
        ulong z = _rngState;
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9UL;
        z = (z ^ (z >> 27)) * 0x94D049BB133111EBUL;
        return z ^ (z >> 31);
    }

    private double NextUnitDoubleLocked() => (NextUInt64Locked() >> 11) * (1.0 / (1UL << 53));

    private int NextIntLocked(int maxExclusive) =>
        maxExclusive <= 1 ? 0 : (int)(NextUInt64Locked() % (uint)maxExclusive);

    private int NextIntLocked(int minInclusive, int maxExclusive) =>
        maxExclusive <= minInclusive ? minInclusive : minInclusive + NextIntLocked(maxExclusive - minInclusive);

    private static Socket CreateUdpSocket(IPEndPoint bindEndPoint)
    {
        var socket = new Socket(bindEndPoint.AddressFamily, SocketType.Dgram, ProtocolType.Udp);
        try
        {
            if (OperatingSystem.IsWindows())
                socket.IOControl((IOControlCode)SioUdpConnReset, [0, 0, 0, 0], null);
            socket.Bind(bindEndPoint);
            return socket;
        }
        catch
        {
            socket.Dispose();
            throw;
        }
    }

    private static void ValidatePercent(double pct, string name)
    {
        if (double.IsNaN(pct) || pct < 0.0 || pct > 100.0)
            throw new ArgumentOutOfRangeException(name, pct, "Percentage must be within [0, 100].");
    }

    private readonly record struct FaultDecision(bool Drop, int DelayMs, bool Reordered, bool Duplicate, int DuplicateDelayMs);
}
