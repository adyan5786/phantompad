#if DEV_INSECURE_LINK
using System.Net;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Tests.Pad;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using Xunit;

namespace PhantomPad.Core.Tests.Session;

public sealed class DevLinkHostTests
{
    [Fact]
    public async Task Loopback_HelloAndFirstState_PlugsPadAndRepliesAck()
    {
        using var server = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var client = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var pad = new FakePad();
        using var host = new DevLinkHost(server, pad, SystemClock.Instance);
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));

        var helloAckTcs = new TaskCompletionSource<(FrameHeader Header, HelloAckPayload Payload)>(TaskCreationOptions.RunContinuationsAsynchronously);
        var ackTcs = new TaskCompletionSource<(FrameHeader Header, AckPayload Payload)>(TaskCreationOptions.RunContinuationsAsynchronously);

        Task serverTask = server.RunAsync(host.OnDatagramReceived, cts.Token);
        Task clientTask = client.RunAsync((frame, _, _) =>
        {
            if (!FrameReader.TryReadHeader(frame, out FrameHeader h, out ReadOnlySpan<byte> body, out _))
                return;

            if (h.Type == MessageType.HelloAck && FrameReader.TryReadHelloAck(body, out HelloAckPayload ha, out _))
                helloAckTcs.TrySetResult((h, ha));
            else if (h.Type == MessageType.Ack && FrameReader.TryReadAck(body, out AckPayload ack, out _))
                ackTcs.TrySetResult((h, ack));
        }, cts.Token);

        SendHello(client, server.LocalEndPoint, Bytes16.Zero);

        var (haHeader, haPayload) = await helloAckTcs.Task.WaitAsync(cts.Token);
        Assert.NotEqual(0u, haHeader.SessionId);
        Assert.False(haPayload.AuthRequired);
        Assert.False(pad.IsPlugged);
        Assert.Equal(SessionState.Handshaking, host.SessionState);

        SendState(client, server.LocalEndPoint, haHeader.SessionId, counter: 1, PadButtons.A);

        var (ackHeader, ackPayload) = await ackTcs.Task.WaitAsync(cts.Token);
        Assert.Equal(haHeader.SessionId, ackHeader.SessionId);
        Assert.Equal(1ul, ackPayload.AckCounter);
        Assert.Equal(1u, ackPayload.RxReceived);
        Assert.True(pad.IsPlugged);
        Assert.Equal(SessionState.Active, host.SessionState);
        Assert.Contains(pad.Submissions, s => s.Buttons == PadButtons.A);

        cts.Cancel();
        await Task.WhenAll(serverTask, clientTask);
    }

    [Fact]
    public void Lifecycle_WatchdogNeutralize_Resume_LinkLostGrace_And_Bye()
    {
        var transport = new FakeTransport();
        var pad = new FakePad();
        var clock = new FakeClock();
        using var host = new DevLinkHost(transport, pad, clock);

        Span<byte> tx = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var clientEndpoint = new IPEndPoint(IPAddress.Loopback, 50000);
        Bytes16 clientId = MakeClientId(1);

        // 1. HELLO -> HELLO_ACK (does not plug pad)
        WriteHello(tx, clientId, out int len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);

        Assert.False(pad.IsPlugged);
        Assert.Equal(SessionState.Handshaking, host.SessionState);
        Assert.True(FrameReader.TryReadHeader(transport.LastSent, out FrameHeader haHeader, out ReadOnlySpan<byte> haBody, out _));
        Assert.Equal(MessageType.HelloAck, haHeader.Type);
        Assert.NotEqual(0u, haHeader.SessionId);
        Assert.True(FrameReader.TryReadHelloAck(haBody, out HelloAckPayload ha, out _));
        Assert.False(ha.AuthRequired);

        uint sid = haHeader.SessionId;

        // 2. First valid STATE plugs pad
        WriteState(tx, sid, counter: 1, PadButtons.X, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        Assert.True(pad.IsPlugged);
        Assert.Equal(SessionState.Active, host.SessionState);
        Assert.Equal(PadButtons.X, pad.Submissions[^1].Buttons);

        // 3. Stale counter dropped and counted
        WriteState(tx, sid, counter: 1, PadButtons.Y, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        DevLinkStats stats = host.TakeStatsSnapshot();
        Assert.Equal(1, stats.FramesPerSec);
        Assert.Equal(1, stats.StaleDrops);

        // 4. Watchdog 250ms neutralizes and enters LinkLost without unplugging
        clock.Advance(TimeSpan.FromMilliseconds(250));
        Assert.Equal(SessionState.LinkLost, host.SessionState);
        Assert.True(pad.IsPlugged);
        Assert.Equal(PadState.Neutral, pad.Submissions[^1]);

        // 5. Resume within 20s grace restores Active
        clock.Advance(TimeSpan.FromSeconds(10));
        WriteState(tx, sid, counter: 2, PadButtons.B, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        Assert.Equal(SessionState.Active, host.SessionState);
        Assert.True(pad.IsPlugged);
        Assert.Equal(PadButtons.B, pad.Submissions[^1].Buttons);

        // 6. LinkLost for full 20s unplugs pad
        clock.Advance(TimeSpan.FromMilliseconds(250));
        Assert.Equal(SessionState.LinkLost, host.SessionState);
        clock.Advance(TimeSpan.FromSeconds(20));
        Assert.Equal(SessionState.Ended, host.SessionState);
        Assert.False(pad.IsPlugged);

        // 7. Reconnect and BYE Suspend holds 15s grace then unplugs
        WriteHello(tx, clientId, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        sid = host.SessionId;
        WriteState(tx, sid, counter: 1, PadButtons.A, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        Assert.True(pad.IsPlugged);

        WriteBye(tx, sid, counter: 2, msgId: 1, ByeReason.Suspend, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        Assert.Equal(SessionState.Ended, host.SessionState);
        clock.Advance(TimeSpan.FromSeconds(14));
        Assert.True(pad.IsPlugged);
        clock.Advance(TimeSpan.FromSeconds(1));
        Assert.False(pad.IsPlugged);

        // 8. Reconnect and BYE User unplugs immediately
        WriteHello(tx, clientId, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        sid = host.SessionId;
        WriteState(tx, sid, counter: 1, PadButtons.A, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        Assert.True(pad.IsPlugged);

        WriteBye(tx, sid, counter: 2, msgId: 1, ByeReason.User, out len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        Assert.False(pad.IsPlugged);
    }

    [Fact]
    public void StateHotPath_ZeroAllocation()
    {
        var transport = new FakeTransport();
        var pad = new NoAllocPad();
        var clock = new FakeClock();
        using var host = new DevLinkHost(transport, pad, clock);

        byte[] buf = new byte[ProtocolConstants.MaxFrameSize];
        var clientEndpoint = new IPEndPoint(IPAddress.Loopback, 50001);

        WriteHello(buf, MakeClientId(7), out int helloLen);
        host.OnDatagramReceived(buf.AsSpan(0, helloLen), clientEndpoint, 1);
        uint sid = host.SessionId;

        ulong counter = 1;
        for (int i = 0; i < 10_000; i++)
        {
            clock.Advance(TimeSpan.FromTicks(2000));
            WriteState(buf, sid, counter++, PadButtons.A, out int len);
            host.OnDatagramReceived(buf.AsSpan(0, len), clientEndpoint, 1);
        }

        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 1000; i++)
        {
            clock.Advance(TimeSpan.FromTicks(2000));
            WriteState(buf, sid, counter++, PadButtons.A, out int len);
            host.OnDatagramReceived(buf.AsSpan(0, len), clientEndpoint, 1);
        }
        long after = GC.GetAllocatedBytesForCurrentThread();

        Assert.Equal(0, after - before);
    }

    [Fact]
    public void StateAck_PacedAt20Hz_EchoesTimestampStatsAndHostLoad()
    {
        var transport = new CountingTransport();
        var pad = new FakePad();
        var clock = new FakeClock();
        var loadMonitor = new FixedLoadMonitor(37);
        using var host = new DevLinkHost(
            transport,
            pad,
            clock,
            hostLoadMonitor: loadMonitor,
            ackInterval: TimeSpan.FromMilliseconds(50));

        Span<byte> tx = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var clientEndpoint = new IPEndPoint(IPAddress.Loopback, 50002);

        WriteHello(tx, MakeClientId(9), out int len);
        host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        uint sid = host.SessionId;
        transport.SentFrames.Clear();

        // Send 10 frames spaced by 10 ms (t = 0..90 ms), skipping counter 4 to simulate 1 lost frame.
        ulong[] counters = [1, 2, 3, 5, 6, 7, 8, 9, 10, 11];
        for (int i = 0; i < counters.Length; i++)
        {
            if (i > 0)
                clock.Advance(TimeSpan.FromMilliseconds(10));

            WriteStateWithTimestamp(tx, sid, counters[i], PadButtons.A, phoneTimestampUs: 10_000UL + (ulong)i * 1000UL, out len);
            host.OnDatagramReceived(tx.Slice(0, len), clientEndpoint, 1);
        }

        // Expect ACKs only at t=0ms (counter 1) and t=50ms (counter 7).
        Assert.Equal(2, transport.SentFrames.Count);

        Assert.True(FrameReader.TryReadHeader(transport.SentFrames[0], out FrameHeader h0, out ReadOnlySpan<byte> b0, out _));
        Assert.Equal(MessageType.Ack, h0.Type);
        Assert.True(FrameReader.TryReadAck(b0, out AckPayload ack0, out _));
        Assert.Equal(1ul, ack0.AckCounter);
        Assert.Equal(10_000ul, ack0.EchoedPhoneTimestampUs);
        Assert.Equal(1u, ack0.RxReceived);
        Assert.Equal(0u, ack0.RxLost);
        Assert.Equal((byte)37, ack0.HostLoadPct);

        Assert.True(FrameReader.TryReadHeader(transport.SentFrames[1], out FrameHeader h1, out ReadOnlySpan<byte> b1, out _));
        Assert.Equal(MessageType.Ack, h1.Type);
        Assert.True(FrameReader.TryReadAck(b1, out AckPayload ack1, out _));
        Assert.Equal(7ul, ack1.AckCounter);
        Assert.Equal(15_000ul, ack1.EchoedPhoneTimestampUs);
        Assert.Equal(6u, ack1.RxReceived);
        Assert.Equal(1u, ack1.RxLost);
        Assert.Equal((byte)37, ack1.HostLoadPct);

        HostStatsSample sample = host.TakeStatsSample();
        Assert.Equal(10, sample.FramesPerSec);
        Assert.Equal(10u, sample.RxReceived);
        Assert.Equal(1u, sample.RxLost);
        Assert.Equal((byte)37, sample.HostLoadPct);
        Assert.True(sample.LossPct > 0.0);
    }

    private static void SendHello(ITransport transport, EndPoint target, Bytes16 clientId)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.HelloPayloadSize];
        WriteHello(buf, clientId, out int written);
        transport.Send(buf.Slice(0, written), target);
    }

    private static void SendState(ITransport transport, EndPoint target, uint sessionId, ulong counter, PadButtons buttons)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        WriteState(buf, sessionId, counter, buttons, out int written);
        transport.Send(buf.Slice(0, written), target);
    }

    private static void WriteHello(Span<byte> dest, Bytes16 clientId, out int written)
    {
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Hello, FrameFlags.None, 0, 1);
        var payload = new HelloPayload(1, 1, ProtocolCapabilities.Rumble, clientId, Bytes16.Zero, 125);
        Assert.True(FrameWriter.TryWriteHello(dest, in header, in payload, out written));
    }

    private static void WriteState(Span<byte> dest, uint sessionId, ulong counter, PadButtons buttons, out int written) =>
        WriteStateWithTimestamp(dest, sessionId, counter, buttons, counter * 8000, out written);

    private static void WriteStateWithTimestamp(Span<byte> dest, uint sessionId, ulong counter, PadButtons buttons, ulong phoneTimestampUs, out int written)
    {
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, sessionId, counter);
        var state = StatePayload.FromPadState(PadState.Neutral with { Buttons = buttons }, PadButtons.None, phoneTimestampUs);
        Assert.True(FrameWriter.TryWriteState(dest, in header, in state, out written));
    }

    private static void WriteBye(Span<byte> dest, uint sessionId, ulong counter, ushort msgId, ByeReason reason, out int written)
    {
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, sessionId, counter);
        var reliable = new ReliablePrefix(msgId, 0);
        var bye = new ByePayload(reason, ProtocolErrorCode.None);
        Assert.True(FrameWriter.TryWriteBye(dest, in header, in bye, reliable, out written));
    }

    private static Bytes16 MakeClientId(byte seed)
    {
        Span<byte> b = stackalloc byte[16];
        b.Fill(seed);
        Bytes16.TryFrom(b, out Bytes16 id);
        return id;
    }

    private sealed class FakeTransport : ITransport
    {
        private readonly byte[] _last = new byte[ProtocolConstants.MaxFrameSize];
        private int _lastLen;

        public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, 45821);

        public ReadOnlySpan<byte> LastSent => _last.AsSpan(0, _lastLen);

        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            frame.CopyTo(_last);
            _lastLen = frame.Length;
            return frame.Length;
        }

        public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) =>
            Task.CompletedTask;

        public void Dispose()
        {
        }
    }

    private sealed class NoAllocPad : IVirtualPad
    {
        public bool IsPlugged { get; private set; }
        public event Action<byte, byte>? Rumble { add { } remove { } }
        public PadResult Plug() { IsPlugged = true; return PadResult.Ok(); }
        public PadResult Submit(in PadState state) => IsPlugged ? PadResult.Ok() : PadResult.Fail(PadError.NotPlugged);
        public void Unplug() => IsPlugged = false;
        public void Dispose() => Unplug();
    }

    private sealed class CountingTransport : ITransport
    {
        public List<byte[]> SentFrames { get; } = new();
        public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, 45821);
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            SentFrames.Add(frame.ToArray());
            return frame.Length;
        }
        public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) => Task.CompletedTask;
        public void Dispose() { }
    }

    private sealed class FixedLoadMonitor(byte loadPct) : IHostLoadMonitor
    {
        public byte SampleLoadPct() => loadPct;
    }
}
#endif
