using System.Buffers.Binary;
using System.Reflection;
using System.Security.Cryptography;
using PhantomPad.Core.Protocol;
using Torann;
using NoiseTransport = Torann.Transport;

namespace PhantomPad.Core.Session;

public sealed partial class SecureSession
{
    public static SecureSession CreatePairingInitiator(
        KeyPair localStatic,
        uint sessionId = 0,
        ReadOnlySpan<byte> prologue = default)
    {
        ArgumentNullException.ThrowIfNull(localStatic);
        uint sid = sessionId == 0 ? NextNonZeroSessionId() : sessionId;
        HandshakeState hs = XxProtocol.CreateHandshake(initiator: true, prologue: prologue, s: localStatic);
        return new SecureSession(HsPattern.XX, initiator: true, hs, sid, peerStaticValidator: null);
    }

    public static SecureSession CreatePairingResponder(
        KeyPair localStatic,
        PeerStaticValidator? peerStaticValidator = null,
        ReadOnlySpan<byte> prologue = default)
    {
        ArgumentNullException.ThrowIfNull(localStatic);
        HandshakeState hs = XxProtocol.CreateHandshake(initiator: false, prologue: prologue, s: localStatic);
        return new SecureSession(HsPattern.XX, initiator: false, hs, sessionId: 0, peerStaticValidator);
    }

    public static SecureSession CreateReconnectInitiator(
        KeyPair localStatic,
        ReadOnlySpan<byte> remoteStaticPublicKey,
        ReadOnlySpan<byte> prologue = default)
    {
        ArgumentNullException.ThrowIfNull(localStatic);
        if (remoteStaticPublicKey.Length != StaticKeySize)
        {
            throw new ArgumentException("Remote static public key must be 32 bytes.", nameof(remoteStaticPublicKey));
        }

        byte[] remoteCopy = remoteStaticPublicKey.ToArray();
        HandshakeState hs = IkProtocol.CreateHandshake(initiator: true, prologue: prologue, s: localStatic, remoteStatic: remoteCopy);
        return new SecureSession(HsPattern.IK, initiator: true, hs, sessionId: 0, peerStaticValidator: null);
    }

    public static SecureSession CreateReconnectResponder(
        KeyPair localStatic,
        PeerStaticValidator? peerStaticValidator = null,
        uint sessionId = 0,
        ReadOnlySpan<byte> prologue = default)
    {
        ArgumentNullException.ThrowIfNull(localStatic);
        uint sid = sessionId == 0 ? NextNonZeroSessionId() : sessionId;
        HandshakeState hs = IkProtocol.CreateHandshake(initiator: false, prologue: prologue, s: localStatic);
        return new SecureSession(HsPattern.IK, initiator: false, hs, sid, peerStaticValidator);
    }

    public static SecureSession CreateReconnectResponder(
        KeyPair localStatic,
        ReadOnlyMemory<byte> expectedRemoteStaticPublicKey,
        uint sessionId = 0,
        ReadOnlySpan<byte> prologue = default)
    {
        if (expectedRemoteStaticPublicKey.Length != StaticKeySize)
        {
            throw new ArgumentException("Expected remote static public key must be 32 bytes.", nameof(expectedRemoteStaticPublicKey));
        }

        return CreateReconnectResponder(
            localStatic,
            peerKey => peerKey.SequenceEqual(expectedRemoteStaticPublicKey.Span),
            sessionId,
            prologue);
    }

    public bool TryWriteHandshakeMessage(
        Span<byte> noiseBuffer,
        out byte msgIndex,
        out int noiseBytesWritten,
        out ProtocolErrorCode error)
    {
        msgIndex = 0;
        noiseBytesWritten = 0;

        lock (_hsGate)
        {
            if (_disposed || _failed || _established || !_isMyTurn || _handshake is null)
            {
                error = ProtocolErrorCode.InvalidSession;
                return false;
            }

            msgIndex = _msgIndex;
            bool isFinal = msgIndex == _expectedMessages - 1;
            Span<byte> finalPayload = stackalloc byte[SessionIdPayloadSize];
            if (isFinal)
            {
                BinaryPrimitives.WriteUInt32LittleEndian(finalPayload, _sessionId);
            }

            int written;
            byte[]? hash;
            NoiseTransport? transport;
            try
            {
                (written, hash, transport) = _handshake.WriteMessage(
                    isFinal ? finalPayload : ReadOnlySpan<byte>.Empty,
                    noiseBuffer);
            }
            catch (Exception ex) when (ex is CryptographicException or ArgumentException or InvalidOperationException)
            {
                FailLocked();
                error = ex is CryptographicException ? ProtocolErrorCode.AuthFailed : ProtocolErrorCode.MalformedFrame;
                return false;
            }

            if (written > ProtocolConstants.MaxHsMsgNoiseBytes)
            {
                transport?.Dispose();
                FailLocked();
                error = ProtocolErrorCode.MalformedFrame;
                return false;
            }

            _msgIndex++;
            _isMyTurn = false;
            noiseBytesWritten = written;

            if (transport is not null)
            {
                CompleteHandshakeLocked(hash!, transport, _sessionId);
            }

            error = ProtocolErrorCode.None;
            return true;
        }
    }

