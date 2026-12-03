using System.Text;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using Xunit;

namespace PhantomPad.Core.Tests.Protocol;

public sealed class FrameFuzzAndRoundTripTests
{
    [Fact]
    public void AllMessageTypes_RoundTripEquality()
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(Bytes16.TryFrom([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16], out Bytes16 b16a));
        Assert.True(Bytes16.TryFrom([16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1], out Bytes16 b16b));
        Assert.True(Bytes32.TryFrom(Enumerable.Range(0, 32).Select(i => (byte)i).ToArray(), out Bytes32 b32a));
        Assert.True(Bytes32.TryFrom(Enumerable.Range(100, 32).Select(i => (byte)i).ToArray(), out Bytes32 b32b));

        FrameHeader h(MessageType t, FrameFlags f = FrameFlags.None) => new(1, t, f, 0xCAFEBABE, 99);
        ReliablePrefix rel = new(42, 2, 0);

        StatePayload stateIn = StatePayload.FromPadState(
            new PadState(PadButtons.A | PadButtons.Guide, -12345, 32767, 500, -32768, 255, 1),
            PadButtons.Start,
            1234567890UL);
        Assert.True(FrameWriter.TryWriteState(buf, h(MessageType.State, FrameFlags.AckReq), stateIn, out int n));
        Assert.True(FrameReader.TryReadStateFrame(buf[..n], out FrameHeader sh, out StatePayload stateOut, out _));
        Assert.Equal(h(MessageType.State, FrameFlags.AckReq), sh);
        Assert.Equal(stateIn, stateOut);

        AckPayload ackIn = new(77, 88888, 100, 2, 1, 45, 3, 9);
        Assert.True(FrameWriter.TryWriteAck(buf, h(MessageType.Ack), ackIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out ReadOnlySpan<byte> p, out _));
        Assert.True(FrameReader.TryReadAck(p, out AckPayload ackOut, out _));
        Assert.Equal(ackIn, ackOut);

