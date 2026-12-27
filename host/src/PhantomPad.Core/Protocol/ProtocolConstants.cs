using System.Buffers.Binary;

namespace PhantomPad.Core.Protocol;

public static class ProtocolConstants
{
    public const byte Magic0 = (byte)'P';
    public const byte Magic1 = (byte)'P';
    public const byte Version1 = 1;

    public const int HeaderSize = 17;
    public const int ReliablePrefixSize = 4;
    public const int AeadTagSize = 16;
    public const int AeadNonceSize = 12;

    public const int MinFrameSize = HeaderSize;
    public const int MaxFrameSize = 512;
    public const int MaxPayloadSize = MaxFrameSize - HeaderSize;
    public const int MaxEncryptedPayloadSize = MaxFrameSize - HeaderSize - AeadTagSize;
    public const int StreamLengthPrefixSize = 2;

    public const ushort DefaultUdpPort = 45821;

    public const int StatePayloadSize = 36;
    public const int KeyboardBodySize = 8;
    public const int MousePayloadSize = 12;
    public const int AckPayloadSize = 32;
    public const int PingPayloadSize = 8;
    public const int PongPayloadSize = 16;
    public const int ByeBodySize = 4;
    public const int ErrorPayloadSize = 12;
#if DEV_INSECURE_LINK
    public const int HelloPayloadSize = 40;
    public const int HelloAckPayloadSize = 40;
#endif
    public const int HsMsgFixedBodySize = 4;
    public const int DiscoverRespFixedPayloadSize = 28;
    public const int MaxHostNameBytes = 64;
    public const int DiscoverRespMaxFrameSize = HeaderSize + DiscoverRespFixedPayloadSize + MaxHostNameBytes;
    public const int DiscoverReqPayloadSize = DiscoverRespMaxFrameSize - HeaderSize;
    public const int DiscoverReqMinFrameSize = DiscoverRespMaxFrameSize;
    public const int ConfigBodySize = 8;
    public const int LayoutFixedBodySize = 10;
    public const int RumblePayloadSize = 6;

    public const int MaxHsMsgNoiseBytes = MaxPayloadSize - ReliablePrefixSize - HsMsgFixedBodySize;
    public const int MaxLayoutChunkBytes = 400;
    public const int MinInputRateHz = 1;
    public const int MaxInputRateHz = 1000;

    public const ushort ValidButtonMask = 0x7FFF;
    public const byte ValidFlagsMask = 0x07;
    public const byte ValidKeyboardModifiersMask = 0x0F;
    public const byte ValidMouseButtonsMask = 0x1F;

    public const ushort MotionFlagValid = 0x0001;
    public const int MotionGyroScale = 16;
    public const int MotionAccelScale = 4096;

    public static bool IsDefinedV1Type(MessageType type) => type switch
    {
        MessageType.State or MessageType.Keyboard or MessageType.Mouse => true,
        MessageType.Ack or MessageType.Ping or MessageType.Pong or MessageType.Bye or MessageType.Error => true,
#if DEV_INSECURE_LINK
        MessageType.Hello or MessageType.HelloAck or
#endif
        MessageType.HsMsg => true,
        MessageType.DiscoverReq or MessageType.DiscoverResp => true,
        MessageType.Config or MessageType.Layout or MessageType.Rumble => true,
        _ => false,
    };
}

public enum MessageType : byte
{
    Invalid = 0x00,
    State = 0x01,
    Keyboard = 0x03,
    Mouse = 0x04,
    Ack = 0x20,
    Ping = 0x21,
    Pong = 0x22,
    Bye = 0x23,
    Error = 0x24,
#if DEV_INSECURE_LINK
    Hello = 0x40,
    HelloAck = 0x41,
#endif
    HsMsg = 0x44,
    DiscoverReq = 0x60,
    DiscoverResp = 0x61,
    Config = 0x80,
    Layout = 0x81,
    Rumble = 0x82,
}

[Flags]
public enum FrameFlags : byte
{
    None = 0,
    Encrypted = 0x01,
    Reliable = 0x02,
    AckReq = 0x04,
}

public enum ProtocolErrorCode : ushort
{
    None = 0x0000,
    Internal = 0x0001,
    UnsupportedVersion = 0x0002,
    MalformedFrame = 0x0003,
    UnknownType = 0x0004,
    InvalidSession = 0x0005,
    AuthFailed = 0x0006,
    ReplayDetected = 0x0007,
    Busy = 0x0008,
    RateLimited = 0x0009,
    Timeout = 0x000A,
    DriverUnavailable = 0x000B,
}

public enum ByeReason : byte
{
    User = 0,
    Error = 1,
    Suspend = 2,
    Idle = 3,
}

public enum HsPattern : byte
{
    XX = 1,
    IK = 2,
}

