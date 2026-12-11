using System.Buffers.Binary;
using System.Diagnostics;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using Torann;
using Xunit;

namespace PhantomPad.Core.Tests.Session;

public sealed class SecureSessionFuzzTests
{
    [Fact]
    public void HandshakeMessageParsing_RandomAndMutated_NeverThrowsHangsOrOverAllocates()
    {
        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostKp = SecureSession.GenerateStaticKeyPair();
        byte[][] validHsFrames = CaptureValidHandshakeFrames(phoneKp, hostKp);

        Random rng = new(20261211);
        byte[] work = new byte[2048];
        const int iterations = 1_000;

        // Warm up JIT and Noise paths before measuring.
        for (int i = 0; i < 10_000; i++)
        {
            using SecureSession s = CreateFreshSessionForStep(i % 5, phoneKp, hostKp);
            int len = PrepareMutatedHsInput(rng, validHsFrames, work);
            _ = s.TryReadHandshakeFrame(work.AsSpan(0, len), out _, out _);
            _ = s.TryReadHandshakeMessage((HsPattern)(i % 4), (byte)(i % 5), work.AsSpan(0, Math.Min(len, 600)), out _);
        }

        long parserAllocBytes = 0;
        Stopwatch sw = Stopwatch.StartNew();

        for (int i = 0; i < iterations; i++)
        {
            int step = i % 5;
            using SecureSession session = CreateFreshSessionForStep(step, phoneKp, hostKp);
            int len = PrepareMutatedHsInput(rng, validHsFrames, work);
            ReadOnlySpan<byte> slice = work.AsSpan(0, len);

            long before = GC.GetAllocatedBytesForCurrentThread();
            bool frameOk = session.TryReadHandshakeFrame(slice, out _, out _);
            bool msgOk = session.TryReadHandshakeMessage(
                step < 3 ? HsPattern.XX : HsPattern.IK,
                (byte)(step < 3 ? step : step - 3),
                slice[..Math.Min(len, 600)],
                out _);
            long after = GC.GetAllocatedBytesForCurrentThread();
            parserAllocBytes += Math.Max(0L, after - before);

            // Corrupted/random handshake messages must not establish unless a 1-bit flip hit an ignored byte in header-only?
            // Even if a mutated frame happened to be valid, it must never throw or hang.
            _ = (frameOk, msgOk);
        }

        sw.Stop();
        Assert.True(sw.Elapsed < TimeSpan.FromSeconds(5), $"Handshake fuzz took {sw.Elapsed.TotalMilliseconds:F1} ms");
        Assert.InRange(parserAllocBytes, 0L, iterations * 8192L);
    }

    [Fact]
    public void TryDecrypt_BothSides_RandomAndMutated_NeverThrowsHangsOrOverAllocates()
    {
        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostKp = SecureSession.GenerateStaticKeyPair();
        using KeyPair otherKp = SecureSession.GenerateStaticKeyPair();

        using SecureSession phone = SecureSession.CreateReconnectInitiator(phoneKp, hostKp.PublicKey, versionRange: ProtocolVersionRange.Current);
        using SecureSession host = SecureSession.CreateReconnectResponder(hostKp, new ReadOnlyMemory<byte>(phoneKp.PublicKey), sessionId: 0x13572468u, versionRange: ProtocolVersionRange.Current);
        CompleteIkHandshake(phone, host);

        using SecureSession otherPhone = SecureSession.CreatePairingInitiator(otherKp, sessionId: 0x13572468u);
        using SecureSession otherHost = SecureSession.CreatePairingResponder(hostKp);
        CompleteXxHandshake(otherPhone, otherHost);

        byte[] validPhoneToHost = EncryptSampleState(phone, phone.SessionId, counter: 1);
        byte[] validHostToPhone = EncryptSampleAck(host, host.SessionId, counter: 1);
        byte[] crossSessionPhone = EncryptSampleState(otherPhone, otherPhone.SessionId, counter: 1);
        byte[] crossSessionHost = EncryptSampleAck(otherHost, otherHost.SessionId, counter: 1);

        // Fresh authentic frames kept aside to prove replay windows are not poisoned.
        byte[] postFuzzPhoneToHost = EncryptSampleState(phone, phone.SessionId, counter: 2);
        byte[] postFuzzHostToPhone = EncryptSampleAck(host, host.SessionId, counter: 2);

        Random rng = new(20261211);
        byte[] work = new byte[2048];
        byte[] plainOut = new byte[ProtocolConstants.MaxFrameSize];
        const int iterations = 4_000;

        // Warm up JIT.
        for (int i = 0; i < 10_000; i++)
        {
            int len = PrepareMutatedEncryptedInput(rng, validPhoneToHost, crossSessionPhone, work);
            _ = host.TryDecrypt(work.AsSpan(0, len), plainOut, out _, out _);
            len = PrepareMutatedEncryptedInput(rng, validHostToPhone, crossSessionHost, work);
            _ = phone.TryDecrypt(work.AsSpan(0, len), plainOut, out _, out _);
        }

        Stopwatch sw = Stopwatch.StartNew();
        long before = GC.GetAllocatedBytesForCurrentThread();

        for (int i = 0; i < iterations; i++)
        {
            bool toHost = (i & 1) == 0;
            byte[] seed = toHost ? validPhoneToHost : validHostToPhone;
            byte[] cross = toHost ? crossSessionPhone : crossSessionHost;
            SecureSession receiver = toHost ? host : phone;

            int len = PrepareMutatedEncryptedInput(rng, seed, cross, work);
            int dstLen = (i % 17 == 0) ? rng.Next(0, ProtocolConstants.HeaderSize + 1) : plainOut.Length;
            bool ok = receiver.TryDecrypt(work.AsSpan(0, len), plainOut.AsSpan(0, dstLen), out _, out ProtocolErrorCode err);
            Assert.False(ok);
            Assert.NotEqual(ProtocolErrorCode.None, err);
        }

        long allocated = GC.GetAllocatedBytesForCurrentThread() - before;
        sw.Stop();

        Assert.True(sw.Elapsed < TimeSpan.FromSeconds(5), $"TryDecrypt fuzz took {sw.Elapsed.TotalMilliseconds:F1} ms");
        Assert.InRange(allocated, 0L, iterations * 4096L);

        Assert.True(host.TryDecrypt(postFuzzPhoneToHost, plainOut, out _, out ProtocolErrorCode postHostErr));
        Assert.Equal(ProtocolErrorCode.None, postHostErr);
        Assert.True(phone.TryDecrypt(postFuzzHostToPhone, plainOut, out _, out ProtocolErrorCode postPhoneErr));
        Assert.Equal(ProtocolErrorCode.None, postPhoneErr);
    }

