using System.Text;
using System.Text.Json;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using Xunit;

namespace PhantomPad.Core.Tests.Protocol;

public sealed class ProtocolVectorTests
{
    private static readonly string[] ValidVectorFiles =
    [
        "input.json",
        "pc-input.json",
        "link.json",
        "handshake.json",
        "discovery.json",
        "control.json",
    ];

    private static readonly string[] MalformedVectorFiles =
    [
        "malformed.json",
        "pc-input.json",
    ];

    public static IEnumerable<object[]> GetValidVectors()
    {
        foreach (string file in ValidVectorFiles)
        {
            using JsonDocument doc = JsonDocument.Parse(File.ReadAllText(RepoPathHelper.GetVectorFilePath(file)));
            foreach (JsonElement vector in doc.RootElement.GetProperty("vectors").EnumerateArray())
            {
#if !DEV_INSECURE_LINK
                string? type = vector.GetProperty("type").GetString();
                if (type is "HELLO" or "HELLO_ACK")
                    continue;
#endif
                yield return [file, vector.GetProperty("name").GetString()!, vector.GetRawText()];
            }
        }
    }

    public static IEnumerable<object[]> GetMalformedCases()
    {
        foreach (string file in MalformedVectorFiles)
        {
            using JsonDocument doc = JsonDocument.Parse(File.ReadAllText(RepoPathHelper.GetVectorFilePath(file)));
            foreach (JsonElement item in doc.RootElement.GetProperty("cases").EnumerateArray())
            {
                yield return [item.GetProperty("name").GetString()!, item.GetRawText()];
            }
        }
    }

    [Theory]
    [MemberData(nameof(GetValidVectors))]
    public void ValidVector_DecodesMatchesFields_AndReencodesIdentically(string file, string name, string vectorJson)
    {
        _ = (file, name);
        using JsonDocument doc = JsonDocument.Parse(vectorJson);
        JsonElement vec = doc.RootElement;

        byte[] frameBytes = Convert.FromHexString(vec.GetProperty("frameHex").GetString()!);
        Assert.Equal(vec.GetProperty("frameBytes").GetInt32(), frameBytes.Length);

        Assert.True(FrameReader.TryReadHeader(frameBytes, out FrameHeader header, out ReadOnlySpan<byte> payload, out ProtocolErrorCode err));
        Assert.Equal(ProtocolErrorCode.None, err);
        AssertHeaderMatches(vec.GetProperty("header"), header);

        Assert.True(FrameReader.TryUnwrapReliable(header, payload, out bool hasReliable, out ReliablePrefix reliable, out ReadOnlySpan<byte> body, out err));
        Assert.Equal(ProtocolErrorCode.None, err);

        if (vec.TryGetProperty("reliablePrefix", out JsonElement relElem))
        {
            Assert.True(hasReliable);
            Assert.Equal(relElem.GetProperty("msgId").GetUInt16(), reliable.MsgId);
            Assert.Equal(relElem.GetProperty("attempt").GetByte(), reliable.Attempt);
            Assert.Equal(relElem.GetProperty("reserved").GetByte(), reliable.Reserved);
        }
        else
        {
            Assert.False(hasReliable);
        }

        Span<byte> reencoded = stackalloc byte[ProtocolConstants.MaxFrameSize];
        int written = AssertPayloadAndReencode(header, hasReliable ? reliable : null, body, vec.GetProperty("payload"), reencoded);
        Assert.Equal(frameBytes, reencoded[..written].ToArray());

        if (vec.TryGetProperty("streamFrameHex", out JsonElement streamElem))
        {
            byte[] streamBytes = Convert.FromHexString(streamElem.GetString()!);
            Assert.True(FrameReader.TryReadStreamFrame(streamBytes, out ReadOnlySpan<byte> streamedFrame, out int consumed, out err));
            Assert.Equal(ProtocolErrorCode.None, err);
            Assert.Equal(streamBytes.Length, consumed);
            Assert.Equal(frameBytes, streamedFrame.ToArray());

            Span<byte> reencodedStream = stackalloc byte[ProtocolConstants.MaxFrameSize + 2];
            Assert.True(FrameWriter.TryWriteStreamFrame(reencodedStream, reencoded[..written], out int streamWritten));
            Assert.Equal(streamBytes, reencodedStream[..streamWritten].ToArray());
        }
    }

