using System.Buffers.Binary;
using System.Text;

namespace PhantomPad.Core.Protocol;

public static class FrameWriter
{
    public static bool TryWriteStreamFrame(
        Span<byte> destination,
        ReadOnlySpan<byte> frame,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if (frame.Length < ProtocolConstants.MinFrameSize ||
            frame.Length > ProtocolConstants.MaxFrameSize ||
            destination.Length < ProtocolConstants.StreamLengthPrefixSize + frame.Length)
        {
            return false;
        }

        BinaryPrimitives.WriteUInt16LittleEndian(destination, (ushort)frame.Length);
        frame.CopyTo(destination.Slice(ProtocolConstants.StreamLengthPrefixSize));
        bytesWritten = ProtocolConstants.StreamLengthPrefixSize + frame.Length;
        return true;
    }

    public static bool TryWriteHeader(
        Span<byte> destination,
        scoped in FrameHeader header,
        out int bytesWritten)
    {
        if (destination.Length < ProtocolConstants.HeaderSize)
        {
            bytesWritten = 0;
            return false;
        }

        destination[0] = ProtocolConstants.Magic0;
        destination[1] = ProtocolConstants.Magic1;
        destination[2] = header.Version;
        destination[3] = (byte)header.Type;
        destination[4] = (byte)((byte)header.Flags & ProtocolConstants.ValidFlagsMask);
        BinaryPrimitives.WriteUInt32LittleEndian(destination.Slice(5, 4), header.SessionId);
        BinaryPrimitives.WriteUInt64LittleEndian(destination.Slice(9, 8), header.Counter);
        bytesWritten = ProtocolConstants.HeaderSize;
        return true;
    }

    public static bool TryWriteReliablePrefix(
        Span<byte> destination,
        scoped in ReliablePrefix prefix,
        out int bytesWritten)
    {
        if (prefix.MsgId == 0 || destination.Length < ProtocolConstants.ReliablePrefixSize)
        {
            bytesWritten = 0;
            return false;
        }

        BinaryPrimitives.WriteUInt16LittleEndian(destination.Slice(0, 2), prefix.MsgId);
        destination[2] = prefix.Attempt;
        destination[3] = 0;
        bytesWritten = ProtocolConstants.ReliablePrefixSize;
        return true;
    }