    private static int PrepareMutatedHsInput(Random rng, byte[][] validFrames, byte[] work)
    {
        int mode = rng.Next(4);
        if (mode == 0)
        {
            int len = rng.Next(0, work.Length + 1);
            rng.NextBytes(work.AsSpan(0, len));
            return len;
        }

        byte[] seed = validFrames[rng.Next(validFrames.Length)];
        seed.CopyTo(work, 0);
        int lenOut = seed.Length;

        int flips = rng.Next(1, 5);
        for (int f = 0; f < flips; f++)
            work[rng.Next(lenOut)] ^= (byte)(1 << rng.Next(8));

        if (mode == 2)
            lenOut = rng.Next(0, lenOut);
        else if (mode == 3)
        {
            int extra = rng.Next(1, 600);
            rng.NextBytes(work.AsSpan(lenOut, extra));
            lenOut += extra;
        }

        return lenOut;
    }

    private static int PrepareMutatedEncryptedInput(Random rng, byte[] validSeed, byte[] crossSeed, byte[] work)
    {
        int mode = rng.Next(6);
        if (mode == 0)
        {
            int len = rng.Next(0, work.Length + 1);
            rng.NextBytes(work.AsSpan(0, len));
            return len;
        }

        byte[] seed = mode == 5 ? crossSeed : validSeed;
        seed.CopyTo(work, 0);
        int lenOut = seed.Length;

        if (mode == 1)
        {
            // Flip at least one authenticated byte (header, ciphertext, or tag).
            int pos = rng.Next(lenOut);
            work[pos] ^= (byte)(1 << rng.Next(8));
        }
        else if (mode == 2)
        {
            // Corrupt counter to 0, ulong.MaxValue, or ahead of window.
            ulong badCounter = rng.Next(3) switch
            {
                0 => 0UL,
                1 => ulong.MaxValue,
                _ => 999999UL,
            };
            BinaryPrimitives.WriteUInt64LittleEndian(work.AsSpan(9, 8), badCounter);
        }
        else if (mode == 3)
        {
            lenOut = rng.Next(0, lenOut);
        }
        else if (mode == 4)
        {
            int extra = rng.Next(1, 600);
            rng.NextBytes(work.AsSpan(lenOut, extra));
            lenOut += extra;
        }

        return lenOut;
    }