    [Theory]
    [MemberData(nameof(GetValidVectors))]
    public void ValidVector_TruncatedCopies_AreAllRejected(string file, string name, string vectorJson)
    {
        _ = (file, name);
        using JsonDocument doc = JsonDocument.Parse(vectorJson);
        JsonElement vec = doc.RootElement;
        byte[] frameBytes = Convert.FromHexString(vec.GetProperty("frameHex").GetString()!);

        for (int len = 0; len < frameBytes.Length; len++)
        {
            ReadOnlySpan<byte> truncated = frameBytes.AsSpan(0, len);
            bool parsed = TryParseFullFrame(truncated, out ProtocolErrorCode err);
            Assert.False(parsed, $"Expected truncated length {len}/{frameBytes.Length} to be rejected.");
            Assert.Equal(ProtocolErrorCode.MalformedFrame, err);
        }

        if (vec.TryGetProperty("streamFrameHex", out JsonElement streamElem))
        {
            byte[] streamBytes = Convert.FromHexString(streamElem.GetString()!);
            for (int len = 0; len < streamBytes.Length; len++)
            {
                Assert.False(FrameReader.TryReadStreamFrame(streamBytes.AsSpan(0, len), out _, out _, out ProtocolErrorCode err));
                Assert.Equal(ProtocolErrorCode.MalformedFrame, err);
            }
        }
    }

    [Theory]
    [MemberData(nameof(GetMalformedCases))]
    public void MalformedVector_IsRejectedWithExpectedError(string name, string caseJson)
    {
        _ = name;
        using JsonDocument doc = JsonDocument.Parse(caseJson);
        JsonElement c = doc.RootElement;

        ProtocolErrorCode expected = (ProtocolErrorCode)c.GetProperty("expectedErrorCode").GetUInt16();
        string transport = c.GetProperty("transport").GetString()!;

        if (transport == "stream")
        {
            byte[] prefix = Convert.FromHexString(c.GetProperty("streamPrefixHex").GetString()!);
            Assert.False(FrameReader.TryReadStreamLength(prefix, out int declaredLen, out ProtocolErrorCode err));
            Assert.Equal(c.GetProperty("declaredFrameBytes").GetInt32(), declaredLen);
            Assert.Equal(expected, err);
            return;
        }

        byte[] frameBytes = Convert.FromHexString(c.GetProperty("frameHex").GetString()!);
        Assert.Equal(c.GetProperty("frameBytes").GetInt32(), frameBytes.Length);

        bool headerOk = FrameReader.TryReadHeader(frameBytes, out FrameHeader header, out ReadOnlySpan<byte> payload, out ProtocolErrorCode actualErr);
        if (!headerOk)
        {
            Assert.Equal(expected, actualErr);
            if (c.TryGetProperty("expectedReplyHex", out JsonElement replyElem))
            {
                Span<byte> replyBuf = stackalloc byte[ProtocolConstants.MaxFrameSize];
                FrameHeader replyHeader = new(ProtocolConstants.Version1, MessageType.Error, FrameFlags.None, 0, 0);
                ErrorPayload errPayload = new(
                    actualErr,
                    (byte)header.Type,
                    header.Version,
                    ProtocolConstants.Version1,
                    ProtocolConstants.Version1,
                    0,
                    (uint)header.Counter);
                Assert.True(FrameWriter.TryWriteError(replyBuf, replyHeader, errPayload, out int written));
                Assert.Equal(Convert.FromHexString(replyElem.GetString()!), replyBuf[..written].ToArray());
            }

            return;
        }

        Assert.False(TryParsePayload(header, payload, out actualErr));
        Assert.Equal(expected, actualErr);
    }

    internal static bool TryParseFullFrame(ReadOnlySpan<byte> frame, out ProtocolErrorCode error)
    {
        if (!FrameReader.TryReadHeader(frame, out FrameHeader header, out ReadOnlySpan<byte> payload, out error))
        {
            return false;
        }

        return TryParsePayload(header, payload, out error);
    }