    public static bool TryWriteState(
        Span<byte> destination,
        in FrameHeader header,
        in StatePayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.State, ProtocolConstants.StatePayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(0, 2), (ushort)((ushort)payload.Buttons & ProtocolConstants.ValidButtonMask));
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(2, 2), (ushort)((ushort)payload.Latch & ProtocolConstants.ValidButtonMask));
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(4, 2), payload.LeftX);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(6, 2), payload.LeftY);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(8, 2), payload.RightX);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(10, 2), payload.RightY);
        body[12] = payload.LeftTrigger;
        body[13] = payload.RightTrigger;
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(14, 2), payload.GyroX);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(16, 2), payload.GyroY);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(18, 2), payload.GyroZ);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(20, 2), payload.AccelX);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(22, 2), payload.AccelY);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(24, 2), payload.AccelZ);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(26, 2), payload.MotionFlags);
        BinaryPrimitives.WriteUInt64LittleEndian(body.Slice(28, 8), payload.PhoneTimestampUs);
        return true;
    }

    public static bool TryWriteAck(
        Span<byte> destination,
        in FrameHeader header,
        in AckPayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.Ack, ProtocolConstants.AckPayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt64LittleEndian(body.Slice(0, 8), payload.AckCounter);
        BinaryPrimitives.WriteUInt64LittleEndian(body.Slice(8, 8), payload.EchoedPhoneTimestampUs);
        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(16, 4), payload.RxReceived);
        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(20, 4), payload.RxLost);
        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(24, 4), payload.RxOutOfOrder);
        body[28] = payload.HostLoadPct;
        body[29] = payload.HostQueueDepth;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(30, 2), payload.AckMsgId);
        return true;
    }

    public static bool TryWritePing(
        Span<byte> destination,
        in FrameHeader header,
        in PingPayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.Ping, ProtocolConstants.PingPayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt64LittleEndian(body, payload.SenderTimestampUs);
        return true;
    }

    public static bool TryWritePong(
        Span<byte> destination,
        in FrameHeader header,
        in PongPayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.Pong, ProtocolConstants.PongPayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt64LittleEndian(body.Slice(0, 8), payload.EchoedTimestampUs);
        BinaryPrimitives.WriteUInt64LittleEndian(body.Slice(8, 8), payload.ResponderTimestampUs);
        return true;
    }

    public static bool TryWriteBye(
        Span<byte> destination,
        in FrameHeader header,
        in ByePayload payload,
        in ReliablePrefix? reliable,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if ((byte)payload.Reason > (byte)ByeReason.Idle)
        {
            return false;
        }

        Span<byte> body;
        if ((header.Flags & FrameFlags.Reliable) != 0)
        {
            if (reliable is null || !TryBeginReliable(destination, header, MessageType.Bye, reliable.Value, ProtocolConstants.ByeBodySize, out body, out bytesWritten))
            {
                return false;
            }
        }
        else
        {
            if (reliable is not null || !TryBeginUnreliable(destination, header, MessageType.Bye, ProtocolConstants.ByeBodySize, out body, out bytesWritten))
            {
                return false;
            }
        }

        body[0] = (byte)payload.Reason;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(1, 2), (ushort)payload.ErrorCode);
        body[3] = 0;
        return true;
    }

    public static bool TryWriteError(
        Span<byte> destination,
        in FrameHeader header,
        in ErrorPayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.Error, ProtocolConstants.ErrorPayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(0, 2), (ushort)payload.ErrorCode);
        body[2] = payload.OffendingType;
        body[3] = payload.OffendingVersion;
        body[4] = payload.MinVersion;
        body[5] = payload.MaxVersion;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(6, 2), payload.Detail);
        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(8, 4), payload.OffendingCounterLow);
        return true;
    }

#if DEV_INSECURE_LINK
    public static bool TryWriteHello(
        Span<byte> destination,
        in FrameHeader header,
        in HelloPayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.Hello, ProtocolConstants.HelloPayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        body[0] = payload.MinVersion;
        body[1] = payload.MaxVersion;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(2, 2), (ushort)payload.Capabilities);
        payload.ClientId.TryWriteTo(body.Slice(4, Bytes16.Size));
        payload.ClientNonce.TryWriteTo(body.Slice(20, Bytes16.Size));
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(36, 2), payload.PreferredTickHz);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(38, 2), 0);
        return true;
    }

    public static bool TryWriteHelloAck(
        Span<byte> destination,
        in FrameHeader header,
        in HelloAckPayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.HelloAck, ProtocolConstants.HelloAckPayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        body[0] = payload.SelectedVersion;
        body[1] = payload.MinVersion;
        body[2] = payload.MaxVersion;
        body[3] = payload.AuthRequired ? (byte)1 : (byte)0;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(4, 2), (ushort)payload.Capabilities);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(6, 2), payload.NegotiatedTickHz);
        payload.HostId.TryWriteTo(body.Slice(8, Bytes16.Size));
        payload.HostNonce.TryWriteTo(body.Slice(24, Bytes16.Size));
        return true;
    }
