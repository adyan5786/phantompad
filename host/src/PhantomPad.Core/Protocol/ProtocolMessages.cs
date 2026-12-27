using PhantomPad.Core.Pad;

namespace PhantomPad.Core.Protocol;

public readonly record struct FrameHeader(
    byte Version,
    MessageType Type,
    FrameFlags Flags,
    uint SessionId,
    ulong Counter);

public readonly record struct ReliablePrefix(
    ushort MsgId,
    byte Attempt,
    byte Reserved = 0);

public readonly record struct StatePayload(
    PadButtons Buttons,
    PadButtons Latch,
    short LeftX,
    short LeftY,
    short RightX,
    short RightY,
    byte LeftTrigger,
    byte RightTrigger,
    short GyroX,
    short GyroY,
    short GyroZ,
    short AccelX,
    short AccelY,
    short AccelZ,
    ushort MotionFlags,
    ulong PhoneTimestampUs)
{
    public PadState ToPadState() =>
        new PadState(Buttons, LeftX, LeftY, RightX, RightY, LeftTrigger, RightTrigger).Normalize();

    public static StatePayload FromPadState(PadState state, PadButtons latch, ulong phoneTimestampUs)
    {
        PadState normalized = state.Normalize();
        return new StatePayload(
            normalized.Buttons,
            (PadButtons)((ushort)latch & ProtocolConstants.ValidButtonMask),
            normalized.LeftX,
            normalized.LeftY,
            normalized.RightX,
            normalized.RightY,
            normalized.LeftTrigger,
            normalized.RightTrigger,
            0, 0, 0, 0, 0, 0, 0,
            phoneTimestampUs);
    }
}

public readonly record struct AckPayload(
    ulong AckCounter,
    ulong EchoedPhoneTimestampUs,
    uint RxReceived,
    uint RxLost,
    uint RxOutOfOrder,
    byte HostLoadPct,
    byte HostQueueDepth,
    ushort AckMsgId);

public readonly record struct PingPayload(ulong SenderTimestampUs);

public readonly record struct PongPayload(ulong EchoedTimestampUs, ulong ResponderTimestampUs);

public readonly record struct ByePayload(
    ByeReason Reason,
    ProtocolErrorCode ErrorCode,
    byte Flags = 0);

public readonly record struct ErrorPayload(
    ProtocolErrorCode ErrorCode,
    byte OffendingType,
    byte OffendingVersion,
    byte MinVersion,
    byte MaxVersion,
    ushort Detail,
    uint OffendingCounterLow);

#if DEV_INSECURE_LINK
public readonly record struct HelloPayload(
    byte MinVersion,
    byte MaxVersion,
    ProtocolCapabilities Capabilities,
    Bytes16 ClientId,
    Bytes16 ClientNonce,
    ushort PreferredTickHz,
    ushort Reserved = 0);

public readonly record struct HelloAckPayload(
    byte SelectedVersion,
    byte MinVersion,
    byte MaxVersion,
    bool AuthRequired,
    ProtocolCapabilities Capabilities,
    ushort NegotiatedTickHz,
    Bytes16 HostId,
    Bytes16 HostNonce);
#endif

public readonly record struct HsMsgPayload(
    HsPattern HsPattern,
    byte MsgIndex,
    ReadOnlyMemory<byte> NoiseBytes) : IEquatable<HsMsgPayload>
{
    public bool Equals(HsMsgPayload other) =>
        HsPattern == other.HsPattern &&
        MsgIndex == other.MsgIndex &&
        NoiseBytes.Span.SequenceEqual(other.NoiseBytes.Span);

    public override int GetHashCode()
    {
        HashCode hash = new();
        hash.Add(HsPattern);
        hash.Add(MsgIndex);
        hash.AddBytes(NoiseBytes.Span);
        return hash.ToHashCode();
    }
}

public readonly record struct DiscoverReqPayload(
    byte MinVersion,
    byte MaxVersion,
    ushort Reserved,
    uint ProbeTag);

public readonly record struct DiscoverRespPayload(
    byte MinVersion,
    byte MaxVersion,
    ushort UdpPort,
    uint EchoedProbeTag,
    Bytes16 HostId,
    ProtocolCapabilities Capabilities,
    bool Busy,
    string HostName);

public readonly record struct ConfigPayload(
    ushort InputRateHz,
    ushort IdleTimeoutSec,
    ConfigFeatures ActiveFeatures,
    ushort Reserved = 0);

public readonly record struct LayoutPayload(
    uint LayoutHash,
    ushort ChunkIndex,
    ushort TotalChunks,
    ReadOnlyMemory<byte> ChunkData) : IEquatable<LayoutPayload>
{
    public bool Equals(LayoutPayload other) =>
        LayoutHash == other.LayoutHash &&
        ChunkIndex == other.ChunkIndex &&
        TotalChunks == other.TotalChunks &&
        ChunkData.Span.SequenceEqual(other.ChunkData.Span);

    public override int GetHashCode()
    {
        HashCode hash = new();
        hash.Add(LayoutHash);
        hash.Add(ChunkIndex);
        hash.Add(TotalChunks);
        hash.AddBytes(ChunkData.Span);
        return hash.ToHashCode();
    }
}

public readonly record struct RumblePayload(
    ushort LeftMotor,
    ushort RightMotor,
    ushort DurationMs);

public readonly record struct KeyboardPayload(
    KeyboardAction Action,
    PcKeyCode KeyCode,
    KeyboardModifiers Modifiers,
    uint Reserved = 0);

public readonly record struct MousePayload(
    short Dx,
    short Dy,
    short WheelY,
    short WheelX,
    MouseButtons Buttons,
    byte Flags = 0,
    ushort Reserved = 0);
