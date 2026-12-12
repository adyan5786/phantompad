using System.Net;
using System.Net.Sockets;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Transport;
using Xunit;

namespace PhantomPad.Core.Tests.Transport;

public sealed class UdpTransportTests
{
    [Fact]
    public async Task Loopback_UdpTransportToUdpTransport_DeliversPayloadEndpointAndInterfaceIndex()
    {
        using var server = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var client = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));

        var serverGot = new TaskCompletionSource<(byte[] Data, EndPoint Remote, int InterfaceIndex)>(TaskCreationOptions.RunContinuationsAsynchronously);
        var clientGot = new TaskCompletionSource<(byte[] Data, EndPoint Remote, int InterfaceIndex)>(TaskCreationOptions.RunContinuationsAsynchronously);

        Task serverTask = server.RunAsync((frame, remote, ifIndex) =>
        {
            serverGot.TrySetResult((frame.ToArray(), remote, ifIndex));
            Span<byte> reply = [0xAA, 0xBB, 0xCC, 0xDD];
            server.Send(reply, remote);
        }, cts.Token);

        Task clientTask = client.RunAsync((frame, remote, ifIndex) =>
        {
            clientGot.TrySetResult((frame.ToArray(), remote, ifIndex));
        }, cts.Token);

        byte[] payload = [0x50, 0x50, 0x01, 0x40, 0x00, 0x01, 0x02, 0x03];
        int sent = client.Send(payload, server.LocalEndPoint);
        Assert.Equal(payload.Length, sent);

        var (rxData, rxRemote, rxIf) = await serverGot.Task.WaitAsync(cts.Token);
        Assert.Equal(payload, rxData);
        Assert.Equal(client.LocalEndPoint, rxRemote);
        Assert.True(rxIf > 0, $"Expected positive interface index on loopback, got {rxIf}.");

        var (replyData, replyRemote, replyIf) = await clientGot.Task.WaitAsync(cts.Token);
        Assert.Equal(new byte[] { 0xAA, 0xBB, 0xCC, 0xDD }, replyData);
        Assert.Equal(server.LocalEndPoint, replyRemote);
        Assert.True(replyIf > 0, $"Expected positive interface index on loopback reply, got {replyIf}.");

        cts.Cancel();
        await Task.WhenAll(serverTask, clientTask);
    }

    [Fact]
    public async Task OversizeDatagram_IsDroppedBeforeCallback()
    {
        using var server = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var client = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var rawSender = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));

        var received = new List<byte[]>();
        var validReceived = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);

        Task serverTask = server.RunAsync((frame, _, _) =>
        {
            received.Add(frame.ToArray());
            validReceived.TrySetResult();
        }, cts.Token);

        byte[] oversize = new byte[ProtocolConstants.MaxFrameSize + 1];
        oversize[0] = ProtocolConstants.Magic0;
        rawSender.SendTo(oversize, server.LocalEndPoint);

        byte[] valid = [1, 2, 3, 4, 5];
        client.Send(valid, server.LocalEndPoint);

        await validReceived.Task.WaitAsync(cts.Token);
        Assert.Single(received);
        Assert.Equal(valid, received[0]);

        cts.Cancel();
        await serverTask;
    }

    [Fact]
    public void Send_EmptyOrOversize_ReturnsZero()
    {
        using var transport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        var target = new IPEndPoint(IPAddress.Loopback, 45821);

        Assert.Equal(0, transport.Send(ReadOnlySpan<byte>.Empty, target));
        Assert.Equal(0, transport.Send(new byte[ProtocolConstants.MaxFrameSize + 1], target));
    }

    [Fact]
    public void Send_SocketException_ReturnsZero()
    {
        using var transport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        byte[] payload = [0x50, 0x50, 0x01, 0x40];
        var incompatibleTarget = new IPEndPoint(IPAddress.IPv6Loopback, 45821);

        Assert.Equal(0, transport.Send(payload, incompatibleTarget));
    }
}
