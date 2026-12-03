using System.Net;

namespace PhantomPad.Core.Transport;

public delegate void DatagramReceiveHandler(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint, int interfaceIndex);

public interface ITransport : IDisposable
{
    EndPoint LocalEndPoint { get; }

    int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint);

    Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default);
}
