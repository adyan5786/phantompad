using System.Buffers.Binary;
using System.Net;
using System.Net.Sockets;
using PhantomPad.Core.Motion;

namespace PhantomPad.Core.Tests.Motion;

internal sealed class FakeDsuClient : IDisposable
{
    private readonly Socket _socket;
    private readonly uint _clientId;

    public FakeDsuClient(uint clientId = 0x11223344u)
    {
        _clientId = clientId;
        _socket = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
        _socket.Bind(new IPEndPoint(IPAddress.Loopback, 0));
    }

    public EndPoint LocalEndPoint => _socket.LocalEndPoint!;

    public byte[] BuildVersionRequest()
    {
        byte[] pkt = new byte[20];
        WriteClientHeader(pkt, payloadLen: 4, DsuConstants.VersionMessageType);
        FinalizeCrc(pkt);
        return pkt;
    }

    public byte[] BuildInfoRequest(params byte[] slots)
    {
        byte[] pkt = new byte[24 + slots.Length];
        WriteClientHeader(pkt, payloadLen: (ushort)(8 + slots.Length), DsuConstants.InfoMessageType);
        BinaryPrimitives.WriteInt32LittleEndian(pkt.AsSpan(20, 4), slots.Length);
        slots.AsSpan().CopyTo(pkt.AsSpan(24));
        FinalizeCrc(pkt);
        return pkt;
    }

    public byte[] BuildDataRequest(byte flags = 0, byte slot = 0, ReadOnlySpan<byte> mac6 = default)
    {
        byte[] pkt = new byte[28];
        WriteClientHeader(pkt, payloadLen: 12, DsuConstants.DataMessageType);
        pkt[20] = flags;
        pkt[21] = slot;
        if (mac6.Length == 6)
            mac6.CopyTo(pkt.AsSpan(22, 6));
        FinalizeCrc(pkt);
        return pkt;
    }

    public async Task SendAsync(byte[] packet, EndPoint serverEndPoint, CancellationToken ct) =>
        await _socket.SendToAsync(packet, SocketFlags.None, serverEndPoint, ct).ConfigureAwait(false);

    public async Task<byte[]> ReceiveAsync(CancellationToken ct)
    {
        byte[] buf = new byte[512];
        var remote = new IPEndPoint(IPAddress.Any, 0);
        SocketReceiveFromResult res = await _socket.ReceiveFromAsync(buf, SocketFlags.None, remote, ct).ConfigureAwait(false);
        return buf[..res.ReceivedBytes];
    }

    public static bool TryReadVersionResponse(ReadOnlySpan<byte> packet, out uint serverId, out ushort maxVersion)
    {
        serverId = 0;
        maxVersion = 0;
        if (packet.Length != DsuConstants.VersionResponseSize ||
            !TryVerifyResponseHeader(packet, payloadLen: 6, DsuConstants.VersionMessageType, out serverId))
        {
            return false;
        }

        maxVersion = BinaryPrimitives.ReadUInt16LittleEndian(packet.Slice(20, 2));
        return true;
    }

    public static bool TryReadInfoResponse(ReadOnlySpan<byte> packet, out DsuInfoResponse info)
    {
        info = default;
        if (packet.Length != DsuConstants.InfoResponseSize ||
            !TryVerifyResponseHeader(packet, payloadLen: 16, DsuConstants.InfoMessageType, out uint serverId))
        {
            return false;
        }

        info = new DsuInfoResponse(
            serverId,
            packet[20],
            packet[21],
            packet[22],
            packet[23],
            packet.Slice(24, 6).ToArray(),
            packet[30],
            packet[31]);
        return true;
    }

