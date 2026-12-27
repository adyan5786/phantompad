using System.Buffers.Binary;
using System.Text;
using System.Text.Unicode;

namespace PhantomPad.Core.Protocol;

public static partial class FrameReader
{
    public static bool TryReadAck(
        ReadOnlySpan<byte> payload,
        out AckPayload ack,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.AckPayloadSize)
        {
            ack = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        ack = new AckPayload(
            BinaryPrimitives.ReadUInt64LittleEndian(payload.Slice(0, 8)),
            BinaryPrimitives.ReadUInt64LittleEndian(payload.Slice(8, 8)),
            BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(16, 4)),
            BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(20, 4)),
            BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(24, 4)),
            payload[28],
            payload[29],
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(30, 2)));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadPing(
        ReadOnlySpan<byte> payload,
        out PingPayload ping,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.PingPayloadSize)
        {
            ping = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        ping = new PingPayload(BinaryPrimitives.ReadUInt64LittleEndian(payload));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadPong(
        ReadOnlySpan<byte> payload,
        out PongPayload pong,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.PongPayloadSize)
        {
            pong = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        pong = new PongPayload(
            BinaryPrimitives.ReadUInt64LittleEndian(payload.Slice(0, 8)),
            BinaryPrimitives.ReadUInt64LittleEndian(payload.Slice(8, 8)));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadBye(
        ReadOnlySpan<byte> body,
        out ByePayload bye,
        out ProtocolErrorCode error)
    {
        if (body.Length != ProtocolConstants.ByeBodySize ||
            body[0] > (byte)ByeReason.Idle)
        {
            bye = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        bye = new ByePayload(
            (ByeReason)body[0],
            (ProtocolErrorCode)BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(1, 2)),
            body[3]);
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadError(
        ReadOnlySpan<byte> payload,
        out ErrorPayload errPayload,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.ErrorPayloadSize)
        {
            errPayload = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        errPayload = new ErrorPayload(
            (ProtocolErrorCode)BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(0, 2)),
            payload[2],
            payload[3],
            payload[4],
            payload[5],
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(6, 2)),
            BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(8, 4)));
        error = ProtocolErrorCode.None;
        return true;
    }

#if DEV_INSECURE_LINK
    public static bool TryReadHello(
        ReadOnlySpan<byte> payload,
        out HelloPayload hello,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.HelloPayloadSize ||
            !Bytes16.TryFrom(payload.Slice(4, Bytes16.Size), out Bytes16 clientId) ||
            !Bytes16.TryFrom(payload.Slice(20, Bytes16.Size), out Bytes16 clientNonce))
        {
            hello = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        hello = new HelloPayload(
            payload[0],
            payload[1],
            (ProtocolCapabilities)BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(2, 2)),
            clientId,
            clientNonce,
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(36, 2)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(38, 2)));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadHelloAck(
        ReadOnlySpan<byte> payload,
        out HelloAckPayload helloAck,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.HelloAckPayloadSize ||
            payload[3] > 1 ||
            !Bytes16.TryFrom(payload.Slice(8, Bytes16.Size), out Bytes16 hostId) ||
            !Bytes16.TryFrom(payload.Slice(24, Bytes16.Size), out Bytes16 hostNonce))
        {
            helloAck = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        helloAck = new HelloAckPayload(
            payload[0],
            payload[1],
            payload[2],
            payload[3] != 0,
            (ProtocolCapabilities)BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(4, 2)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(6, 2)),
            hostId,
            hostNonce);
        error = ProtocolErrorCode.None;
        return true;
    }