    public bool TryReadHandshakeMessage(
        HsPattern pattern,
        byte msgIndex,
        ReadOnlySpan<byte> noiseBytes,
        out ProtocolErrorCode error)
    {
        lock (_hsGate)
        {
            if (_disposed || _failed || _established || _isMyTurn || _handshake is null)
            {
                error = ProtocolErrorCode.InvalidSession;
                return false;
            }

            if (pattern != Pattern || msgIndex != _msgIndex || noiseBytes.Length > ProtocolConstants.MaxHsMsgNoiseBytes)
            {
                error = ProtocolErrorCode.MalformedFrame;
                return false;
            }

            Span<byte> payloadBuf = stackalloc byte[ProtocolConstants.MaxHsMsgNoiseBytes];
            int payloadLen;
            byte[]? hash;
            NoiseTransport? transport;
            try
            {
                (payloadLen, hash, transport) = _handshake.ReadMessage(noiseBytes, payloadBuf);
            }
            catch (Exception ex) when (ex is CryptographicException or ArgumentException or InvalidOperationException)
            {
                FailLocked();
                error = ex is CryptographicException ? ProtocolErrorCode.AuthFailed : ProtocolErrorCode.MalformedFrame;
                return false;
            }

            byte[]? remoteStatic = _handshake.RemoteStaticPublicKey;
            if (remoteStatic is not null && _remoteStaticPublicKey is null)
            {
                _remoteStaticPublicKey = remoteStatic;
                if (_peerStaticValidator is not null && !_peerStaticValidator(remoteStatic))
                {
                    transport?.Dispose();
                    FailLocked();
                    error = ProtocolErrorCode.AuthFailed;
                    return false;
                }
            }

            if (transport is not null)
            {
                if (payloadLen != SessionIdPayloadSize)
                {
                    transport.Dispose();
                    FailLocked();
                    error = ProtocolErrorCode.MalformedFrame;
                    return false;
                }

                uint negotiatedSessionId = BinaryPrimitives.ReadUInt32LittleEndian(payloadBuf[..SessionIdPayloadSize]);
                if (negotiatedSessionId == 0)
                {
                    transport.Dispose();
                    FailLocked();
                    error = ProtocolErrorCode.InvalidSession;
                    return false;
                }

                _msgIndex++;
                _isMyTurn = false;
                CompleteHandshakeLocked(hash!, transport, negotiatedSessionId);
            }
            else
            {
                if (payloadLen != 0)
                {
                    FailLocked();
                    error = ProtocolErrorCode.MalformedFrame;
                    return false;
                }

                _msgIndex++;
                _isMyTurn = true;
            }

            error = ProtocolErrorCode.None;
            return true;
        }
    }

    public bool TryWriteHandshakeFrame(
        in ReliablePrefix reliable,
        ulong frameCounter,
        Span<byte> destination,
        out int bytesWritten,
        out ProtocolErrorCode error)
    {
        bytesWritten = 0;
        Span<byte> noiseBuf = stackalloc byte[ProtocolConstants.MaxHsMsgNoiseBytes];
        if (!TryWriteHandshakeMessage(noiseBuf, out byte msgIndex, out int noiseLen, out error))
        {
            return false;
        }

        FrameHeader header = new(ProtocolConstants.Version1, MessageType.HsMsg, FrameFlags.Reliable, 0, frameCounter);
        if (!FrameWriter.TryWriteHsMsg(destination, header, reliable, Pattern, msgIndex, noiseBuf[..noiseLen], out bytesWritten))
        {
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        error = ProtocolErrorCode.None;
        return true;
    }

    public bool TryReadHandshakeFrame(
        ReadOnlySpan<byte> frame,
        out ReliablePrefix reliable,
        out ProtocolErrorCode error)
    {
        reliable = default;
        if (!FrameReader.TryReadHeader(frame, out FrameHeader header, out ReadOnlySpan<byte> payload, out error))
        {
            return false;
        }

        if (header.Type != MessageType.HsMsg ||
            (header.Flags & FrameFlags.Encrypted) != 0 ||
            header.SessionId != 0)
        {
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        if (!FrameReader.TryUnwrapReliable(header, payload, out _, out reliable, out ReadOnlySpan<byte> body, out error) ||
            !FrameReader.TryReadHsMsgSpan(body, out HsPattern pattern, out byte msgIndex, out ReadOnlySpan<byte> noiseBytes, out error))
        {
            return false;
        }

        return TryReadHandshakeMessage(pattern, msgIndex, noiseBytes, out error);
    }

    internal void SetFixedEphemeralForTesting(ReadOnlySpan<byte> ephemeralPrivateKey)
    {
        lock (_hsGate)
        {
            if (_handshake is null)
            {
                throw new InvalidOperationException("Handshake is not active.");
            }

            FieldInfo field = typeof(HandshakeState).GetField("FixedEphemeral", BindingFlags.Instance | BindingFlags.NonPublic)
                ?? throw new InvalidOperationException("Torann FixedEphemeral field not found.");
            field.SetValue(_handshake, ephemeralPrivateKey.ToArray());
        }
    }

    private void CompleteHandshakeLocked(byte[] handshakeHash, NoiseTransport transport, uint sessionId)
    {
        if (Pattern == HsPattern.IK && _handshake?.RemoteStaticPublicKey is { } rs)
        {
            _remoteStaticPublicKey ??= rs;
        }

        _sessionId = sessionId;
        _handshakeHash = handshakeHash;
        _transport = transport;
        _sendCipher = TorannCipherAccessor.GetSendCipher(transport);
        _recvCipher = TorannCipherAccessor.GetReceiveCipher(transport);
        _established = true;
        _handshake?.Dispose();
        _handshake = null;
    }

    private void FailLocked()
    {
        _failed = true;
        _established = false;
        _handshake?.Dispose();
        _handshake = null;
    }

    private static uint NextNonZeroSessionId()
    {
        Span<byte> bytes = stackalloc byte[4];
        RandomNumberGenerator.Fill(bytes);
        uint id = BinaryPrimitives.ReadUInt32LittleEndian(bytes);
        return id == 0 ? 1u : id;
    }
}
