using System.Buffers.Binary;
using System.Globalization;
using System.Runtime.CompilerServices;
using System.Security.Cryptography;
using PhantomPad.Core.Protocol;
using Torann;
using NoiseTransport = Torann.Transport;

namespace PhantomPad.Core.Session;

public delegate bool PeerStaticValidator(ReadOnlySpan<byte> remoteStaticPublicKey);

public sealed partial class SecureSession : ISession
{
    public const string XxProtocolName = "Noise_XX_25519_ChaChaPoly_SHA256";
    public const string IkProtocolName = "Noise_IK_25519_ChaChaPoly_SHA256";
    public const int StaticKeySize = 32;
    public const int HandshakeHashSize = 32;
    public const int SessionIdPayloadSize = 4;
    public const int VersionRangePayloadSize = 2;
    public const int VersionedSessionIdPayloadSize = 7;

    private static readonly NoiseProtocol XxProtocol = NoiseProtocol.Parse(XxProtocolName);
    private static readonly NoiseProtocol IkProtocol = NoiseProtocol.Parse(IkProtocolName);

    private readonly object _hsGate = new();
    private readonly object _sendGate = new();
    private readonly object _recvGate = new();
    private readonly PeerStaticValidator? _peerStaticValidator;
    private readonly ProtocolVersionRange? _localVersionRange;
    private readonly byte _expectedMessages;

    private uint _sessionId;
    private HandshakeState? _handshake;
    private NoiseTransport? _transport;
    private object? _sendCipher;
    private object? _recvCipher;
    private byte[]? _handshakeHash;
    private byte[]? _remoteStaticPublicKey;
    private ProtocolVersionRange? _peerVersionRange;
    private byte _negotiatedVersion;
    private ReplayWindow _replayWindow;
    private ulong _lastTxCounter;
    private byte _msgIndex;
    private bool _isMyTurn;
    private bool _established;
    private bool _failed;
    private bool _counterExhausted;
    private bool _disposed;

    private SecureSession(
        HsPattern pattern,
        bool initiator,
        HandshakeState handshake,
        uint sessionId,
        PeerStaticValidator? peerStaticValidator,
        ProtocolVersionRange? versionRange = null)
    {
        Pattern = pattern;
        IsInitiator = initiator;
        _handshake = handshake;
        _expectedMessages = pattern == HsPattern.XX ? (byte)3 : (byte)2;
        _sessionId = sessionId;
        _peerStaticValidator = peerStaticValidator;
        _localVersionRange = versionRange;
        _isMyTurn = initiator;
    }

    public HsPattern Pattern { get; }
    public bool IsInitiator { get; }

    public uint SessionId
    {
        get { lock (_hsGate) return _established ? _sessionId : 0u; }
    }

    public bool IsEstablished
    {
        get { lock (_hsGate) return _established && !_disposed; }
    }

    public bool IsFailed
    {
        get { lock (_hsGate) return _failed; }
    }

    public bool IsCounterExhausted
    {
        get { lock (_sendGate) return _counterExhausted; }
    }

    public byte NextMsgIndex
    {
        get { lock (_hsGate) return _msgIndex; }
    }

    public ReadOnlySpan<byte> HandshakeHash
    {
        get { lock (_hsGate) return _handshakeHash ?? ReadOnlySpan<byte>.Empty; }
    }

    public ReadOnlySpan<byte> RemoteStaticPublicKey
    {
        get { lock (_hsGate) return _remoteStaticPublicKey ?? ReadOnlySpan<byte>.Empty; }
    }

    public byte NegotiatedVersion
    {
        get { lock (_hsGate) return _negotiatedVersion; }
    }

    public ProtocolVersionRange? PeerVersionRange
    {
        get { lock (_hsGate) return _peerVersionRange; }
    }

    public string? ComparisonCode
    {
        get
        {
            lock (_hsGate)
            {
                return Pattern == HsPattern.XX && _handshakeHash is { Length: HandshakeHashSize }
                    ? DeriveComparisonCode(_handshakeHash)
                    : null;
            }
        }
    }