public readonly record struct ProtocolVersionRange(byte MinVersion, byte MaxVersion)
{
    public static readonly ProtocolVersionRange Current = new(ProtocolConstants.Version1, ProtocolConstants.Version1);

    public bool IsValid => MinVersion >= 1 && MinVersion <= MaxVersion;

    public bool TryNegotiate(ProtocolVersionRange peer, out byte selectedVersion)
    {
        if (!IsValid || !peer.IsValid)
        {
            selectedVersion = 0;
            return false;
        }

        byte lo = Math.Max(MinVersion, peer.MinVersion);
        byte hi = Math.Min(MaxVersion, peer.MaxVersion);
        if (lo > hi)
        {
            selectedVersion = 0;
            return false;
        }

        selectedVersion = hi;
        return true;
    }
}

[Flags]
public enum ProtocolCapabilities : ushort
{
    None = 0,
    Encrypt = 0x0001,
    Rumble = 0x0002,
    TransportUdp = 0x0004,
    TransportBluetooth = 0x0008,
    PcInput = 0x0010,
}

[Flags]
public enum ConfigFeatures : ushort
{
    None = 0,
    Rumble = 0x0001,
    Motion = 0x0002,
    PcInput = 0x0004,
}

public enum KeyboardAction : byte
{
    Tap = 0,
    Down = 1,
    Up = 2,
}

[Flags]
public enum KeyboardModifiers : byte
{
    None = 0,
    Ctrl = 0x01,
    Shift = 0x02,
    Alt = 0x04,
    Win = 0x08,
}

[Flags]
public enum MouseButtons : byte
{
    None = 0,
    Left = 0x01,
    Right = 0x02,
    Middle = 0x04,
    Back = 0x08,
    Forward = 0x10,
}

public readonly struct Bytes16 : IEquatable<Bytes16>
{
    public const int Size = 16;
    private readonly ulong _w0;
    private readonly ulong _w1;

    private Bytes16(ulong w0, ulong w1)
    {
        _w0 = w0;
        _w1 = w1;
    }

    public static readonly Bytes16 Zero = default;

    public static bool TryFrom(ReadOnlySpan<byte> source, out Bytes16 value)
    {
        if (source.Length != Size)
        {
            value = default;
            return false;
        }

        value = new Bytes16(
            BinaryPrimitives.ReadUInt64LittleEndian(source[..8]),
            BinaryPrimitives.ReadUInt64LittleEndian(source[8..16]));
        return true;
    }

    public bool TryWriteTo(Span<byte> destination)
    {
        if (destination.Length < Size)
        {
            return false;
        }

        BinaryPrimitives.WriteUInt64LittleEndian(destination[..8], _w0);
        BinaryPrimitives.WriteUInt64LittleEndian(destination[8..16], _w1);
        return true;
    }

    public bool Equals(Bytes16 other) => _w0 == other._w0 && _w1 == other._w1;
    public override bool Equals(object? obj) => obj is Bytes16 other && Equals(other);
    public override int GetHashCode() => HashCode.Combine(_w0, _w1);
    public static bool operator ==(Bytes16 left, Bytes16 right) => left.Equals(right);
    public static bool operator !=(Bytes16 left, Bytes16 right) => !left.Equals(right);
}

public readonly struct Bytes32 : IEquatable<Bytes32>
{
    public const int Size = 32;
    private readonly ulong _w0;
    private readonly ulong _w1;
    private readonly ulong _w2;
    private readonly ulong _w3;

    private Bytes32(ulong w0, ulong w1, ulong w2, ulong w3)
    {
        _w0 = w0;
        _w1 = w1;
        _w2 = w2;
        _w3 = w3;
    }

    public static readonly Bytes32 Zero = default;

    public static bool TryFrom(ReadOnlySpan<byte> source, out Bytes32 value)
    {
        if (source.Length != Size)
        {
            value = default;
            return false;
        }

        value = new Bytes32(
            BinaryPrimitives.ReadUInt64LittleEndian(source[..8]),
            BinaryPrimitives.ReadUInt64LittleEndian(source[8..16]),
            BinaryPrimitives.ReadUInt64LittleEndian(source[16..24]),
            BinaryPrimitives.ReadUInt64LittleEndian(source[24..32]));
        return true;
    }

    public bool TryWriteTo(Span<byte> destination)
    {
        if (destination.Length < Size)
        {
            return false;
        }

        BinaryPrimitives.WriteUInt64LittleEndian(destination[..8], _w0);
        BinaryPrimitives.WriteUInt64LittleEndian(destination[8..16], _w1);
        BinaryPrimitives.WriteUInt64LittleEndian(destination[16..24], _w2);
        BinaryPrimitives.WriteUInt64LittleEndian(destination[24..32], _w3);
        return true;
    }

    public bool Equals(Bytes32 other) =>
        _w0 == other._w0 && _w1 == other._w1 && _w2 == other._w2 && _w3 == other._w3;

    public override bool Equals(object? obj) => obj is Bytes32 other && Equals(other);
    public override int GetHashCode() => HashCode.Combine(_w0, _w1, _w2, _w3);
    public static bool operator ==(Bytes32 left, Bytes32 right) => left.Equals(right);
    public static bool operator !=(Bytes32 left, Bytes32 right) => !left.Equals(right);
}