    internal static bool TryParsePayload(in FrameHeader header, ReadOnlySpan<byte> payload, out ProtocolErrorCode error)
    {
        if ((header.Flags & FrameFlags.Encrypted) != 0)
        {
            error = ProtocolErrorCode.MalformedFrame;
            return false;
        }

        if (!FrameReader.TryUnwrapReliable(header, payload, out _, out _, out ReadOnlySpan<byte> body, out error))
        {
            return false;
        }

        return header.Type switch
        {
            MessageType.State => FrameReader.TryReadState(body, out _, out error),
            MessageType.Keyboard => FrameReader.TryReadKeyboard(body, out _, out error),
            MessageType.Mouse => FrameReader.TryReadMouse(body, out _, out error),
            MessageType.Ack => FrameReader.TryReadAck(body, out _, out error),
            MessageType.Ping => FrameReader.TryReadPing(body, out _, out error),
            MessageType.Pong => FrameReader.TryReadPong(body, out _, out error),
            MessageType.Bye => FrameReader.TryReadBye(body, out _, out error),
            MessageType.Error => FrameReader.TryReadError(body, out _, out error),
#if DEV_INSECURE_LINK
            MessageType.Hello => FrameReader.TryReadHello(body, out _, out error),
            MessageType.HelloAck => FrameReader.TryReadHelloAck(body, out _, out error),
#endif
            MessageType.HsMsg => FrameReader.TryReadHsMsg(body, out _, out error),
            MessageType.DiscoverReq => FrameReader.TryReadDiscoverReq(body, out _, out error),
            MessageType.DiscoverResp => FrameReader.TryReadDiscoverResp(body, out _, out error),
            MessageType.Config => FrameReader.TryReadConfig(body, out _, out error),
            MessageType.Layout => FrameReader.TryReadLayout(body, out _, out error),
            MessageType.Rumble => FrameReader.TryReadRumble(body, out _, out error),
            _ => false,
        };
    }

    private static void AssertHeaderMatches(JsonElement expected, FrameHeader actual)
    {
        Assert.Equal(expected.GetProperty("version").GetByte(), actual.Version);
        Assert.Equal((MessageType)expected.GetProperty("type").GetByte(), actual.Type);
        Assert.Equal((FrameFlags)expected.GetProperty("flags").GetByte(), actual.Flags);
        Assert.Equal(expected.GetProperty("sessionId").GetUInt32(), actual.SessionId);
        Assert.Equal(expected.GetProperty("counter").GetUInt64(), actual.Counter);
    }