    public static KeyPair GenerateStaticKeyPair() => XxProtocol.GenerateKeyPair();

    public static KeyPair CreateStaticKeyPair(ReadOnlySpan<byte> privateKey) => XxProtocol.CreateKeyPair(privateKey);

    public static string DeriveComparisonCode(ReadOnlySpan<byte> handshakeHash)
    {
        if (handshakeHash.Length < 4)
        {
            throw new ArgumentException("Handshake hash must be at least 4 bytes.", nameof(handshakeHash));
        }

        uint value = BinaryPrimitives.ReadUInt32LittleEndian(handshakeHash[..4]);
        return (value % 1_000_000u).ToString("D6", CultureInfo.InvariantCulture);
    }

    public bool Encrypt(
        ReadOnlySpan<byte> plaintextFrame,
        Span<byte> encryptedFrame,
        out int bytesWritten,
        out ProtocolErrorCode error)
    {
        bytesWritten = 0;

        if (!FrameReader.TryReadHeader(plaintextFrame, out FrameHeader header, out ReadOnlySpan<byte> payload, out error))
        {
            return false;
        }

        if ((header.Flags & FrameFlags.Encrypted) != 0 ||
            plaintextFrame.Length > ProtocolConstants.MaxFrameSize - ProtocolConstants.AeadTagSize ||
            encryptedFrame.Length < plaintextFrame.Length + ProtocolConstants.AeadTagSize)
        {
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        lock (_sendGate)
        {
            if (_disposed || !_established || _sendCipher is null)
            {
                error = ProtocolErrorCode.InvalidSession;
                return false;
            }

            if (header.SessionId != 0 && header.SessionId != _sessionId)
            {
                error = ProtocolErrorCode.InvalidSession;
                return false;
            }

            ulong counter = header.Counter;
            if (counter == 0)
            {
                if (_lastTxCounter >= ulong.MaxValue - 1)
                {
                    _counterExhausted = true;
                    error = ProtocolErrorCode.ReplayDetected;
                    return false;
                }

                counter = _lastTxCounter + 1;
            }
            else if (counter == ulong.MaxValue || counter <= _lastTxCounter)
            {
                if (counter == ulong.MaxValue)
                {
                    _counterExhausted = true;
                }

                error = ProtocolErrorCode.ReplayDetected;
                return false;
            }

            Span<byte> aad = stackalloc byte[ProtocolConstants.HeaderSize];
            plaintextFrame[..ProtocolConstants.HeaderSize].CopyTo(aad);
            aad[4] = (byte)((aad[4] & ProtocolConstants.ValidFlagsMask) | (byte)FrameFlags.Encrypted);
            BinaryPrimitives.WriteUInt32LittleEndian(aad.Slice(5, 4), _sessionId);
            BinaryPrimitives.WriteUInt64LittleEndian(aad.Slice(9, 8), counter);
            aad.CopyTo(encryptedFrame);

            TorannCipherAccessor.SetNonce(_sendCipher, counter);
            int ctWritten = TorannCipherAccessor.EncryptWithAd(
                _sendCipher,
                aad,
                payload,
                encryptedFrame.Slice(ProtocolConstants.HeaderSize));

            _lastTxCounter = counter;
            if (_lastTxCounter >= ulong.MaxValue - 1)
            {
                _counterExhausted = true;
            }

            bytesWritten = ProtocolConstants.HeaderSize + ctWritten;
            error = ProtocolErrorCode.None;
            return true;
        }
    }

    public bool TryDecrypt(
        ReadOnlySpan<byte> encryptedFrame,
        Span<byte> plaintextFrame,
        out int bytesWritten,
        out ProtocolErrorCode error)
    {
        bytesWritten = 0;

        if (!FrameReader.TryReadEncryptedHeader(encryptedFrame, out FrameHeader header, out ReadOnlySpan<byte> ciphertext, out _, out error))
        {
            return false;
        }

        if (header.Counter == ulong.MaxValue)
        {
            error = ProtocolErrorCode.ReplayDetected;
            return false;
        }

        int expectedPlainLen = ProtocolConstants.HeaderSize + ciphertext.Length;
        if (plaintextFrame.Length < expectedPlainLen)
        {
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        lock (_recvGate)
        {
            if (_disposed || !_established || _recvCipher is null)
            {
                error = ProtocolErrorCode.InvalidSession;
                return false;
            }

            if (header.SessionId != _sessionId)
            {
                error = ProtocolErrorCode.InvalidSession;
                return false;
            }

            if (!_replayWindow.CanAccept(header.Counter))
            {
                error = ProtocolErrorCode.ReplayDetected;
                return false;
            }

            Span<byte> aad = stackalloc byte[ProtocolConstants.HeaderSize];
            encryptedFrame[..ProtocolConstants.HeaderSize].CopyTo(aad);

            try
            {
                TorannCipherAccessor.SetNonce(_recvCipher, header.Counter);
                int ptLen = TorannCipherAccessor.DecryptWithAd(
                    _recvCipher,
                    aad,
                    encryptedFrame.Slice(ProtocolConstants.HeaderSize),
                    plaintextFrame.Slice(ProtocolConstants.HeaderSize));

                _replayWindow.MarkAccepted(header.Counter);
                aad.CopyTo(plaintextFrame);
                plaintextFrame[4] = (byte)(plaintextFrame[4] & ~(byte)FrameFlags.Encrypted);
                bytesWritten = ProtocolConstants.HeaderSize + ptLen;
                error = ProtocolErrorCode.None;
                return true;
            }
            catch (CryptographicException)
            {
                error = ProtocolErrorCode.AuthFailed;
                return false;
            }
        }
    }

    public void Dispose()
    {
        HandshakeState? hs;
        NoiseTransport? tx;
        lock (_hsGate)
        {
            if (_disposed)
            {
                return;
            }

            _disposed = true;
            _established = false;
            hs = _handshake;
            _handshake = null;
            tx = _transport;
            _transport = null;
            _sendCipher = null;
            _recvCipher = null;
            if (_handshakeHash is not null)
            {
                CryptographicOperations.ZeroMemory(_handshakeHash);
                _handshakeHash = null;
            }
        }

        lock (_sendGate) { _sendCipher = null; }
        lock (_recvGate) { _recvCipher = null; }

        hs?.Dispose();
        tx?.Dispose();
    }

    internal void SetTxCounterForTesting(ulong lastSentCounter)
    {
        lock (_sendGate)
        {
            _lastTxCounter = lastSentCounter;
            _counterExhausted = lastSentCounter >= ulong.MaxValue - 1;
        }
    }

    private static class TorannCipherAccessor
    {
        [UnsafeAccessor(UnsafeAccessorKind.Method, Name = "get_Send")]
        [return: UnsafeAccessorType("Torann.CipherState, Torann")]
        public static extern object GetSendCipher(NoiseTransport transport);

        [UnsafeAccessor(UnsafeAccessorKind.Method, Name = "get_Receive")]
        [return: UnsafeAccessorType("Torann.CipherState, Torann")]
        public static extern object GetReceiveCipher(NoiseTransport transport);

        [UnsafeAccessor(UnsafeAccessorKind.Method, Name = "SetNonce")]
        public static extern void SetNonce(
            [UnsafeAccessorType("Torann.CipherState, Torann")] object cipherState,
            ulong nonce);

        [UnsafeAccessor(UnsafeAccessorKind.Method, Name = "EncryptWithAd")]
        public static extern int EncryptWithAd(
            [UnsafeAccessorType("Torann.CipherState, Torann")] object cipherState,
            ReadOnlySpan<byte> ad,
            ReadOnlySpan<byte> plaintext,
            Span<byte> ciphertext);

        [UnsafeAccessor(UnsafeAccessorKind.Method, Name = "DecryptWithAd")]
        public static extern int DecryptWithAd(
            [UnsafeAccessorType("Torann.CipherState, Torann")] object cipherState,
            ReadOnlySpan<byte> ad,
            ReadOnlySpan<byte> ciphertext,
            Span<byte> plaintext);
    }
}