    private static SecureSession CreateFreshSessionForStep(int step, KeyPair phoneKp, KeyPair hostKp)
    {
        Span<byte> tmp = stackalloc byte[ProtocolConstants.MaxFrameSize];
        switch (step)
        {
            case 0: // XX responder expecting msg 0
                return SecureSession.CreatePairingResponder(hostKp);
            case 1: // XX initiator expecting msg 1
            {
                SecureSession init = SecureSession.CreatePairingInitiator(phoneKp, sessionId: 1u);
                Assert.True(init.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, tmp, out _, out _));
                return init;
            }
            case 2: // XX responder expecting msg 2
            {
                using SecureSession init = SecureSession.CreatePairingInitiator(phoneKp, sessionId: 1u);
                SecureSession resp = SecureSession.CreatePairingResponder(hostKp);
                Assert.True(init.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, tmp, out int w, out _));
                Assert.True(resp.TryReadHandshakeFrame(tmp[..w], out _, out _));
                Assert.True(resp.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, tmp, out _, out _));
                return resp;
            }
            case 3: // IK responder expecting msg 0
                return SecureSession.CreateReconnectResponder(hostKp, new ReadOnlyMemory<byte>(phoneKp.PublicKey), sessionId: 2u, versionRange: ProtocolVersionRange.Current);
            default: // IK initiator expecting msg 1
            {
                SecureSession init = SecureSession.CreateReconnectInitiator(phoneKp, hostKp.PublicKey, versionRange: ProtocolVersionRange.Current);
                Assert.True(init.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, tmp, out _, out _));
                return init;
            }
        }
    }

    private static byte[][] CaptureValidHandshakeFrames(KeyPair phoneKp, KeyPair hostKp)
    {
        var frames = new List<byte[]>(5);
        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];

        using (SecureSession xxI = SecureSession.CreatePairingInitiator(phoneKp, sessionId: 11u))
        using (SecureSession xxR = SecureSession.CreatePairingResponder(hostKp))
        {
            Assert.True(xxI.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w0, out _));
            frames.Add(buf[..w0].ToArray());
            Assert.True(xxR.TryReadHandshakeFrame(buf[..w0], out _, out _));

            Assert.True(xxR.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w1, out _));
            frames.Add(buf[..w1].ToArray());
            Assert.True(xxI.TryReadHandshakeFrame(buf[..w1], out _, out _));

            Assert.True(xxI.TryWriteHandshakeFrame(new ReliablePrefix(2, 0), 2, buf, out int w2, out _));
            frames.Add(buf[..w2].ToArray());
        }

        using (SecureSession ikI = SecureSession.CreateReconnectInitiator(phoneKp, hostKp.PublicKey, versionRange: ProtocolVersionRange.Current))
        using (SecureSession ikR = SecureSession.CreateReconnectResponder(hostKp, new ReadOnlyMemory<byte>(phoneKp.PublicKey), sessionId: 22u, versionRange: ProtocolVersionRange.Current))
        {
            Assert.True(ikI.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w0, out _));
            frames.Add(buf[..w0].ToArray());
            Assert.True(ikR.TryReadHandshakeFrame(buf[..w0], out _, out _));

            Assert.True(ikR.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w1, out _));
            frames.Add(buf[..w1].ToArray());
        }

        return frames.ToArray();
    }

    private static void CompleteIkHandshake(SecureSession phone, SecureSession host)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w0, out _));
        Assert.True(host.TryReadHandshakeFrame(buf[..w0], out _, out _));
        Assert.True(host.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w1, out _));
        Assert.True(phone.TryReadHandshakeFrame(buf[..w1], out _, out _));
    }

    private static void CompleteXxHandshake(SecureSession phone, SecureSession host)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w0, out _));
        Assert.True(host.TryReadHandshakeFrame(buf[..w0], out _, out _));
        Assert.True(host.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int w1, out _));
        Assert.True(phone.TryReadHandshakeFrame(buf[..w1], out _, out _));
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(2, 0), 2, buf, out int w2, out _));
        Assert.True(host.TryReadHandshakeFrame(buf[..w2], out _, out _));
    }

    private static byte[] EncryptSampleState(SecureSession sender, uint sid, ulong counter)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        FrameHeader hdr = new(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, sid, counter);
        StatePayload state = StatePayload.FromPadState(PadState.Neutral with { Buttons = PadButtons.A }, PadButtons.A, 123456);
        Assert.True(FrameWriter.TryWriteState(plain, hdr, state, out int pLen));
        Assert.True(sender.Encrypt(plain[..pLen], enc, out int eLen, out _));
        return enc[..eLen].ToArray();
    }

    private static byte[] EncryptSampleAck(SecureSession sender, uint sid, ulong counter)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        FrameHeader hdr = new(ProtocolConstants.Version1, MessageType.Ack, FrameFlags.None, sid, counter);
        AckPayload ack = new(1, 123456, 1, 0, 0, 10, 0, 0);
        Assert.True(FrameWriter.TryWriteAck(plain, hdr, ack, out int pLen));
        Assert.True(sender.Encrypt(plain[..pLen], enc, out int eLen, out _));
        return enc[..eLen].ToArray();
    }
}