    private static int AssertPayloadAndReencode(
        in FrameHeader header,
        ReliablePrefix? reliable,
        ReadOnlySpan<byte> body,
        JsonElement expected,
        Span<byte> destination)
    {
        int written;
        switch (header.Type)
        {
            case MessageType.State:
                Assert.True(FrameReader.TryReadState(body, out StatePayload state, out _));
                Assert.Equal((PadButtons)expected.GetProperty("buttons").GetUInt16(), state.Buttons);
                Assert.Equal((PadButtons)expected.GetProperty("latch").GetUInt16(), state.Latch);
                Assert.Equal(expected.GetProperty("leftX").GetInt16(), state.LeftX);
                Assert.Equal(expected.GetProperty("leftY").GetInt16(), state.LeftY);
                Assert.Equal(expected.GetProperty("rightX").GetInt16(), state.RightX);
                Assert.Equal(expected.GetProperty("rightY").GetInt16(), state.RightY);
                Assert.Equal(expected.GetProperty("leftTrigger").GetByte(), state.LeftTrigger);
                Assert.Equal(expected.GetProperty("rightTrigger").GetByte(), state.RightTrigger);
                Assert.Equal(expected.GetProperty("gyroX").GetInt16(), state.GyroX);
                Assert.Equal(expected.GetProperty("gyroY").GetInt16(), state.GyroY);
                Assert.Equal(expected.GetProperty("gyroZ").GetInt16(), state.GyroZ);
                Assert.Equal(expected.GetProperty("accelX").GetInt16(), state.AccelX);
                Assert.Equal(expected.GetProperty("accelY").GetInt16(), state.AccelY);
                Assert.Equal(expected.GetProperty("accelZ").GetInt16(), state.AccelZ);
                Assert.Equal(expected.GetProperty("motionFlags").GetUInt16(), state.MotionFlags);
                Assert.Equal(expected.GetProperty("phoneTimestampUs").GetUInt64(), state.PhoneTimestampUs);
                Assert.True(FrameWriter.TryWriteState(destination, header, state, out written));
                return written;

            case MessageType.Ack:
                Assert.True(FrameReader.TryReadAck(body, out AckPayload ack, out _));
                Assert.Equal(expected.GetProperty("ackCounter").GetUInt64(), ack.AckCounter);
                Assert.Equal(expected.GetProperty("echoedPhoneTimestampUs").GetUInt64(), ack.EchoedPhoneTimestampUs);
                Assert.Equal(expected.GetProperty("rxReceived").GetUInt32(), ack.RxReceived);
                Assert.Equal(expected.GetProperty("rxLost").GetUInt32(), ack.RxLost);
                Assert.Equal(expected.GetProperty("rxOutOfOrder").GetUInt32(), ack.RxOutOfOrder);
                Assert.Equal(expected.GetProperty("hostLoadPct").GetByte(), ack.HostLoadPct);
                Assert.Equal(expected.GetProperty("hostQueueDepth").GetByte(), ack.HostQueueDepth);
                Assert.Equal(expected.GetProperty("ackMsgId").GetUInt16(), ack.AckMsgId);
                Assert.True(FrameWriter.TryWriteAck(destination, header, ack, out written));
                return written;

            case MessageType.Ping:
                Assert.True(FrameReader.TryReadPing(body, out PingPayload ping, out _));
                Assert.Equal(expected.GetProperty("senderTimestampUs").GetUInt64(), ping.SenderTimestampUs);
                Assert.True(FrameWriter.TryWritePing(destination, header, ping, out written));
                return written;

            case MessageType.Pong:
                Assert.True(FrameReader.TryReadPong(body, out PongPayload pong, out _));
                Assert.Equal(expected.GetProperty("echoedTimestampUs").GetUInt64(), pong.EchoedTimestampUs);
                Assert.Equal(expected.GetProperty("responderTimestampUs").GetUInt64(), pong.ResponderTimestampUs);
                Assert.True(FrameWriter.TryWritePong(destination, header, pong, out written));
                return written;

            case MessageType.Bye:
                Assert.True(FrameReader.TryReadBye(body, out ByePayload bye, out _));
                Assert.Equal((ByeReason)expected.GetProperty("reason").GetByte(), bye.Reason);
                Assert.Equal((ProtocolErrorCode)expected.GetProperty("errorCode").GetUInt16(), bye.ErrorCode);
                Assert.Equal(expected.GetProperty("flags").GetByte(), bye.Flags);
                Assert.True(FrameWriter.TryWriteBye(destination, header, bye, reliable, out written));
                return written;

            case MessageType.Error:
                Assert.True(FrameReader.TryReadError(body, out ErrorPayload errPayload, out _));
                Assert.Equal((ProtocolErrorCode)expected.GetProperty("errorCode").GetUInt16(), errPayload.ErrorCode);
                Assert.Equal(expected.GetProperty("offendingType").GetByte(), errPayload.OffendingType);
                Assert.Equal(expected.GetProperty("offendingVersion").GetByte(), errPayload.OffendingVersion);
                Assert.Equal(expected.GetProperty("minVersion").GetByte(), errPayload.MinVersion);
                Assert.Equal(expected.GetProperty("maxVersion").GetByte(), errPayload.MaxVersion);
                Assert.Equal(expected.GetProperty("detail").GetUInt16(), errPayload.Detail);
                Assert.Equal(expected.GetProperty("offendingCounterLow").GetUInt32(), errPayload.OffendingCounterLow);
                Assert.True(FrameWriter.TryWriteError(destination, header, errPayload, out written));
                return written;

#if DEV_INSECURE_LINK
            case MessageType.Hello:
                Assert.True(FrameReader.TryReadHello(body, out HelloPayload hello, out _));
                Assert.Equal(expected.GetProperty("minVersion").GetByte(), hello.MinVersion);
                Assert.Equal(expected.GetProperty("maxVersion").GetByte(), hello.MaxVersion);
                Assert.Equal((ProtocolCapabilities)expected.GetProperty("capabilities").GetUInt16(), hello.Capabilities);
                Assert.Equal(ParseBytes16(expected.GetProperty("clientIdHex").GetString()!), hello.ClientId);
                Assert.Equal(ParseBytes16(expected.GetProperty("clientNonceHex").GetString()!), hello.ClientNonce);
                Assert.Equal(expected.GetProperty("preferredTickHz").GetUInt16(), hello.PreferredTickHz);
                Assert.Equal(expected.GetProperty("reserved").GetUInt16(), hello.Reserved);
                Assert.True(FrameWriter.TryWriteHello(destination, header, hello, out written));
                return written;

            case MessageType.HelloAck:
                Assert.True(FrameReader.TryReadHelloAck(body, out HelloAckPayload helloAck, out _));
                Assert.Equal(expected.GetProperty("selectedVersion").GetByte(), helloAck.SelectedVersion);
                Assert.Equal(expected.GetProperty("minVersion").GetByte(), helloAck.MinVersion);
                Assert.Equal(expected.GetProperty("maxVersion").GetByte(), helloAck.MaxVersion);
                Assert.Equal(expected.GetProperty("authRequired").GetByte() != 0, helloAck.AuthRequired);
                Assert.Equal((ProtocolCapabilities)expected.GetProperty("capabilities").GetUInt16(), helloAck.Capabilities);
                Assert.Equal(expected.GetProperty("negotiatedTickHz").GetUInt16(), helloAck.NegotiatedTickHz);
                Assert.Equal(ParseBytes16(expected.GetProperty("hostIdHex").GetString()!), helloAck.HostId);
                Assert.Equal(ParseBytes16(expected.GetProperty("hostNonceHex").GetString()!), helloAck.HostNonce);
                Assert.True(FrameWriter.TryWriteHelloAck(destination, header, helloAck, out written));
                return written;
#endif

            case MessageType.HsMsg:
                Assert.True(FrameReader.TryReadHsMsg(body, out HsMsgPayload hsMsg, out _));
                Assert.Equal((HsPattern)expected.GetProperty("hsPattern").GetByte(), hsMsg.HsPattern);
                Assert.Equal(expected.GetProperty("msgIndex").GetByte(), hsMsg.MsgIndex);
                Assert.Equal(expected.GetProperty("noiseLen").GetInt32(), hsMsg.NoiseBytes.Length);
                Assert.Equal(Convert.FromHexString(expected.GetProperty("noiseBytesHex").GetString()!), hsMsg.NoiseBytes.ToArray());
                Assert.True(FrameWriter.TryWriteHsMsg(destination, header, reliable!.Value, hsMsg, out written));
                return written;

            case MessageType.DiscoverReq:
                Assert.True(FrameReader.TryReadDiscoverReq(body, out DiscoverReqPayload discReq, out _));
                Assert.Equal(expected.GetProperty("minVersion").GetByte(), discReq.MinVersion);
                Assert.Equal(expected.GetProperty("maxVersion").GetByte(), discReq.MaxVersion);
                Assert.Equal(expected.GetProperty("reserved").GetUInt16(), discReq.Reserved);
                Assert.Equal(expected.GetProperty("probeTag").GetUInt32(), discReq.ProbeTag);
                Assert.True(FrameWriter.TryWriteDiscoverReq(destination, header, discReq, out written));
                return written;

            case MessageType.DiscoverResp:
                Assert.True(FrameReader.TryReadDiscoverResp(body, out DiscoverRespPayload discResp, out _));
                Assert.Equal(expected.GetProperty("minVersion").GetByte(), discResp.MinVersion);
                Assert.Equal(expected.GetProperty("maxVersion").GetByte(), discResp.MaxVersion);
                Assert.Equal(expected.GetProperty("udpPort").GetUInt16(), discResp.UdpPort);
                Assert.Equal(expected.GetProperty("echoedProbeTag").GetUInt32(), discResp.EchoedProbeTag);
                Assert.Equal(ParseBytes16(expected.GetProperty("hostIdHex").GetString()!), discResp.HostId);
                Assert.Equal((ProtocolCapabilities)expected.GetProperty("capabilities").GetUInt16(), discResp.Capabilities);
                Assert.Equal(expected.GetProperty("busy").GetByte() != 0, discResp.Busy);
                Assert.Equal(expected.GetProperty("hostName").GetString(), discResp.HostName);
                Assert.Equal(expected.GetProperty("nameLen").GetInt32(), Encoding.UTF8.GetByteCount(discResp.HostName));
                Assert.True(FrameWriter.TryWriteDiscoverResp(destination, header, discResp, out written));
                return written;

            case MessageType.Config:
                Assert.True(FrameReader.TryReadConfig(body, out ConfigPayload cfg, out _));
                Assert.Equal(expected.GetProperty("inputRateHz").GetUInt16(), cfg.InputRateHz);
                Assert.Equal(expected.GetProperty("idleTimeoutSec").GetUInt16(), cfg.IdleTimeoutSec);
                Assert.Equal((ConfigFeatures)expected.GetProperty("activeFeatures").GetUInt16(), cfg.ActiveFeatures);
                Assert.Equal(expected.GetProperty("reserved").GetUInt16(), cfg.Reserved);
                Assert.True(FrameWriter.TryWriteConfig(destination, header, reliable!.Value, cfg, out written));
                return written;

            case MessageType.Layout:
                Assert.True(FrameReader.TryReadLayout(body, out LayoutPayload layout, out _));
                Assert.Equal(expected.GetProperty("layoutHash").GetUInt32(), layout.LayoutHash);
                Assert.Equal(expected.GetProperty("chunkIndex").GetUInt16(), layout.ChunkIndex);
                Assert.Equal(expected.GetProperty("totalChunks").GetUInt16(), layout.TotalChunks);
                Assert.Equal(expected.GetProperty("chunkLen").GetInt32(), layout.ChunkData.Length);
                Assert.Equal(expected.GetProperty("chunkDataUtf8").GetString(), Encoding.UTF8.GetString(layout.ChunkData.Span));
                Assert.True(FrameWriter.TryWriteLayout(destination, header, reliable!.Value, layout, out written));
                return written;

            case MessageType.Rumble:
                Assert.True(FrameReader.TryReadRumble(body, out RumblePayload rumble, out _));
                Assert.Equal(expected.GetProperty("leftMotor").GetUInt16(), rumble.LeftMotor);
                Assert.Equal(expected.GetProperty("rightMotor").GetUInt16(), rumble.RightMotor);
                Assert.Equal(expected.GetProperty("durationMs").GetUInt16(), rumble.DurationMs);
                Assert.True(FrameWriter.TryWriteRumble(destination, header, rumble, out written));
                return written;

            case MessageType.Keyboard:
                Assert.True(FrameReader.TryReadKeyboard(body, out KeyboardPayload kb, out _));
                Assert.Equal((KeyboardAction)expected.GetProperty("action").GetByte(), kb.Action);
                Assert.Equal((PcKeyCode)expected.GetProperty("keyCode").GetUInt16(), kb.KeyCode);
                Assert.Equal((KeyboardModifiers)expected.GetProperty("modifiers").GetByte(), kb.Modifiers);
                Assert.Equal(expected.GetProperty("reserved").GetUInt32(), kb.Reserved);
                Assert.True(FrameWriter.TryWriteKeyboard(destination, header, reliable!.Value, kb, out written));
                return written;

            case MessageType.Mouse:
                Assert.True(FrameReader.TryReadMouse(body, out MousePayload mouse, out _));
                Assert.Equal(expected.GetProperty("dx").GetInt16(), mouse.Dx);
                Assert.Equal(expected.GetProperty("dy").GetInt16(), mouse.Dy);
                Assert.Equal(expected.GetProperty("wheelY").GetInt16(), mouse.WheelY);
                Assert.Equal(expected.GetProperty("wheelX").GetInt16(), mouse.WheelX);
                Assert.Equal((MouseButtons)expected.GetProperty("buttons").GetByte(), mouse.Buttons);
                Assert.Equal(expected.GetProperty("flags").GetByte(), mouse.Flags);
                Assert.Equal(expected.GetProperty("reserved").GetUInt16(), mouse.Reserved);
                Assert.True(FrameWriter.TryWriteMouse(destination, header, mouse, out written));
                return written;

            default:
                throw new InvalidOperationException($"Unexpected type {header.Type}");
        }
    }

    private static Bytes16 ParseBytes16(string hex)
    {
        Assert.True(Bytes16.TryFrom(Convert.FromHexString(hex), out Bytes16 value));
        return value;
    }

    private static Bytes32 ParseBytes32(string hex)
    {
        Assert.True(Bytes32.TryFrom(Convert.FromHexString(hex), out Bytes32 value));
        return value;
    }
}