        PingPayload pingIn = new(999999);
        Assert.True(FrameWriter.TryWritePing(buf, h(MessageType.Ping, FrameFlags.AckReq), pingIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadPing(p, out PingPayload pingOut, out _));
        Assert.Equal(pingIn, pingOut);

        PongPayload pongIn = new(999999, 1000500);
        Assert.True(FrameWriter.TryWritePong(buf, h(MessageType.Pong), pongIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadPong(p, out PongPayload pongOut, out _));
        Assert.Equal(pongIn, pongOut);

        ByePayload byeIn = new(ByeReason.Error, ProtocolErrorCode.Timeout, 0);
        Assert.True(FrameWriter.TryWriteBye(buf, h(MessageType.Bye), byeIn, null, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out FrameHeader bh, out p, out _));
        Assert.True(FrameReader.TryUnwrapReliable(bh, p, out bool hasRel, out _, out ReadOnlySpan<byte> body, out _));
        Assert.False(hasRel);
        Assert.True(FrameReader.TryReadBye(body, out ByePayload byeOut, out _));
        Assert.Equal(byeIn, byeOut);

        Assert.True(FrameWriter.TryWriteBye(buf, h(MessageType.Bye, FrameFlags.Reliable), byeIn, rel, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out bh, out p, out _));
        Assert.True(FrameReader.TryUnwrapReliable(bh, p, out hasRel, out ReliablePrefix relOut, out body, out _));
        Assert.True(hasRel);
        Assert.Equal(rel, relOut);
        Assert.True(FrameReader.TryReadBye(body, out byeOut, out _));
        Assert.Equal(byeIn, byeOut);

        ErrorPayload errIn = new(ProtocolErrorCode.Busy, 0x40, 1, 1, 1, 7, 123);
        Assert.True(FrameWriter.TryWriteError(buf, h(MessageType.Error), errIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadError(p, out ErrorPayload errOut, out _));
        Assert.Equal(errIn, errOut);

        HelloPayload helloIn = new(1, 1, ProtocolCapabilities.Encrypt | ProtocolCapabilities.Rumble, b16a, b16b, 120);
        Assert.True(FrameWriter.TryWriteHello(buf, h(MessageType.Hello, FrameFlags.AckReq), helloIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadHello(p, out HelloPayload helloOut, out _));
        Assert.Equal(helloIn, helloOut);

        HelloAckPayload helloAckIn = new(1, 1, 1, true, ProtocolCapabilities.Rumble, 120, b16b, b16a);
        Assert.True(FrameWriter.TryWriteHelloAck(buf, h(MessageType.HelloAck), helloAckIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadHelloAck(p, out HelloAckPayload helloAckOut, out _));
        Assert.Equal(helloAckIn, helloAckOut);

        PairReqPayload pairReqIn = new(PairMethod.Pin, 0, b32a, "MyPhone-UTF8-\u00E9");
        Assert.True(FrameWriter.TryWritePairReq(buf, h(MessageType.PairReq, FrameFlags.Reliable), rel, pairReqIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out FrameHeader prh, out p, out _));
        Assert.True(FrameReader.TryUnwrapReliable(prh, p, out _, out relOut, out body, out _));
        Assert.Equal(rel, relOut);
        Assert.True(FrameReader.TryReadPairReq(body, out PairReqPayload pairReqOut, out _));
        Assert.Equal(pairReqIn, pairReqOut);

        PairRespPayload pairRespIn = new(PairStatus.Paired, b32a, b32b);
        Assert.True(FrameWriter.TryWritePairResp(buf, h(MessageType.PairResp, FrameFlags.Reliable), rel, pairRespIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out prh, out p, out _));
        Assert.True(FrameReader.TryUnwrapReliable(prh, p, out _, out relOut, out body, out _));
        Assert.Equal(rel, relOut);
        Assert.True(FrameReader.TryReadPairResp(body, out PairRespPayload pairRespOut, out _));
        Assert.Equal(pairRespIn, pairRespOut);

        DiscoverReqPayload dReqIn = new(1, 1, 0, 0xDEADBEEF);
        Assert.True(FrameWriter.TryWriteDiscoverReq(buf, h(MessageType.DiscoverReq), dReqIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadDiscoverReq(p, out DiscoverReqPayload dReqOut, out _));
        Assert.Equal(dReqIn, dReqOut);

        DiscoverRespPayload dRespIn = new(1, 1, 45821, 0xDEADBEEF, b16a, ProtocolCapabilities.Encrypt, true, "Desktop-Host");
        Assert.True(FrameWriter.TryWriteDiscoverResp(buf, h(MessageType.DiscoverResp), dRespIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadDiscoverResp(p, out DiscoverRespPayload dRespOut, out _));
        Assert.Equal(dRespIn, dRespOut);

        ConfigPayload cfgIn = new(240, 60, ConfigFeatures.Rumble | ConfigFeatures.Motion);
        Assert.True(FrameWriter.TryWriteConfig(buf, h(MessageType.Config, FrameFlags.Reliable), rel, cfgIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out prh, out p, out _));
        Assert.True(FrameReader.TryUnwrapReliable(prh, p, out _, out relOut, out body, out _));
        Assert.Equal(rel, relOut);
        Assert.True(FrameReader.TryReadConfig(body, out ConfigPayload cfgOut, out _));
        Assert.Equal(cfgIn, cfgOut);

        LayoutPayload layoutIn = new(0x12345678, 1, 3, Encoding.UTF8.GetBytes("{\"btn\":\"A\"}"));
        Assert.True(FrameWriter.TryWriteLayout(buf, h(MessageType.Layout, FrameFlags.Reliable), rel, layoutIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out prh, out p, out _));
        Assert.True(FrameReader.TryUnwrapReliable(prh, p, out _, out relOut, out body, out _));
        Assert.Equal(rel, relOut);
        Assert.True(FrameReader.TryReadLayout(body, out LayoutPayload layoutOut, out _));
        Assert.Equal(layoutIn, layoutOut);

        RumblePayload rumbleIn = new(50000, 12000, 300);
        Assert.True(FrameWriter.TryWriteRumble(buf, h(MessageType.Rumble), rumbleIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out _, out p, out _));
        Assert.True(FrameReader.TryReadRumble(p, out RumblePayload rumbleOut, out _));
        Assert.Equal(rumbleIn, rumbleOut);
    }

    [Fact]
    public void RandomBuffers_TenThousandUpToTwoKilobytes_NeverThrowAndNeverReadOutOfBounds()
    {
        Random rng = new(20261204);
        byte[] buffer = new byte[2048];

        for (int i = 0; i < 10_000; i++)
        {
            int len = rng.Next(0, buffer.Length + 1);
            Span<byte> slice = buffer.AsSpan(0, len);
            rng.NextBytes(slice);

            _ = FrameReader.TryReadStreamLength(slice, out _, out _);
            _ = FrameReader.TryReadStreamFrame(slice, out _, out _, out _);
            _ = FrameReader.TryReadStateFrame(slice, out _, out _, out _);
            _ = FrameReader.TryReadEncryptedHeader(slice, out _, out _, out _, out _);
            _ = ProtocolVectorTests.TryParseFullFrame(slice, out _);
        }
    }

    [Fact]
    public void StateEncodeAndDecode_AllocateZeroBytes()
    {
        Span<byte> buffer = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        FrameHeader header = new(1, MessageType.State, FrameFlags.AckReq, 0x12345678, 1);
        StatePayload payload = StatePayload.FromPadState(
            new PadState(PadButtons.A | PadButtons.RB, -1000, 2000, -3000, 4000, 100, 200),
            PadButtons.A,
            500_000);

        // Warm up JIT before measuring allocations.
        Assert.True(FrameWriter.TryWriteState(buffer, header, payload, out int written));
        Assert.True(FrameReader.TryReadStateFrame(buffer[..written], out _, out StatePayload warmup, out _));
        Assert.Equal(payload, warmup);

        bool allOk = true;
        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 1000; i++)
        {
            if (!FrameWriter.TryWriteState(buffer, header, payload, out written) ||
                !FrameReader.TryReadStateFrame(buffer[..written], out _, out StatePayload decoded, out _) ||
                decoded != payload)
            {
                allOk = false;
                break;
            }
        }
        long after = GC.GetAllocatedBytesForCurrentThread();

        Assert.True(allOk);
        Assert.Equal(0, after - before);
    }

    [Fact]
    public void ReservedBitsAndBoundaryChecks_AreEnforcedWithoutThrowing()
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        FrameHeader headerWithHighFlags = new(1, MessageType.Ping, (FrameFlags)0xFC, 1, 1);
        Assert.True(FrameWriter.TryWritePing(buf, headerWithHighFlags, new PingPayload(42), out int n));
        Assert.Equal((byte)FrameFlags.AckReq, buf[4]);
        buf[4] = 0xFF;
        Assert.True(FrameReader.TryReadHeader(buf[..n], out FrameHeader parsedHeader, out _, out _));
        Assert.Equal(FrameFlags.Encrypted | FrameFlags.Reliable | FrameFlags.AckReq, parsedHeader.Flags);

        // Bit 15 in buttons/latch masked out on write and receive.
        StatePayload rawState = new((PadButtons)0x8001, (PadButtons)0x8002, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1);
        Assert.True(FrameWriter.TryWriteState(buf, new FrameHeader(1, MessageType.State, FrameFlags.None, 1, 1), rawState, out n));
        buf[ProtocolConstants.HeaderSize + 1] |= 0x80;
        buf[ProtocolConstants.HeaderSize + 3] |= 0x80;
        Assert.True(FrameReader.TryReadStateFrame(buf[..n], out _, out StatePayload maskedState, out _));
        Assert.Equal(PadButtons.A, maskedState.Buttons);
        Assert.Equal(PadButtons.B, maskedState.Latch);

        // Small destination buffers are rejected cleanly.
        Assert.False(FrameWriter.TryWriteHeader(buf[..16], new FrameHeader(1, MessageType.Ping, FrameFlags.None, 0, 0), out _));
        Assert.False(FrameWriter.TryWriteState(buf[..52], new FrameHeader(1, MessageType.State, FrameFlags.None, 0, 0), rawState, out _));
        Assert.False(FrameWriter.TryWriteReliablePrefix(buf[..4], new ReliablePrefix(0, 0), out _));
        Assert.False(FrameWriter.TryWriteConfig(buf, new FrameHeader(1, MessageType.Config, FrameFlags.Reliable, 1, 1), new ReliablePrefix(1, 0), new ConfigPayload(0, 0, ConfigFeatures.None), out _));
        Assert.False(FrameWriter.TryWriteConfig(buf, new FrameHeader(1, MessageType.Config, FrameFlags.Reliable, 1, 1), new ReliablePrefix(1, 0), new ConfigPayload(1001, 0, ConfigFeatures.None), out _));

        // Encrypted header rejects counter == 0 as ReplayDetected.
        FrameHeader encZeroCounter = new(1, MessageType.State, FrameFlags.Encrypted, 1, 0);
        Assert.True(FrameWriter.TryWriteHeader(buf, encZeroCounter, out _));
        Assert.False(FrameReader.TryReadEncryptedHeader(buf[..(ProtocolConstants.HeaderSize + ProtocolConstants.AeadTagSize)], out _, out _, out _, out ProtocolErrorCode encErr));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, encErr);
    }
}
