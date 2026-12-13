using System.Net;
using System.Net.Sockets;
using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.Transport;

public sealed class UdpTransport : ITransport
{
    private const int SioUdpConnReset = -1744830452;

    private readonly Socket _socket;
    private readonly byte[] _receiveBuffer;
    private readonly EndPoint _remoteEndPointTemplate;
    private readonly InterfacePolicy? _interfacePolicy;

    private CachedSendTarget? _cachedSendTarget;
    private long _droppedByPolicyCount;
    private int _running;
    private volatile bool _disposed;

    public UdpTransport(int port = ProtocolConstants.DefaultUdpPort, InterfacePolicy? interfacePolicy = null)
        : this(new IPEndPoint(IPAddress.Any, port), interfacePolicy)
    {
    }

    public UdpTransport(IPEndPoint bindEndPoint, InterfacePolicy? interfacePolicy = null)
    {
        ArgumentNullException.ThrowIfNull(bindEndPoint);
        _interfacePolicy = interfacePolicy;

        _socket = new Socket(bindEndPoint.AddressFamily, SocketType.Dgram, ProtocolType.Udp);
        try
        {
            ConfigureSocket(_socket, bindEndPoint);
            _socket.Bind(bindEndPoint);
        }
        catch
        {
            _socket.Dispose();
            throw;
        }

        LocalEndPoint = _socket.LocalEndPoint!;
        _receiveBuffer = new byte[ProtocolConstants.MaxFrameSize + 1];
        _remoteEndPointTemplate = bindEndPoint.AddressFamily == AddressFamily.InterNetworkV6
            ? new CachingIpEndPointTemplate(IPAddress.IPv6Any, 0)
            : new CachingIpEndPointTemplate(IPAddress.Any, 0);
    }

    public EndPoint LocalEndPoint { get; }

    public long DroppedByPolicyCount => Interlocked.Read(ref _droppedByPolicyCount);

    public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
    {
        ArgumentNullException.ThrowIfNull(remoteEndPoint);
        ObjectDisposedException.ThrowIf(_disposed, this);

        if (frame.IsEmpty || frame.Length > ProtocolConstants.MaxFrameSize)
            return 0;

        try
        {
            CachedSendTarget? cached = Volatile.Read(ref _cachedSendTarget);
            if (cached is null || (!ReferenceEquals(cached.EndPoint, remoteEndPoint) && !cached.EndPoint.Equals(remoteEndPoint)))
            {
                cached = new CachedSendTarget(remoteEndPoint, remoteEndPoint.Serialize());
                Volatile.Write(ref _cachedSendTarget, cached);
            }

            return _socket.SendTo(frame, SocketFlags.None, cached.SocketAddress);
        }
        catch (ObjectDisposedException) when (_disposed)
        {
            return 0;
        }
        catch (SocketException)
        {
            return 0;
        }
    }

    public async Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(onReceive);
        ObjectDisposedException.ThrowIf(_disposed, this);

        if (Interlocked.CompareExchange(ref _running, 1, 0) != 0)
            throw new InvalidOperationException("Receive loop is already running.");

        try
        {
            Memory<byte> bufferMemory = _receiveBuffer;
            while (!cancellationToken.IsCancellationRequested && !_disposed)
            {
                SocketReceiveMessageFromResult result;
                try
                {
                    result = await _socket.ReceiveMessageFromAsync(
                        bufferMemory,
                        SocketFlags.None,
                        _remoteEndPointTemplate,
                        cancellationToken).ConfigureAwait(false);
                }
                catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested || _disposed)
                {
                    break;
                }
                catch (ObjectDisposedException) when (_disposed)
                {
                    break;
                }
                catch (SocketException ex) when (IsTransientReceiveError(ex.SocketErrorCode))
                {
                    if (_disposed || cancellationToken.IsCancellationRequested)
                        break;

                    continue;
                }

                int received = result.ReceivedBytes;
                if (received <= 0 ||
                    received > ProtocolConstants.MaxFrameSize ||
                    (result.SocketFlags & SocketFlags.Truncated) != 0)
                {
                    continue;
                }

                int ifIndex = result.PacketInformation.Interface;
                if (_interfacePolicy is not null && !_interfacePolicy.IsAllowed(ifIndex))
                {
                    Interlocked.Increment(ref _droppedByPolicyCount);
                    continue;
                }

                onReceive(_receiveBuffer.AsSpan(0, received), result.RemoteEndPoint, ifIndex);
            }
        }
        finally
        {
            Volatile.Write(ref _running, 0);
        }
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        _socket.Dispose();
    }

    private static void ConfigureSocket(Socket socket, IPEndPoint bindEndPoint)
    {
        if (OperatingSystem.IsWindows())
            socket.IOControl((IOControlCode)SioUdpConnReset, [0, 0, 0, 0], null);

        if (bindEndPoint.AddressFamily == AddressFamily.InterNetwork)
        {
            socket.SetSocketOption(SocketOptionLevel.IP, SocketOptionName.PacketInformation, true);
            return;
        }

        if (bindEndPoint.AddressFamily == AddressFamily.InterNetworkV6)
        {
            if (bindEndPoint.Address.Equals(IPAddress.IPv6Any))
                socket.DualMode = true;

            socket.SetSocketOption(SocketOptionLevel.IPv6, SocketOptionName.PacketInformation, true);
            if (socket.DualMode)
            {
                try
                {
                    socket.SetSocketOption(SocketOptionLevel.IP, SocketOptionName.PacketInformation, true);
                }
                catch (SocketException)
                {
                }
            }
        }
    }

    private static bool IsTransientReceiveError(SocketError error) => error is
        SocketError.ConnectionReset or
        SocketError.MessageSize or
        SocketError.Interrupted or
        SocketError.OperationAborted;

    private sealed class CachedSendTarget(EndPoint endPoint, SocketAddress socketAddress)
    {
        public EndPoint EndPoint { get; } = endPoint;
        public SocketAddress SocketAddress { get; } = socketAddress;
    }

    private sealed class CachingIpEndPointTemplate(IPAddress address, int port) : IPEndPoint(address, port)
    {
        private readonly byte[] _lastAddrBytes = new byte[32];
        private int _lastAddrSize;
        private EndPoint? _cachedEndPoint;

        public override EndPoint Create(SocketAddress socketAddress)
        {
            int size = socketAddress.Size;
            if (_cachedEndPoint is not null &&
                size == _lastAddrSize &&
                socketAddress.Buffer.Span.Slice(0, size).SequenceEqual(_lastAddrBytes.AsSpan(0, size)))
            {
                return _cachedEndPoint;
            }

            EndPoint created = base.Create(socketAddress);
            if (size <= _lastAddrBytes.Length)
            {
                socketAddress.Buffer.Span.Slice(0, size).CopyTo(_lastAddrBytes);
                _lastAddrSize = size;
                _cachedEndPoint = created;
            }

            return created;
        }
    }
}
