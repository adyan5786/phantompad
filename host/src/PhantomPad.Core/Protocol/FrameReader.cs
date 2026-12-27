using System.Buffers.Binary;
using PhantomPad.Core.Pad;

namespace PhantomPad.Core.Protocol;

public static partial class FrameReader
{
    public static bool TryReadStreamLength(
        ReadOnlySpan<byte> source,
        out int frameLength,
        out ProtocolErrorCode error)
    {
        if (source.Length < ProtocolConstants.StreamLengthPrefixSize)
        {
            frameLength = 0;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        int len = BinaryPrimitives.ReadUInt16LittleEndian(source);
        if (len < ProtocolConstants.MinFrameSize || len > ProtocolConstants.MaxFrameSize)
        {
            frameLength = len;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        frameLength = len;
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadStreamFrame(
        ReadOnlySpan<byte> source,
        out ReadOnlySpan<byte> frame,
        out int bytesConsumed,
        out ProtocolErrorCode error)
    {
        if (!TryReadStreamLength(source, out int frameLength, out error))
        {
            frame = default;
            bytesConsumed = 0;
            return false;
        }

        int total = ProtocolConstants.StreamLengthPrefixSize + frameLength;
        if (source.Length < total)
        {
            frame = default;
            bytesConsumed = 0;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        frame = source.Slice(ProtocolConstants.StreamLengthPrefixSize, frameLength);
        bytesConsumed = total;
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadHeader(
        ReadOnlySpan<byte> frame,
        out FrameHeader header,
        out ReadOnlySpan<byte> payload,
        out ProtocolErrorCode error)
    {
        if (frame.Length < ProtocolConstants.MinFrameSize ||
            frame.Length > ProtocolConstants.MaxFrameSize ||
            frame[0] != ProtocolConstants.Magic0 ||
            frame[1] != ProtocolConstants.Magic1)
        {
            header = default;
            payload = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        byte version = frame[2];
        MessageType type = (MessageType)frame[3];
        FrameFlags flags = (FrameFlags)(frame[4] & ProtocolConstants.ValidFlagsMask);
        uint sessionId = BinaryPrimitives.ReadUInt32LittleEndian(frame.Slice(5, 4));
        ulong counter = BinaryPrimitives.ReadUInt64LittleEndian(frame.Slice(9, 8));

        header = new FrameHeader(version, type, flags, sessionId, counter);

        if (version != ProtocolConstants.Version1)
        {
            payload = default;
            error = ProtocolErrorCode.UnsupportedVersion;
            return false;
        }

        if (!ProtocolConstants.IsDefinedV1Type(type))
        {
            payload = default;
            error = ProtocolErrorCode.UnknownType;
            return false;
        }

        payload = frame.Slice(ProtocolConstants.HeaderSize);
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadEncryptedHeader(
        ReadOnlySpan<byte> frame,
        out FrameHeader header,
        out ReadOnlySpan<byte> ciphertextPayload,
        out ReadOnlySpan<byte> aeadTag,
        out ProtocolErrorCode error)
    {
        if (!TryReadHeader(frame, out header, out ReadOnlySpan<byte> rawPayload, out error))
        {
            ciphertextPayload = default;
            aeadTag = default;
            return false;
        }

        if ((header.Flags & FrameFlags.Encrypted) == 0 ||
            rawPayload.Length < ProtocolConstants.AeadTagSize)
        {
            ciphertextPayload = default;
            aeadTag = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        if (header.Counter == 0)
        {
            ciphertextPayload = default;
            aeadTag = default;
            error = ProtocolErrorCode.ReplayDetected;
            return false;
        }

        int cipherLen = rawPayload.Length - ProtocolConstants.AeadTagSize;
        ciphertextPayload = rawPayload.Slice(0, cipherLen);
        aeadTag = rawPayload.Slice(cipherLen, ProtocolConstants.AeadTagSize);
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadReliablePrefix(
        ReadOnlySpan<byte> payload,
        out ReliablePrefix prefix,
        out ReadOnlySpan<byte> body,
        out ProtocolErrorCode error)
    {
        if (payload.Length < ProtocolConstants.ReliablePrefixSize)
        {
            prefix = default;
            body = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        ushort msgId = BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(0, 2));
        byte attempt = payload[2];
        byte reserved = payload[3];

        if (msgId == 0 || reserved != 0)
        {
            prefix = default;
            body = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        prefix = new ReliablePrefix(msgId, attempt, reserved);
        body = payload.Slice(ProtocolConstants.ReliablePrefixSize);
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryUnwrapReliable(
        in FrameHeader header,
        ReadOnlySpan<byte> payload,
        out bool hasReliable,
        out ReliablePrefix reliable,
        out ReadOnlySpan<byte> body,
        out ProtocolErrorCode error)
    {
        bool isReliable = (header.Flags & FrameFlags.Reliable) != 0;
        switch (header.Type)
        {
            case MessageType.Keyboard:
            case MessageType.HsMsg:
            case MessageType.Config:
            case MessageType.Layout:
                if (!isReliable)
                {
                    hasReliable = false;
                    reliable = default;
                    body = default;
                    error = ProtocolErrorCode.MalformedFrame;
                    return false;
                }
                break;

            case MessageType.State:
            case MessageType.Mouse:
            case MessageType.Ack:
            case MessageType.Error:
            case MessageType.DiscoverReq:
            case MessageType.DiscoverResp:
            case MessageType.Rumble:
                if (isReliable)
                {
                    hasReliable = false;
                    reliable = default;
                    body = default;
                    error = ProtocolErrorCode.MalformedFrame;
                    return false;
                }
                break;
        }

        if (isReliable)
        {
            hasReliable = true;
            return TryReadReliablePrefix(payload, out reliable, out body, out error);
        }

        hasReliable = false;
        reliable = default;
        body = payload;
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadStateFrame(
        ReadOnlySpan<byte> frame,
        out FrameHeader header,
        out StatePayload state,
        out ProtocolErrorCode error)
    {
        if (!TryReadHeader(frame, out header, out ReadOnlySpan<byte> payload, out error))
        {
            state = default;
            return false;
        }

        if (header.Type != MessageType.State ||
            (header.Flags & (FrameFlags.Reliable | FrameFlags.Encrypted)) != 0)
        {
            state = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        return TryReadState(payload, out state, out error);
    }

    public static bool TryReadState(
        ReadOnlySpan<byte> payload,
        out StatePayload state,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.StatePayloadSize)
        {
            state = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        PadButtons buttons = (PadButtons)(BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(0, 2)) & ProtocolConstants.ValidButtonMask);
        PadButtons latch = (PadButtons)(BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(2, 2)) & ProtocolConstants.ValidButtonMask);

        state = new StatePayload(
            buttons,
            latch,
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(4, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(6, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(8, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(10, 2)),
            payload[12],
            payload[13],
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(14, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(16, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(18, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(20, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(22, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(24, 2)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(26, 2)),
            BinaryPrimitives.ReadUInt64LittleEndian(payload.Slice(28, 8)));
        error = ProtocolErrorCode.None;
        return true;
    }
}
