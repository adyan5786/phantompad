using System.Diagnostics;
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

#if DEV_INSECURE_LINK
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
#endif

        HsMsgPayload hsMsgIn = new(HsPattern.XX, 2, Enumerable.Range(0, 32).Select(i => (byte)i).ToArray());
        Assert.True(FrameWriter.TryWriteHsMsg(buf, h(MessageType.HsMsg, FrameFlags.Reliable), rel, hsMsgIn, out n));
        Assert.True(FrameReader.TryReadHeader(buf[..n], out FrameHeader prh, out p, out _));
        Assert.True(FrameReader.TryUnwrapReliable(prh, p, out _, out relOut, out body, out _));
        Assert.Equal(rel, relOut);
        Assert.True(FrameReader.TryReadHsMsg(body, out HsMsgPayload hsMsgOut, out _));
        Assert.Equal(hsMsgIn, hsMsgOut);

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

        KeyboardPayload kbIn = new(KeyboardAction.Tap, PcKeyCode.C, KeyboardModifiers.Ctrl | KeyboardModifiers.Shift);
        Assert.True(FrameWriter.TryWriteKeyboard(buf, h(MessageType.Keyboard, FrameFlags.Reliable), rel, kbIn, out n));
        Assert.True(FrameReader.TryReadKeyboardFrame(buf[..n], out prh, out relOut, out KeyboardPayload kbOut, out _));
        Assert.Equal(rel, relOut);
        Assert.Equal(kbIn, kbOut);

        MousePayload mouseIn = new(-120, 45, 120, -60, MouseButtons.Left | MouseButtons.Forward);
        Assert.True(FrameWriter.TryWriteMouse(buf, h(MessageType.Mouse), mouseIn, out n));
        Assert.True(FrameReader.TryReadMouseFrame(buf[..n], out prh, out MousePayload mouseOut, out _));
        Assert.Equal(mouseIn, mouseOut);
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
        for (int i = 0; i < 10_000; i++)
        {
            Assert.True(FrameWriter.TryWriteState(buffer, header, payload, out int written));
            Assert.True(FrameReader.TryReadStateFrame(buffer[..written], out _, out StatePayload warmup, out _));
            Assert.Equal(payload, warmup);
        }

        bool allOk = true;
        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 1000; i++)
        {
            if (!FrameWriter.TryWriteState(buffer, header, payload, out int written) ||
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
    public void KeyboardAndMouseEncodeAndDecode_AllocateZeroBytes()
    {
        Span<byte> kbBuf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize + ProtocolConstants.KeyboardBodySize];
        Span<byte> mouseBuf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.MousePayloadSize];
        FrameHeader kbHeader = new(1, MessageType.Keyboard, FrameFlags.Reliable, 0x12345678, 2);
        ReliablePrefix rel = new(5, 0, 0);
        KeyboardPayload kbPayload = new(KeyboardAction.Tap, PcKeyCode.C, KeyboardModifiers.Ctrl);
        FrameHeader mouseHeader = new(1, MessageType.Mouse, FrameFlags.None, 0x12345678, 3);
        MousePayload mousePayload = new(120, -45, 120, -60, MouseButtons.Left | MouseButtons.Middle);

        for (int i = 0; i < 10_000; i++)
        {
            Assert.True(FrameWriter.TryWriteKeyboard(kbBuf, kbHeader, rel, kbPayload, out int kn));
            Assert.True(FrameReader.TryReadKeyboardFrame(kbBuf[..kn], out _, out _, out KeyboardPayload kw, out _));
            Assert.Equal(kbPayload, kw);
            Assert.True(FrameWriter.TryWriteMouse(mouseBuf, mouseHeader, mousePayload, out int mn));
            Assert.True(FrameReader.TryReadMouseFrame(mouseBuf[..mn], out _, out MousePayload mw, out _));
            Assert.Equal(mousePayload, mw);
        }

        bool allOk = true;
        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 1000; i++)
        {
            if (!FrameWriter.TryWriteKeyboard(kbBuf, kbHeader, rel, kbPayload, out int kn) ||
                !FrameReader.TryReadKeyboardFrame(kbBuf[..kn], out _, out _, out KeyboardPayload kbOut, out _) ||
                kbOut != kbPayload ||
                !FrameWriter.TryWriteMouse(mouseBuf, mouseHeader, mousePayload, out int mn) ||
                !FrameReader.TryReadMouseFrame(mouseBuf[..mn], out _, out MousePayload mouseOut, out _) ||
                mouseOut != mousePayload)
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

    [Fact]
    public void MutatedValidFramesAndHsMsg_BoundedTimeAndAllocation_NeverThrow()
    {
        byte[][] corpus = BuildValidFrameCorpus();
        Random rng = new(20261211);
        byte[] work = new byte[2048];
        const int iterations = 5_000;

        // Warm up JIT.
        for (int i = 0; i < 10_000; i++)
        {
            int len = PrepareMutatedInput(rng, corpus, work);
            ExerciseZeroAllocReaders(work.AsSpan(0, len));
            _ = ProtocolVectorTests.TryParseFullFrame(work.AsSpan(0, len), out _);
        }

        Stopwatch sw = Stopwatch.StartNew();
        long beforeZero = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < iterations; i++)
        {
            int len = PrepareMutatedInput(rng, corpus, work);
            ExerciseZeroAllocReaders(work.AsSpan(0, len));
        }
        long zeroAlloc = GC.GetAllocatedBytesForCurrentThread() - beforeZero;

        long beforeFull = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < iterations; i++)
        {
            int len = PrepareMutatedInput(rng, corpus, work);
            _ = ProtocolVectorTests.TryParseFullFrame(work.AsSpan(0, len), out _);
        }
        long fullAlloc = GC.GetAllocatedBytesForCurrentThread() - beforeFull;
        sw.Stop();

        Assert.True(sw.Elapsed < TimeSpan.FromSeconds(5), $"Fuzz took {sw.Elapsed.TotalMilliseconds:F1} ms");
        Assert.Equal(0L, zeroAlloc);
        Assert.InRange(fullAlloc, 0L, iterations * 512L);
    }

    private static void ExerciseZeroAllocReaders(ReadOnlySpan<byte> slice)
    {
        _ = FrameReader.TryReadStreamLength(slice, out _, out _);
        _ = FrameReader.TryReadStreamFrame(slice, out _, out _, out _);
        _ = FrameReader.TryReadStateFrame(slice, out _, out _, out _);
        _ = FrameReader.TryReadEncryptedHeader(slice, out _, out _, out _, out _);
        if (FrameReader.TryReadHeader(slice, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _) &&
            FrameReader.TryUnwrapReliable(in hdr, payload, out _, out _, out ReadOnlySpan<byte> body, out _) &&
            hdr.Type == MessageType.HsMsg)
        {
            _ = FrameReader.TryReadHsMsgSpan(body, out _, out _, out _, out _);
        }
        _ = FrameReader.TryReadHsMsgSpan(slice, out _, out _, out _, out _);
    }

    private static int PrepareMutatedInput(Random rng, byte[][] corpus, byte[] work)
    {
        byte[] seed = corpus[rng.Next(corpus.Length)];
        int mode = rng.Next(4);
        if (mode == 0)
        {
            int len = rng.Next(0, work.Length + 1);
            rng.NextBytes(work.AsSpan(0, len));
            return len;
        }

        seed.CopyTo(work, 0);
        int lenOut = seed.Length;
        int flips = rng.Next(1, 5);
        for (int f = 0; f < flips; f++)
            work[rng.Next(lenOut)] ^= (byte)(1 << rng.Next(8));

        if (mode == 2)
            lenOut = rng.Next(0, lenOut);
        else if (mode == 3)
        {
            int extra = rng.Next(1, work.Length - lenOut + 1);
            rng.NextBytes(work.AsSpan(lenOut, extra));
            lenOut += extra;
        }

        return lenOut;
    }

    private static byte[][] BuildValidFrameCorpus()
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize + 2];
        var list = new List<byte[]>();
        FrameHeader H(MessageType t, FrameFlags f = FrameFlags.None) => new(1, t, f, 0x12345678, 7);
        var rel = new ReliablePrefix(1, 0);

        if (FrameWriter.TryWriteState(buf, H(MessageType.State), StatePayload.FromPadState(PadState.Neutral, PadButtons.None, 1), out int n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteAck(buf, H(MessageType.Ack), new AckPayload(1, 1, 1, 0, 0, 5, 0, 0), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWritePing(buf, H(MessageType.Ping), new PingPayload(42), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWritePong(buf, H(MessageType.Pong), new PongPayload(42, 43), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteBye(buf, H(MessageType.Bye, FrameFlags.Reliable), new ByePayload(ByeReason.User, ProtocolErrorCode.None), rel, out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteError(buf, H(MessageType.Error), new ErrorPayload(ProtocolErrorCode.Busy, 1, 1, 1, 1, 0, 0), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteHsMsg(buf, H(MessageType.HsMsg, FrameFlags.Reliable), rel, new HsMsgPayload(HsPattern.XX, 0, new byte[32]), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteHsMsg(buf, H(MessageType.HsMsg, FrameFlags.Reliable), rel, new HsMsgPayload(HsPattern.IK, 1, new byte[48]), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteDiscoverReq(buf, H(MessageType.DiscoverReq), new DiscoverReqPayload(1, 1, 0, 99), out n)) list.Add(buf[..n].ToArray());
        if (Bytes16.TryFrom(new byte[16], out Bytes16 id) && FrameWriter.TryWriteDiscoverResp(buf, H(MessageType.DiscoverResp), new DiscoverRespPayload(1, 1, 45821, 99, id, ProtocolCapabilities.Encrypt, false, "Host"), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteConfig(buf, H(MessageType.Config, FrameFlags.Reliable), rel, new ConfigPayload(125, 300, ConfigFeatures.Rumble), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteLayout(buf, H(MessageType.Layout, FrameFlags.Reliable), rel, new LayoutPayload(1, 0, 1, new byte[] { 1, 2, 3 }), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteRumble(buf, H(MessageType.Rumble), new RumblePayload(100, 200, 50), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteKeyboard(buf, H(MessageType.Keyboard, FrameFlags.Reliable), rel, new KeyboardPayload(KeyboardAction.Tap, PcKeyCode.A, KeyboardModifiers.Ctrl), out n)) list.Add(buf[..n].ToArray());
        if (FrameWriter.TryWriteMouse(buf, H(MessageType.Mouse), new MousePayload(10, -10, 120, 0, MouseButtons.Left), out n)) list.Add(buf[..n].ToArray());
        return list.ToArray();
    }
}