    public static bool TryReadDataResponse(ReadOnlySpan<byte> packet, out DsuDataResponse data)
    {
        data = default;
        if (packet.Length != DsuConstants.DataResponseSize ||
            !TryVerifyResponseHeader(packet, payloadLen: 84, DsuConstants.DataMessageType, out uint serverId))
        {
            return false;
        }

        data = new DsuDataResponse(
            serverId,
            packet[20],
            packet[21],
            packet[22],
            packet[23],
            packet.Slice(24, 6).ToArray(),
            packet[30],
            packet[31],
            BinaryPrimitives.ReadUInt32LittleEndian(packet.Slice(32, 4)),
            BinaryPrimitives.ReadUInt32LittleEndian(packet.Slice(36, 4)),
            packet[40],
            packet[41],
            packet[42],
            packet[43],
            packet.Slice(44, 24).ToArray(),
            BinaryPrimitives.ReadUInt64LittleEndian(packet.Slice(68, 8)),
            BinaryPrimitives.ReadSingleLittleEndian(packet.Slice(76, 4)),
            BinaryPrimitives.ReadSingleLittleEndian(packet.Slice(80, 4)),
            BinaryPrimitives.ReadSingleLittleEndian(packet.Slice(84, 4)),
            BinaryPrimitives.ReadSingleLittleEndian(packet.Slice(88, 4)),
            BinaryPrimitives.ReadSingleLittleEndian(packet.Slice(92, 4)),
            BinaryPrimitives.ReadSingleLittleEndian(packet.Slice(96, 4)));
        return true;
    }

    public void Dispose() => _socket.Dispose();

    private void WriteClientHeader(Span<byte> pkt, ushort payloadLen, uint messageType)
    {
        DsuConstants.ClientMagic.CopyTo(pkt[..4]);
        BinaryPrimitives.WriteUInt16LittleEndian(pkt.Slice(4, 2), DsuConstants.ProtocolVersion);
        BinaryPrimitives.WriteUInt16LittleEndian(pkt.Slice(6, 2), payloadLen);
        BinaryPrimitives.WriteUInt32LittleEndian(pkt.Slice(12, 4), _clientId);
        BinaryPrimitives.WriteUInt32LittleEndian(pkt.Slice(16, 4), messageType);
    }

    private static void FinalizeCrc(Span<byte> pkt)
    {
        uint crc = DsuCodec.ComputePacketCrc32(pkt);
        BinaryPrimitives.WriteUInt32LittleEndian(pkt.Slice(8, 4), crc);
    }

    private static bool TryVerifyResponseHeader(
        ReadOnlySpan<byte> packet,
        ushort payloadLen,
        uint expectedType,
        out uint serverId)
    {
        serverId = 0;
        if (!packet[..4].SequenceEqual(DsuConstants.ServerMagic))
            return false;
        if (BinaryPrimitives.ReadUInt16LittleEndian(packet.Slice(4, 2)) != DsuConstants.ProtocolVersion)
            return false;
        if (BinaryPrimitives.ReadUInt16LittleEndian(packet.Slice(6, 2)) != payloadLen ||
            DsuConstants.HeaderSize + payloadLen != packet.Length)
            return false;
        if (BinaryPrimitives.ReadUInt32LittleEndian(packet.Slice(8, 4)) != DsuCodec.ComputePacketCrc32(packet))
            return false;
        if (BinaryPrimitives.ReadUInt32LittleEndian(packet.Slice(16, 4)) != expectedType)
            return false;

        serverId = BinaryPrimitives.ReadUInt32LittleEndian(packet.Slice(12, 4));
        return true;
    }
}

internal readonly record struct DsuInfoResponse(
    uint ServerId,
    byte Slot,
    byte SlotState,
    byte Model,
    byte ConnectionType,
    byte[] Mac,
    byte Battery,
    byte ZeroTail);

internal readonly record struct DsuDataResponse(
    uint ServerId,
    byte Slot,
    byte SlotState,
    byte Model,
    byte ConnectionType,
    byte[] Mac,
    byte Battery,
    byte IsConnected,
    uint PacketNumber,
    uint DigitalButtonsAndFlags,
    byte LeftX,
    byte LeftY,
    byte RightX,
    byte RightY,
    byte[] AnalogAndTouchBytes,
    ulong MotionTimestampUs,
    float AccelX,
    float AccelY,
    float AccelZ,
    float GyroPitch,
    float GyroYaw,
    float GyroRoll);