#endif

    public static bool TryWriteHsMsg(
        Span<byte> destination,
        in FrameHeader header,
        in ReliablePrefix reliable,
        in HsMsgPayload payload,
        out int bytesWritten) =>
        TryWriteHsMsg(destination, header, reliable, payload.HsPattern, payload.MsgIndex, payload.NoiseBytes.Span, out bytesWritten);

    public static bool TryWriteHsMsg(
        Span<byte> destination,
        in FrameHeader header,
        in ReliablePrefix reliable,
        HsPattern hsPattern,
        byte msgIndex,
        ReadOnlySpan<byte> noiseBytes,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if (!IsValidHsMsgMeta(hsPattern, msgIndex) ||
            noiseBytes.Length > ProtocolConstants.MaxHsMsgNoiseBytes)
        {
            return false;
        }

        if (!TryBeginReliable(destination, header, MessageType.HsMsg, reliable, ProtocolConstants.HsMsgFixedBodySize + noiseBytes.Length, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        body[0] = (byte)hsPattern;
        body[1] = msgIndex;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(2, 2), (ushort)noiseBytes.Length);
        noiseBytes.CopyTo(body.Slice(4));
        return true;
    }

    private static bool IsValidHsMsgMeta(HsPattern hsPattern, byte msgIndex) => hsPattern switch
    {
        HsPattern.XX => msgIndex < 3,
        HsPattern.IK => msgIndex < 2,
        _ => false,
    };

    public static bool TryWriteDiscoverReq(
        Span<byte> destination,
        in FrameHeader header,
        in DiscoverReqPayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.DiscoverReq, ProtocolConstants.DiscoverReqPayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        body[0] = payload.MinVersion;
        body[1] = payload.MaxVersion;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(2, 2), 0);
        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(4, 4), payload.ProbeTag);
        body.Slice(8).Clear();
        return true;
    }

    public static bool TryWriteDiscoverResp(
        Span<byte> destination,
        in FrameHeader header,
        in DiscoverRespPayload payload,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if (payload.HostName is null)
        {
            return false;
        }

        int nameLen = Encoding.UTF8.GetByteCount(payload.HostName);
        if (nameLen > ProtocolConstants.MaxHostNameBytes)
        {
            return false;
        }

        if (!TryBeginUnreliable(destination, header, MessageType.DiscoverResp, ProtocolConstants.DiscoverRespFixedPayloadSize + nameLen, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        body[0] = payload.MinVersion;
        body[1] = payload.MaxVersion;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(2, 2), payload.UdpPort);
        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(4, 4), payload.EchoedProbeTag);
        payload.HostId.TryWriteTo(body.Slice(8, Bytes16.Size));
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(24, 2), (ushort)payload.Capabilities);
        body[26] = payload.Busy ? (byte)1 : (byte)0;
        body[27] = (byte)nameLen;
        Encoding.UTF8.GetBytes(payload.HostName, body.Slice(28, nameLen));
        return true;
    }

    public static bool TryWriteConfig(
        Span<byte> destination,
        in FrameHeader header,
        in ReliablePrefix reliable,
        in ConfigPayload payload,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if (payload.InputRateHz < ProtocolConstants.MinInputRateHz ||
            payload.InputRateHz > ProtocolConstants.MaxInputRateHz)
        {
            return false;
        }

        if (!TryBeginReliable(destination, header, MessageType.Config, reliable, ProtocolConstants.ConfigBodySize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(0, 2), payload.InputRateHz);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(2, 2), payload.IdleTimeoutSec);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(4, 2), (ushort)payload.ActiveFeatures);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(6, 2), 0);
        return true;
    }

    public static bool TryWriteLayout(
        Span<byte> destination,
        in FrameHeader header,
        in ReliablePrefix reliable,
        in LayoutPayload payload,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if (payload.TotalChunks == 0 ||
            payload.ChunkIndex >= payload.TotalChunks ||
            payload.ChunkData.Length > ProtocolConstants.MaxLayoutChunkBytes)
        {
            return false;
        }

        int chunkLen = payload.ChunkData.Length;
        if (!TryBeginReliable(destination, header, MessageType.Layout, reliable, ProtocolConstants.LayoutFixedBodySize + chunkLen, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(0, 4), payload.LayoutHash);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(4, 2), payload.ChunkIndex);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(6, 2), payload.TotalChunks);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(8, 2), (ushort)chunkLen);
        payload.ChunkData.Span.CopyTo(body.Slice(10, chunkLen));
        return true;
    }

    public static bool TryWriteRumble(
        Span<byte> destination,
        in FrameHeader header,
        in RumblePayload payload,
        out int bytesWritten)
    {
        if (!TryBeginUnreliable(destination, header, MessageType.Rumble, ProtocolConstants.RumblePayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(0, 2), payload.LeftMotor);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(2, 2), payload.RightMotor);
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(4, 2), payload.DurationMs);
        return true;
    }

    public static bool TryWriteKeyboard(
        Span<byte> destination,
        in FrameHeader header,
        in ReliablePrefix reliable,
        in KeyboardPayload payload,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if ((byte)payload.Action > (byte)KeyboardAction.Up ||
            !payload.KeyCode.IsDefined() ||
            ((byte)payload.Modifiers & ~ProtocolConstants.ValidKeyboardModifiersMask) != 0 ||
            payload.Reserved != 0)
        {
            return false;
        }

        if (!TryBeginReliable(destination, header, MessageType.Keyboard, reliable, ProtocolConstants.KeyboardBodySize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        body[0] = (byte)payload.Action;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(1, 2), (ushort)payload.KeyCode);
        body[3] = (byte)payload.Modifiers;
        BinaryPrimitives.WriteUInt32LittleEndian(body.Slice(4, 4), 0);
        return true;
    }

    public static bool TryWriteMouse(
        Span<byte> destination,
        in FrameHeader header,
        in MousePayload payload,
        out int bytesWritten)
    {
        bytesWritten = 0;
        if (((byte)payload.Buttons & ~ProtocolConstants.ValidMouseButtonsMask) != 0 ||
            payload.Flags != 0 ||
            payload.Reserved != 0)
        {
            return false;
        }

        if (!TryBeginUnreliable(destination, header, MessageType.Mouse, ProtocolConstants.MousePayloadSize, out Span<byte> body, out bytesWritten))
        {
            return false;
        }

        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(0, 2), payload.Dx);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(2, 2), payload.Dy);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(4, 2), payload.WheelY);
        BinaryPrimitives.WriteInt16LittleEndian(body.Slice(6, 2), payload.WheelX);
        body[8] = (byte)payload.Buttons;
        body[9] = 0;
        BinaryPrimitives.WriteUInt16LittleEndian(body.Slice(10, 2), 0);
        return true;
    }

    private static bool TryBeginUnreliable(
        Span<byte> destination,
        scoped in FrameHeader header,
        MessageType expectedType,
        int bodySize,
        out Span<byte> bodySpan,
        out int totalBytes)
    {
        int size = ProtocolConstants.HeaderSize + bodySize;
        if (header.Type != expectedType ||
            (header.Flags & FrameFlags.Reliable) != 0 ||
            size > ProtocolConstants.MaxFrameSize ||
            destination.Length < size)
        {
            bodySpan = default;
            totalBytes = 0;
            return false;
        }

        TryWriteHeader(destination, header, out _);
        bodySpan = destination.Slice(ProtocolConstants.HeaderSize, bodySize);
        totalBytes = size;
        return true;
    }

    private static bool TryBeginReliable(
        Span<byte> destination,
        scoped in FrameHeader header,
        MessageType expectedType,
        scoped in ReliablePrefix reliable,
        int bodySize,
        out Span<byte> bodySpan,
        out int totalBytes)
    {
        int size = ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize + bodySize;
        if (header.Type != expectedType ||
            (header.Flags & FrameFlags.Reliable) == 0 ||
            reliable.MsgId == 0 ||
            size > ProtocolConstants.MaxFrameSize ||
            destination.Length < size)
        {
            bodySpan = default;
            totalBytes = 0;
            return false;
        }

        TryWriteHeader(destination, header, out _);
        TryWriteReliablePrefix(destination.Slice(ProtocolConstants.HeaderSize), reliable, out _);
        bodySpan = destination.Slice(ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize, bodySize);
        totalBytes = size;
        return true;
    }
}
