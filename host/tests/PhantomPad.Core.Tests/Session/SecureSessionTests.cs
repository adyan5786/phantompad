using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text.Json;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Protocol;
using Torann;
using Xunit;
using Xunit.Abstractions;

namespace PhantomPad.Core.Tests.Session;

public sealed class SecureSessionTests(ITestOutputHelper output)
{
    [Fact]
    public void Handshake_XX_PairingSuccess_DerivesMatchingHashAnd6DigitCode_AndEncryptsBidirectionally()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();

        using SecureSession phone = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 0x11223344u);
        using SecureSession host = SecureSession.CreatePairingResponder(hostStatic);

        CompleteHandshake(phone, host);

        Assert.True(phone.IsEstablished);
        Assert.True(host.IsEstablished);
        Assert.Equal(0x11223344u, phone.SessionId);
        Assert.Equal(0x11223344u, host.SessionId);
        Assert.Equal(32, phone.HandshakeHash.Length);
        Assert.True(phone.HandshakeHash.SequenceEqual(host.HandshakeHash));
        Assert.NotNull(phone.ComparisonCode);
        Assert.Equal(6, phone.ComparisonCode!.Length);
        Assert.Equal(phone.ComparisonCode, host.ComparisonCode);
        Assert.True(phone.RemoteStaticPublicKey.SequenceEqual(hostStatic.PublicKey));
        Assert.True(host.RemoteStaticPublicKey.SequenceEqual(phoneStatic.PublicKey));

        AssertRoundTripStateAndAck(phone, host);
    }

    [Fact]
    public void Handshake_IK_ReconnectSuccess_CarriesSessionIdAndEncryptsBidirectionally()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();

        using SecureSession phone = SecureSession.CreateReconnectInitiator(phoneStatic, hostStatic.PublicKey);
        using SecureSession host = SecureSession.CreateReconnectResponder(
            hostStatic,
            new ReadOnlyMemory<byte>(phoneStatic.PublicKey),
            sessionId: 0xAABBCCDDu);

        CompleteHandshake(phone, host);

        Assert.True(phone.IsEstablished);
        Assert.True(host.IsEstablished);
        Assert.Equal(0xAABBCCDDu, phone.SessionId);
        Assert.Equal(0xAABBCCDDu, host.SessionId);
        Assert.Null(phone.ComparisonCode);
        Assert.Null(host.ComparisonCode);
        Assert.True(phone.HandshakeHash.SequenceEqual(host.HandshakeHash));
        Assert.True(host.RemoteStaticPublicKey.SequenceEqual(phoneStatic.PublicKey));

        AssertRoundTripStateAndAck(phone, host);
    }

    [Fact]
    public void Handshake_IK_VersionNegotiation_SelectsHighestOverlap_AndRejectsMismatch()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();

        using (SecureSession phone = SecureSession.CreateReconnectInitiator(phoneStatic, hostStatic.PublicKey, versionRange: new ProtocolVersionRange(1, 2)))
        using (SecureSession host = SecureSession.CreateReconnectResponder(hostStatic, new ReadOnlyMemory<byte>(phoneStatic.PublicKey), sessionId: 0x55667788u, versionRange: new ProtocolVersionRange(1, 1)))
        {
            CompleteHandshake(phone, host);
            Assert.Equal((byte)1, phone.NegotiatedVersion);
            Assert.Equal((byte)1, host.NegotiatedVersion);
        }

        using (SecureSession v2Phone = SecureSession.CreateReconnectInitiator(phoneStatic, hostStatic.PublicKey, versionRange: new ProtocolVersionRange(2, 3)))
        using (SecureSession v1Host = SecureSession.CreateReconnectResponder(hostStatic, new ReadOnlyMemory<byte>(phoneStatic.PublicKey), sessionId: 12u, versionRange: new ProtocolVersionRange(1, 1)))
        {
            Span<byte> frame = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Assert.True(v2Phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, frame, out int written, out _));
            Assert.False(v1Host.TryReadHandshakeFrame(frame[..written], out _, out ProtocolErrorCode err));
            Assert.Equal(ProtocolErrorCode.UnsupportedVersion, err);
            Assert.Equal(new ProtocolVersionRange(2, 3), v1Host.PeerVersionRange);
        }
    }

    [Fact]
    public void NoiseHandshakeVector_ReproducesXxAndIkAndTransportBytesExactly()
    {
        using JsonDocument doc = JsonDocument.Parse(File.ReadAllText(RepoPathHelper.GetVectorFilePath("noise-handshake.json")));
        JsonElement root = doc.RootElement;
        JsonElement keys = root.GetProperty("keys");

        byte[] iPriv = Convert.FromHexString(keys.GetProperty("initiatorStaticPrivateHex").GetString()!);
        byte[] rPriv = Convert.FromHexString(keys.GetProperty("responderStaticPrivateHex").GetString()!);
        byte[] iEph = Convert.FromHexString(keys.GetProperty("initiatorEphemeralPrivateHex").GetString()!);
        byte[] rEph = Convert.FromHexString(keys.GetProperty("responderEphemeralPrivateHex").GetString()!);

        using KeyPair iKp = SecureSession.CreateStaticKeyPair(iPriv);
        using KeyPair rKp = SecureSession.CreateStaticKeyPair(rPriv);

        Assert.Equal(keys.GetProperty("initiatorStaticPublicHex").GetString()!, Convert.ToHexString(iKp.PublicKey).ToLowerInvariant());
        Assert.Equal(keys.GetProperty("responderStaticPublicHex").GetString()!, Convert.ToHexString(rKp.PublicKey).ToLowerInvariant());

        // 1. Verify XX deterministic vector
        JsonElement xx = root.GetProperty("xx");
        uint xxSid = xx.GetProperty("sessionId").GetUInt32();
        using SecureSession xxI = SecureSession.CreatePairingInitiator(iKp, xxSid);
        using SecureSession xxR = SecureSession.CreatePairingResponder(rKp);
        xxI.SetFixedEphemeralForTesting(iEph);
        xxR.SetFixedEphemeralForTesting(rEph);

        VerifyHandshakeVector(xx, xxI, xxR);
        Assert.Equal(xx.GetProperty("comparisonCode").GetString(), xxI.ComparisonCode);
        Assert.Equal(xx.GetProperty("comparisonCode").GetString(), xxR.ComparisonCode);
        VerifyTransportVector(xx.GetProperty("transportFrames"), xxI, xxR);

        // 2. Verify IK deterministic vector
        JsonElement ik = root.GetProperty("ik");
        uint ikSid = ik.GetProperty("sessionId").GetUInt32();
        using SecureSession ikI = SecureSession.CreateReconnectInitiator(iKp, rKp.PublicKey);
        using SecureSession ikR = SecureSession.CreateReconnectResponder(rKp, new ReadOnlyMemory<byte>(iKp.PublicKey), ikSid);
        ikI.SetFixedEphemeralForTesting(iEph);
        ikR.SetFixedEphemeralForTesting(rEph);

        VerifyHandshakeVector(ik, ikI, ikR);
        VerifyTransportVector(ik.GetProperty("transportFrames"), ikI, ikR);
    }

    [Fact]
    public void WrongKey_RejectedInHandshakeAndTransport()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair wrongStatic = SecureSession.GenerateStaticKeyPair();

        // 1. IK initiator encrypts to wrong host static key -> responder AEAD fails
        using (SecureSession badPhone = SecureSession.CreateReconnectInitiator(phoneStatic, wrongStatic.PublicKey))
        using (SecureSession host = SecureSession.CreateReconnectResponder(hostStatic, new ReadOnlyMemory<byte>(phoneStatic.PublicKey), sessionId: 10u))
        {
            Span<byte> frame = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Assert.True(badPhone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, frame, out int written, out _));
            Assert.False(host.TryReadHandshakeFrame(frame[..written], out _, out ProtocolErrorCode err));
            Assert.Equal(ProtocolErrorCode.AuthFailed, err);
            Assert.True(host.IsFailed);
            Assert.False(host.IsEstablished);
        }

        // 2. IK initiator uses an untrusted client static key -> responder validator rejects
        using (SecureSession roguePhone = SecureSession.CreateReconnectInitiator(wrongStatic, hostStatic.PublicKey))
        using (SecureSession host = SecureSession.CreateReconnectResponder(hostStatic, new ReadOnlyMemory<byte>(phoneStatic.PublicKey), sessionId: 11u))
        {
            Span<byte> frame = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Assert.True(roguePhone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, frame, out int written, out _));
            Assert.False(host.TryReadHandshakeFrame(frame[..written], out _, out ProtocolErrorCode err));
            Assert.Equal(ProtocolErrorCode.AuthFailed, err);
            Assert.True(host.IsFailed);
            Assert.False(host.IsEstablished);
        }

        // 3. Transport frame encrypted under Session A rejected by Session B with same SessionId
        using SecureSession aInit = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 99u);
        using SecureSession aResp = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(aInit, aResp);

        using SecureSession bInit = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 99u);
        using SecureSession bResp = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(bInit, bResp);

        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> dec = stackalloc byte[ProtocolConstants.MaxFrameSize];
        int plainLen = WriteTestState(plain, sessionId: 99u, counter: 1);
        Assert.True(aInit.Encrypt(plain[..plainLen], enc, out int encLen, out _));

        Assert.False(bResp.TryDecrypt(enc[..encLen], dec, out _, out ProtocolErrorCode decErr));
        Assert.Equal(ProtocolErrorCode.AuthFailed, decErr);
    }

    [Fact]
    public void TamperedHeaderOrPayload_RejectedWithAuthFailed_WithoutAdvancingReplayWindow()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();
        using SecureSession phone = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 0x42424242u);
        using SecureSession host = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(phone, host);

        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> tampered = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> dec = stackalloc byte[ProtocolConstants.MaxFrameSize];

        int plainLen = WriteTestState(plain, phone.SessionId, counter: 5);
        Assert.True(phone.Encrypt(plain[..plainLen], enc, out int encLen, out _));

        // Flip AckReq flag bit in header (proves header is authenticated as AAD)
        enc[..encLen].CopyTo(tampered);
        tampered[4] ^= (byte)FrameFlags.AckReq;
        Assert.False(host.TryDecrypt(tampered[..encLen], dec, out _, out ProtocolErrorCode err));
        Assert.Equal(ProtocolErrorCode.AuthFailed, err);

        // Tamper counter in header to an unseen counter ahead of window
        enc[..encLen].CopyTo(tampered);
        BinaryPrimitives.WriteUInt64LittleEndian(tampered.Slice(9, 8), 5000UL);
        Assert.False(host.TryDecrypt(tampered[..encLen], dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.AuthFailed, err);

        // Tamper ciphertext payload
        enc[..encLen].CopyTo(tampered);
        tampered[ProtocolConstants.HeaderSize] ^= 0x01;
        Assert.False(host.TryDecrypt(tampered[..encLen], dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.AuthFailed, err);

        // Tamper AEAD tag
        enc[..encLen].CopyTo(tampered);
        tampered[encLen - 1] ^= 0x80;
        Assert.False(host.TryDecrypt(tampered[..encLen], dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.AuthFailed, err);

        // Tamper SessionId in header
        enc[..encLen].CopyTo(tampered);
        tampered[5] ^= 0x01;
        Assert.False(host.TryDecrypt(tampered[..encLen], dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.InvalidSession, err);

        // Missing ENC flag
        enc[..encLen].CopyTo(tampered);
        tampered[4] &= unchecked((byte)~FrameFlags.Encrypted);
        Assert.False(host.TryDecrypt(tampered[..encLen], dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.MalformedFrame, err);

        // Original authentic packet at counter=5 MUST still succeed (replay window was NOT poisoned)
        Assert.True(host.TryDecrypt(enc[..encLen], dec, out int decLen, out err));
        Assert.Equal(ProtocolErrorCode.None, err);
        Assert.Equal(plainLen, decLen);
        Assert.True(plain[..plainLen].SequenceEqual(dec[..decLen]));
    }

    [Fact]
    public void Replay_RejectedWithReplayDetected()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();
        using SecureSession phone = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 7u);
        using SecureSession host = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(phone, host);

        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> dec = stackalloc byte[ProtocolConstants.MaxFrameSize];

        int plainLen = WriteTestState(plain, phone.SessionId, counter: 1);
        Assert.True(phone.Encrypt(plain[..plainLen], enc, out int encLen, out _));
        Assert.True(host.TryDecrypt(enc[..encLen], dec, out _, out _));

        // Replaying counter 1 fails
        Assert.False(host.TryDecrypt(enc[..encLen], dec, out _, out ProtocolErrorCode err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);

        // Encrypt cannot reuse counter 1
        Assert.False(phone.Encrypt(plain[..plainLen], enc, out _, out err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);

        // Counter 0 on encrypted wire frame is rejected
        Span<byte> zeroCounterEnc = stackalloc byte[encLen];
        enc[..encLen].CopyTo(zeroCounterEnc);
        BinaryPrimitives.WriteUInt64LittleEndian(zeroCounterEnc.Slice(9, 8), 0UL);
        Assert.False(host.TryDecrypt(zeroCounterEnc, dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);
    }

    [Fact]
    public void ReorderWithin64EntryWindow_Accepted_OutsideWindow_Rejected()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();
        using SecureSession phone = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 88u);
        using SecureSession host = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(phone, host);

        byte[][] packets = new byte[71][];
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> dec = stackalloc byte[ProtocolConstants.MaxFrameSize];

        for (ulong c = 1; c <= 70; c++)
        {
            int plainLen = WriteTestState(plain, phone.SessionId, c);
            Assert.True(phone.Encrypt(plain[..plainLen], enc, out int encLen, out _));
            packets[c] = enc[..encLen].ToArray();
        }

        // Accept 1, then jump to 64 (window covers [1..64])
        Assert.True(host.TryDecrypt(packets[1], dec, out _, out _));
        Assert.True(host.TryDecrypt(packets[64], dec, out _, out _));

        // Reorder within window: 63, 32, 2 all accepted once
        Assert.True(host.TryDecrypt(packets[63], dec, out _, out _));
        Assert.True(host.TryDecrypt(packets[32], dec, out _, out _));
        Assert.True(host.TryDecrypt(packets[2], dec, out _, out _));

        // Duplicate 2 rejected
        Assert.False(host.TryDecrypt(packets[2], dec, out _, out ProtocolErrorCode err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);

        // Advance to 70 -> window is now [7..70]
        Assert.True(host.TryDecrypt(packets[70], dec, out _, out _));

        // Boundary: 7 (diff = 63) is inside 64-entry window -> accepted once, then rejected
        Assert.True(host.TryDecrypt(packets[7], dec, out _, out _));
        Assert.False(host.TryDecrypt(packets[7], dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);

        // Outside window: 6 (diff = 64) -> rejected
        Assert.False(host.TryDecrypt(packets[6], dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);
    }

    [Fact]
    public void CounterExhaustion_HandledCleanlyOnSendAndReceive()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();
        using SecureSession phone = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 55u);
        using SecureSession host = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(phone, host);

        phone.SetTxCounterForTesting(ulong.MaxValue - 2);

        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> dec = stackalloc byte[ProtocolConstants.MaxFrameSize];

        // Last valid counter (ulong.MaxValue - 1) succeeds
        int plainLen = WriteTestState(plain, phone.SessionId, counter: 0);
        Assert.True(phone.Encrypt(plain[..plainLen], enc, out int encLen, out ProtocolErrorCode err));
        Assert.Equal(ProtocolErrorCode.None, err);
        Assert.Equal(ulong.MaxValue - 1, BinaryPrimitives.ReadUInt64LittleEndian(enc.Slice(9, 8)));
        Assert.True(phone.IsCounterExhausted);
        Assert.True(host.TryDecrypt(enc[..encLen], dec, out _, out _));

        // Next auto-increment (would be ulong.MaxValue) is rejected cleanly
        Assert.False(phone.Encrypt(plain[..plainLen], enc, out _, out err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);

        // Explicit counter == ulong.MaxValue is rejected cleanly on send and receive
        int exhaustedPlainLen = WriteTestState(plain, phone.SessionId, counter: ulong.MaxValue);
        Assert.False(phone.Encrypt(plain[..exhaustedPlainLen], enc, out _, out err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);

        Span<byte> forgedMaxCounter = stackalloc byte[encLen];
        enc[..encLen].CopyTo(forgedMaxCounter);
        BinaryPrimitives.WriteUInt64LittleEndian(forgedMaxCounter.Slice(9, 8), ulong.MaxValue);
        Assert.False(host.TryDecrypt(forgedMaxCounter, dec, out _, out err));
        Assert.Equal(ProtocolErrorCode.ReplayDetected, err);
    }

    [Fact]
    public void StateEncryptAndDecrypt_AllocatesZeroBytes()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();
        using SecureSession phone = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 0x12345678u);
        using SecureSession host = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(phone, host);

        Span<byte> plainTx = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        Span<byte> wire = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize + ProtocolConstants.AeadTagSize];
        Span<byte> plainRx = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];

        StatePayload payload = StatePayload.FromPadState(
            new PadState(PadButtons.A | PadButtons.RB, -1000, 2000, -3000, 4000, 100, 200),
            PadButtons.A,
            500_000);

        ulong counter = 1;
        // Warm up JIT and crypto paths
        for (int i = 0; i < 10_000; i++)
        {
            FrameHeader hdr = new(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, phone.SessionId, counter++);
            Assert.True(FrameWriter.TryWriteState(plainTx, hdr, payload, out int pLen));
            Assert.True(phone.Encrypt(plainTx[..pLen], wire, out int wLen, out _));
            Assert.True(host.TryDecrypt(wire[..wLen], plainRx, out int rLen, out _));
            Assert.True(FrameReader.TryReadStateFrame(plainRx[..rLen], out _, out StatePayload warmDecoded, out _));
            Assert.Equal(payload, warmDecoded);
        }

        bool allOk = true;
        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 1000; i++)
        {
            FrameHeader hdr = new(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, phone.SessionId, counter++);
            if (!FrameWriter.TryWriteState(plainTx, hdr, payload, out int pLen) ||
                !phone.Encrypt(plainTx[..pLen], wire, out int wLen, out _) ||
                !host.TryDecrypt(wire[..wLen], plainRx, out int rLen, out _) ||
                !FrameReader.TryReadStateFrame(plainRx[..rLen], out _, out StatePayload decoded, out _) ||
                decoded != payload)
            {
                allOk = false;
                break;
            }
        }
        long after = GC.GetAllocatedBytesForCurrentThread();

        long allocated = after - before;
        output.WriteLine($"STATE encrypt+decrypt allocated {allocated} bytes over 1000 frames.");
        Assert.True(allOk);
        Assert.Equal(0L, allocated);
    }

    [Fact]
    public void ReportStateEncryptAndDecryptAllocations()
    {
        using KeyPair phoneStatic = SecureSession.GenerateStaticKeyPair();
        using KeyPair hostStatic = SecureSession.GenerateStaticKeyPair();
        using SecureSession phone = SecureSession.CreatePairingInitiator(phoneStatic, sessionId: 0x12345678u);
        using SecureSession host = SecureSession.CreatePairingResponder(hostStatic);
        CompleteHandshake(phone, host);

        byte[] plainTx = new byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        byte[] wire = new byte[plainTx.Length + ProtocolConstants.AeadTagSize];
        byte[] plainRx = new byte[plainTx.Length];
        StatePayload payload = StatePayload.FromPadState(
            new PadState(PadButtons.A | PadButtons.RB, -1000, 2000, -3000, 4000, 100, 200),
            PadButtons.A,
            500_000);
        ulong counter = 1;

        for (int i = 0; i < 10_000; i++)
        {
            FrameHeader hdr = new(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, phone.SessionId, counter++);
            Assert.True(FrameWriter.TryWriteState(plainTx, hdr, payload, out int pLen));
            Assert.True(phone.Encrypt(plainTx.AsSpan(0, pLen), wire, out int wLen, out _));
            Assert.True(host.TryDecrypt(wire.AsSpan(0, wLen), plainRx, out _, out _));
        }

        const int measureCount = 2_000;
        byte[][] plainFrames = new byte[measureCount][];
        int[] plainLens = new int[measureCount];
        byte[][] wires = new byte[measureCount][];
        int[] wireLens = new int[measureCount];
        for (int i = 0; i < measureCount; i++)
        {
            plainFrames[i] = new byte[plainTx.Length];
            wires[i] = new byte[wire.Length];
            FrameHeader hdr = new(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, phone.SessionId, counter++);
            Assert.True(FrameWriter.TryWriteState(plainFrames[i], hdr, payload, out plainLens[i]));
        }

        long beforeEnc = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < measureCount; i++)
        {
            Assert.True(phone.Encrypt(plainFrames[i].AsSpan(0, plainLens[i]), wires[i], out int wLen, out _));
            wireLens[i] = wLen;
        }
        long encBytes = GC.GetAllocatedBytesForCurrentThread() - beforeEnc;

        long beforeDec = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < measureCount; i++)
        {
            Assert.True(host.TryDecrypt(wires[i].AsSpan(0, wireLens[i]), plainRx, out _, out _));
        }
        long decBytes = GC.GetAllocatedBytesForCurrentThread() - beforeDec;

        string msg = $"HOST_CRYPTO_ALLOC: encrypt={(double)encBytes / measureCount:F2} B/op ({encBytes} B / {measureCount}), decrypt={(double)decBytes / measureCount:F2} B/op ({decBytes} B / {measureCount})";
        output.WriteLine(msg);
        Console.WriteLine(msg);
    }

    private static void CompleteHandshake(SecureSession initiator, SecureSession responder)
    {
        Span<byte> frame = stackalloc byte[ProtocolConstants.MaxFrameSize];
        ushort msgIdInit = 1;
        ushort msgIdResp = 1;
        ulong counterInit = 1;
        ulong counterResp = 1;

        while (!initiator.IsEstablished || !responder.IsEstablished)
        {
            if (initiator.TryWriteHandshakeFrame(new ReliablePrefix(msgIdInit, 0), counterInit, frame, out int written, out _))
            {
                msgIdInit++;
                counterInit++;
                Assert.True(responder.TryReadHandshakeFrame(frame[..written], out _, out _));
            }
            else if (responder.TryWriteHandshakeFrame(new ReliablePrefix(msgIdResp, 0), counterResp, frame, out written, out _))
            {
                msgIdResp++;
                counterResp++;
                Assert.True(initiator.TryReadHandshakeFrame(frame[..written], out _, out _));
            }
            else
            {
                Assert.Fail("Handshake stalled before establishment.");
            }
        }
    }

    private static void VerifyHandshakeVector(JsonElement patternObj, SecureSession initiator, SecureSession responder)
    {
        Span<byte> frame = stackalloc byte[ProtocolConstants.MaxFrameSize];
        foreach (JsonElement msg in patternObj.GetProperty("messages").EnumerateArray())
        {
            bool initSends = msg.GetProperty("direction").GetString() == "initiator_to_responder";
            SecureSession sender = initSends ? initiator : responder;
            SecureSession receiver = initSends ? responder : initiator;

            JsonElement relEl = msg.GetProperty("reliablePrefix");
            ReliablePrefix rel = new(
                relEl.GetProperty("msgId").GetUInt16(),
                relEl.GetProperty("attempt").GetByte(),
                relEl.GetProperty("reserved").GetByte());
            ulong counter = msg.GetProperty("frameCounter").GetUInt64();

            Assert.True(sender.TryWriteHandshakeFrame(rel, counter, frame, out int written, out ProtocolErrorCode err));
            Assert.Equal(ProtocolErrorCode.None, err);

            byte[] expectedFrame = Convert.FromHexString(msg.GetProperty("frameHex").GetString()!);
            Assert.Equal(expectedFrame, frame[..written].ToArray());

            Assert.True(receiver.TryReadHandshakeFrame(frame[..written], out ReliablePrefix rxRel, out err));
            Assert.Equal(ProtocolErrorCode.None, err);
            Assert.Equal(rel, rxRel);
        }

        Assert.True(initiator.IsEstablished);
        Assert.True(responder.IsEstablished);
        uint expectedSid = patternObj.GetProperty("sessionId").GetUInt32();
        Assert.Equal(expectedSid, initiator.SessionId);
        Assert.Equal(expectedSid, responder.SessionId);

        byte[] expectedHash = Convert.FromHexString(patternObj.GetProperty("handshakeHashHex").GetString()!);
        Assert.Equal(expectedHash, initiator.HandshakeHash.ToArray());
        Assert.Equal(expectedHash, responder.HandshakeHash.ToArray());
    }

    private static void VerifyTransportVector(JsonElement frames, SecureSession initiator, SecureSession responder)
    {
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> dec = stackalloc byte[ProtocolConstants.MaxFrameSize];

        foreach (JsonElement item in frames.EnumerateArray())
        {
            bool initSends = item.GetProperty("direction").GetString() == "initiator_to_responder";
            ISession sender = initSends ? initiator : responder;
            ISession receiver = initSends ? responder : initiator;

            byte[] expectedPlain = Convert.FromHexString(item.GetProperty("plaintextFrameHex").GetString()!);
            byte[] expectedEnc = Convert.FromHexString(item.GetProperty("encryptedFrameHex").GetString()!);

            Assert.True(sender.Encrypt(expectedPlain, enc, out int encLen, out ProtocolErrorCode err));
            Assert.Equal(ProtocolErrorCode.None, err);
            Assert.Equal(expectedEnc, enc[..encLen].ToArray());

            Assert.True(receiver.TryDecrypt(expectedEnc, dec, out int decLen, out err));
            Assert.Equal(ProtocolErrorCode.None, err);
            Assert.Equal(expectedPlain, dec[..decLen].ToArray());
        }
    }

    private static void AssertRoundTripStateAndAck(ISession phone, ISession host)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> dec = stackalloc byte[ProtocolConstants.MaxFrameSize];

        int pLen = WriteTestState(plain, phone.SessionId, counter: 1);
        Assert.True(phone.Encrypt(plain[..pLen], enc, out int eLen, out _));
        Assert.True((enc[4] & (byte)FrameFlags.Encrypted) != 0);
        Assert.True(host.TryDecrypt(enc[..eLen], dec, out int dLen, out _));
        Assert.Equal(plain[..pLen].ToArray(), dec[..dLen].ToArray());

        FrameHeader ackHdr = new(ProtocolConstants.Version1, MessageType.Ack, FrameFlags.None, host.SessionId, 1);
        AckPayload ack = new(1, 500_000, 1, 0, 0, 10, 0, 0);
        Assert.True(FrameWriter.TryWriteAck(plain, ackHdr, ack, out pLen));
        Assert.True(host.Encrypt(plain[..pLen], enc, out eLen, out _));
        Assert.True(phone.TryDecrypt(enc[..eLen], dec, out dLen, out _));
        Assert.Equal(plain[..pLen].ToArray(), dec[..dLen].ToArray());
    }

    private static int WriteTestState(Span<byte> destination, uint sessionId, ulong counter)
    {
        FrameHeader hdr = new(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, sessionId, counter);
        StatePayload state = StatePayload.FromPadState(
            new PadState(PadButtons.A | PadButtons.Start, 1000, -2000, 3000, -4000, 128, 255),
            PadButtons.A,
            987654);
        Assert.True(FrameWriter.TryWriteState(destination, hdr, state, out int written));
        return written;
    }
}