#endif

    public static bool TryReadHsMsg(
        ReadOnlySpan<byte> body,
        out HsMsgPayload hsMsg,
        out ProtocolErrorCode error)
    {
        if (!TryReadHsMsgSpan(body, out HsPattern pattern, out byte msgIndex, out ReadOnlySpan<byte> noiseBytes, out error))
        {
            hsMsg = default;
            return false;
        }

        hsMsg = new HsMsgPayload(pattern, msgIndex, noiseBytes.ToArray());
        return true;
    }

    public static bool TryReadHsMsgSpan(
        ReadOnlySpan<byte> body,
        out HsPattern pattern,
        out byte msgIndex,
        out ReadOnlySpan<byte> noiseBytes,
        out ProtocolErrorCode error)
    {
        if (body.Length < ProtocolConstants.HsMsgFixedBodySize)
        {
            pattern = default;
            msgIndex = 0;
            noiseBytes = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        pattern = (HsPattern)body[0];
        msgIndex = body[1];
        bool validMeta = pattern switch
        {
            HsPattern.XX => msgIndex < 3,
            HsPattern.IK => msgIndex < 2,
            _ => false,
        };
        if (!validMeta)
        {
            pattern = default;
            msgIndex = 0;
            noiseBytes = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        ushort noiseLen = BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(2, 2));
        if (noiseLen > ProtocolConstants.MaxHsMsgNoiseBytes ||
            body.Length != ProtocolConstants.HsMsgFixedBodySize + noiseLen)
        {
            pattern = default;
            msgIndex = 0;
            noiseBytes = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        noiseBytes = body.Slice(ProtocolConstants.HsMsgFixedBodySize, noiseLen);
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadDiscoverReq(
        ReadOnlySpan<byte> payload,
        out DiscoverReqPayload discoverReq,
        out ProtocolErrorCode error)
    {
        if (payload.Length < ProtocolConstants.DiscoverReqPayloadSize)
        {
            discoverReq = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        discoverReq = new DiscoverReqPayload(
            payload[0],
            payload[1],
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(2, 2)),
            BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(4, 4)));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadDiscoverResp(
        ReadOnlySpan<byte> payload,
        out DiscoverRespPayload discoverResp,
        out ProtocolErrorCode error)
    {
        if (payload.Length < ProtocolConstants.DiscoverRespFixedPayloadSize ||
            payload[26] > 1)
        {
            discoverResp = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        int nameLen = payload[27];
        if (nameLen > ProtocolConstants.MaxHostNameBytes ||
            payload.Length != ProtocolConstants.DiscoverRespFixedPayloadSize + nameLen)
        {
            discoverResp = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        ReadOnlySpan<byte> nameBytes = payload.Slice(28, nameLen);
        if (!Utf8.IsValid(nameBytes) ||
            !Bytes16.TryFrom(payload.Slice(8, Bytes16.Size), out Bytes16 hostId))
        {
            discoverResp = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        discoverResp = new DiscoverRespPayload(
            payload[0],
            payload[1],
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(2, 2)),
            BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(4, 4)),
            hostId,
            (ProtocolCapabilities)BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(24, 2)),
            payload[26] != 0,
            Encoding.UTF8.GetString(nameBytes));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadConfig(
        ReadOnlySpan<byte> body,
        out ConfigPayload config,
        out ProtocolErrorCode error)
    {
        if (body.Length != ProtocolConstants.ConfigBodySize)
        {
            config = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        ushort inputRateHz = BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(0, 2));
        if (inputRateHz < ProtocolConstants.MinInputRateHz ||
            inputRateHz > ProtocolConstants.MaxInputRateHz)
        {
            config = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        config = new ConfigPayload(
            inputRateHz,
            BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(2, 2)),
            (ConfigFeatures)BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(4, 2)),
            BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(6, 2)));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadLayout(
        ReadOnlySpan<byte> body,
        out LayoutPayload layout,
        out ProtocolErrorCode error)
    {
        if (body.Length < ProtocolConstants.LayoutFixedBodySize)
        {
            layout = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        ushort chunkIndex = BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(4, 2));
        ushort totalChunks = BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(6, 2));
        ushort chunkLen = BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(8, 2));

        if (totalChunks == 0 ||
            chunkIndex >= totalChunks ||
            chunkLen > ProtocolConstants.MaxLayoutChunkBytes ||
            body.Length != ProtocolConstants.LayoutFixedBodySize + chunkLen)
        {
            layout = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        layout = new LayoutPayload(
            BinaryPrimitives.ReadUInt32LittleEndian(body.Slice(0, 4)),
            chunkIndex,
            totalChunks,
            body.Slice(10, chunkLen).ToArray());
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadRumble(
        ReadOnlySpan<byte> payload,
        out RumblePayload rumble,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.RumblePayloadSize)
        {
            rumble = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        rumble = new RumblePayload(
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(0, 2)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(2, 2)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(4, 2)));
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadKeyboardFrame(
        ReadOnlySpan<byte> frame,
        out FrameHeader header,
        out ReliablePrefix reliable,
        out KeyboardPayload keyboard,
        out ProtocolErrorCode error)
    {
        if (!TryReadHeader(frame, out header, out ReadOnlySpan<byte> payload, out error))
        {
            reliable = default;
            keyboard = default;
            return false;
        }

        if (header.Type != MessageType.Keyboard ||
            (header.Flags & FrameFlags.Reliable) == 0 ||
            (header.Flags & FrameFlags.Encrypted) != 0)
        {
            reliable = default;
            keyboard = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        if (!TryReadReliablePrefix(payload, out reliable, out ReadOnlySpan<byte> body, out error))
        {
            keyboard = default;
            return false;
        }

        return TryReadKeyboard(body, out keyboard, out error);
    }

    public static bool TryReadKeyboard(
        ReadOnlySpan<byte> body,
        out KeyboardPayload keyboard,
        out ProtocolErrorCode error)
    {
        if (body.Length != ProtocolConstants.KeyboardBodySize)
        {
            keyboard = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        byte action = body[0];
        PcKeyCode keyCode = (PcKeyCode)BinaryPrimitives.ReadUInt16LittleEndian(body.Slice(1, 2));
        byte modifiers = body[3];
        uint reserved = BinaryPrimitives.ReadUInt32LittleEndian(body.Slice(4, 4));

        if (action > (byte)KeyboardAction.Up ||
            !keyCode.IsDefined() ||
            (modifiers & ~ProtocolConstants.ValidKeyboardModifiersMask) != 0 ||
            reserved != 0)
        {
            keyboard = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        keyboard = new KeyboardPayload((KeyboardAction)action, keyCode, (KeyboardModifiers)modifiers, reserved);
        error = ProtocolErrorCode.None;
        return true;
    }

    public static bool TryReadMouseFrame(
        ReadOnlySpan<byte> frame,
        out FrameHeader header,
        out MousePayload mouse,
        out ProtocolErrorCode error)
    {
        if (!TryReadHeader(frame, out header, out ReadOnlySpan<byte> payload, out error))
        {
            mouse = default;
            return false;
        }

        if (header.Type != MessageType.Mouse ||
            (header.Flags & (FrameFlags.Reliable | FrameFlags.Encrypted)) != 0)
        {
            mouse = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        return TryReadMouse(payload, out mouse, out error);
    }

    public static bool TryReadMouse(
        ReadOnlySpan<byte> payload,
        out MousePayload mouse,
        out ProtocolErrorCode error)
    {
        if (payload.Length != ProtocolConstants.MousePayloadSize)
        {
            mouse = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        byte buttons = payload[8];
        byte flags = payload[9];
        ushort reserved = BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(10, 2));

        if ((buttons & ~ProtocolConstants.ValidMouseButtonsMask) != 0 ||
            flags != 0 ||
            reserved != 0)
        {
            mouse = default;
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        mouse = new MousePayload(
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(0, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(2, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(4, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.Slice(6, 2)),
            (MouseButtons)buttons,
            flags,
            reserved);
        error = ProtocolErrorCode.None;
        return true;
    }
}
