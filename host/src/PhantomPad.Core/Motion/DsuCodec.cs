using System.Buffers.Binary;

namespace PhantomPad.Core.Motion;

public static class DsuConstants
{
    public const ushort DefaultPort = 26760;
    public const ushort ProtocolVersion = 1001;
    public const int HeaderSize = 16;
    public const int MinPacketSize = HeaderSize + 4;
    public const int MaxRequestPacketSize = 512;

    public const uint VersionMessageType = 0x100000u;
    public const uint InfoMessageType = 0x100001u;
    public const uint DataMessageType = 0x100002u;

    public const int VersionResponseSize = 22;
    public const int InfoResponseSize = 32;
    public const int DataResponseSize = 100;

    public const int MaxSlots = 4;
    public const byte SlotStateDisconnected = 0;
    public const byte SlotStateConnected = 2;
    public const byte DeviceModelFullGyro = 2;
    public const byte ConnectionTypeBluetooth = 2;
    public const byte BatteryFull = 0x05;

    public const byte DataFlagAll = 0x00;
    public const byte DataFlagSlot = 0x01;
    public const byte DataFlagMac = 0x02;
    public const byte ValidDataFlagsMask = 0x03;

    public static ReadOnlySpan<byte> ClientMagic => "DSUC"u8;
    public static ReadOnlySpan<byte> ServerMagic => "DSUS"u8;
    public static ReadOnlySpan<byte> Slot0Mac => [0x02, 0x50, 0x50, 0x00, 0x00, 0x01];
}

public readonly struct DsuRequest
{
    private readonly byte _slot0;
    private readonly byte _slot1;
    private readonly byte _slot2;
    private readonly byte _slot3;
    private readonly ulong _macPacked;

    private DsuRequest(
        uint messageType,
        uint clientId,
        byte slotCount,
        byte slot0,
        byte slot1,
        byte slot2,
        byte slot3,
        byte dataFlags,
        byte dataSlot,
        ulong macPacked)
    {
        MessageType = messageType;
        ClientId = clientId;
        SlotCount = slotCount;
        _slot0 = slot0;
        _slot1 = slot1;
        _slot2 = slot2;
        _slot3 = slot3;
        DataFlags = dataFlags;
        DataSlot = dataSlot;
        _macPacked = macPacked;
    }

    public uint MessageType { get; }
    public uint ClientId { get; }
    public byte SlotCount { get; }
    public byte DataFlags { get; }
    public byte DataSlot { get; }

    public byte GetRequestedSlot(int index) => index switch
    {
        0 => _slot0,
        1 => _slot1,
        2 => _slot2,
        3 => _slot3,
        _ => throw new ArgumentOutOfRangeException(nameof(index)),
    };

    public bool MatchesMac(ReadOnlySpan<byte> mac6) =>
        mac6.Length == 6 && _macPacked == PackMac(mac6);

    internal static DsuRequest Version(uint clientId) =>
        new(DsuConstants.VersionMessageType, clientId, 0, 0, 0, 0, 0, 0, 0, 0);

    internal static DsuRequest Info(uint clientId, byte count, byte s0, byte s1, byte s2, byte s3) =>
        new(DsuConstants.InfoMessageType, clientId, count, s0, s1, s2, s3, 0, 0, 0);

    internal static DsuRequest Data(uint clientId, byte flags, byte slot, ulong macPacked) =>
        new(DsuConstants.DataMessageType, clientId, 0, 0, 0, 0, 0, flags, slot, macPacked);

    internal static ulong PackMac(ReadOnlySpan<byte> mac6) =>
        mac6[0] |
        ((ulong)mac6[1] << 8) |
        ((ulong)mac6[2] << 16) |
        ((ulong)mac6[3] << 24) |
        ((ulong)mac6[4] << 32) |
        ((ulong)mac6[5] << 40);
}

public static class DsuCodec
{
    private static readonly uint[] Crc32Table = BuildCrc32Table();

    public static uint ComputePacketCrc32(ReadOnlySpan<byte> packet)
    {
        uint crc = 0xFFFFFFFFu;
        int len = packet.Length;
        int firstEnd = Math.Min(8, len);
        for (int i = 0; i < firstEnd; i++)
            crc = Crc32Table[(crc ^ packet[i]) & 0xFF] ^ (crc >> 8);

        int zeroEnd = Math.Min(12, len);
        for (int i = 8; i < zeroEnd; i++)
            crc = Crc32Table[crc & 0xFF] ^ (crc >> 8);

        for (int i = 12; i < len; i++)
            crc = Crc32Table[(crc ^ packet[i]) & 0xFF] ^ (crc >> 8);

        return crc ^ 0xFFFFFFFFu;
    }

    public static bool TryReadRequest(ReadOnlySpan<byte> datagram, out DsuRequest request)
    {
        request = default;
        if (datagram.Length is < DsuConstants.MinPacketSize or > DsuConstants.MaxRequestPacketSize)
            return false;

        if (!datagram[..4].SequenceEqual(DsuConstants.ClientMagic))
            return false;

        ushort version = BinaryPrimitives.ReadUInt16LittleEndian(datagram.Slice(4, 2));
        if (version != DsuConstants.ProtocolVersion)
            return false;

        ushort payloadLen = BinaryPrimitives.ReadUInt16LittleEndian(datagram.Slice(6, 2));
        if (payloadLen < 4 || DsuConstants.HeaderSize + payloadLen != datagram.Length)
            return false;

        uint expectedCrc = BinaryPrimitives.ReadUInt32LittleEndian(datagram.Slice(8, 4));
        if (expectedCrc != ComputePacketCrc32(datagram))
            return false;

        uint clientId = BinaryPrimitives.ReadUInt32LittleEndian(datagram.Slice(12, 4));
        uint messageType = BinaryPrimitives.ReadUInt32LittleEndian(datagram.Slice(16, 4));
        ReadOnlySpan<byte> body = datagram.Slice(DsuConstants.MinPacketSize);

        switch (messageType)
        {
            case DsuConstants.VersionMessageType:
                if (body.Length != 0)
                    return false;
                request = DsuRequest.Version(clientId);
                return true;

            case DsuConstants.InfoMessageType:
                if (body.Length < 5)
                    return false;
                int count = BinaryPrimitives.ReadInt32LittleEndian(body.Slice(0, 4));
                if (count is < 1 or > DsuConstants.MaxSlots || body.Length != 4 + count)
                    return false;

                byte s0 = body[4];
                byte s1 = count > 1 ? body[5] : (byte)0;
                byte s2 = count > 2 ? body[6] : (byte)0;
                byte s3 = count > 3 ? body[7] : (byte)0;
                if (s0 >= DsuConstants.MaxSlots ||
                    s1 >= DsuConstants.MaxSlots ||
                    s2 >= DsuConstants.MaxSlots ||
                    s3 >= DsuConstants.MaxSlots)
                {
                    return false;
                }

                request = DsuRequest.Info(clientId, (byte)count, s0, s1, s2, s3);
                return true;

            case DsuConstants.DataMessageType:
                if (body.Length != 8)
                    return false;
                byte flags = body[0];
                byte slot = body[1];
                if ((flags & ~DsuConstants.ValidDataFlagsMask) != 0)
                    return false;
                if ((flags & DsuConstants.DataFlagSlot) != 0 && slot >= DsuConstants.MaxSlots)
                    return false;

                ulong macPacked = DsuRequest.PackMac(body.Slice(2, 6));
                request = DsuRequest.Data(clientId, flags, slot, macPacked);
                return true;

            default:
                return false;
        }
    }

    public static bool TryWriteVersionResponse(Span<byte> destination, uint serverId, out int written)
    {
        if (destination.Length < DsuConstants.VersionResponseSize)
        {
            written = 0;
            return false;
        }

        Span<byte> pkt = destination[..DsuConstants.VersionResponseSize];
        pkt.Clear();
        WriteHeader(pkt, DsuConstants.ServerMagic, payloadLen: 6, serverId, DsuConstants.VersionMessageType);
        BinaryPrimitives.WriteUInt16LittleEndian(pkt.Slice(20, 2), DsuConstants.ProtocolVersion);
        FinalizeCrc32(pkt);
        written = DsuConstants.VersionResponseSize;
        return true;
    }

    public static bool TryWriteInfoResponse(
        Span<byte> destination,
        uint serverId,
        byte slot,
        bool isSlot0Active,
        out int written)
    {
        if (destination.Length < DsuConstants.InfoResponseSize || slot >= DsuConstants.MaxSlots)
        {
            written = 0;
            return false;
        }

        Span<byte> pkt = destination[..DsuConstants.InfoResponseSize];
        pkt.Clear();
        WriteHeader(pkt, DsuConstants.ServerMagic, payloadLen: 16, serverId, DsuConstants.InfoMessageType);
        WriteSharedSlotHeader(pkt.Slice(20, 11), slot, active: slot == 0 && isSlot0Active);
        FinalizeCrc32(pkt);
        written = DsuConstants.InfoResponseSize;
        return true;
    }

    public static bool TryWriteDataResponse(
        Span<byte> destination,
        uint serverId,
        uint packetNumber,
        ulong motionTimestampUs,
        in DsuMotionAxes axes,
        out int written)
    {
        if (destination.Length < DsuConstants.DataResponseSize)
        {
            written = 0;
            return false;
        }

        Span<byte> pkt = destination[..DsuConstants.DataResponseSize];
        pkt.Clear();
        WriteHeader(pkt, DsuConstants.ServerMagic, payloadLen: 84, serverId, DsuConstants.DataMessageType);
        WriteSharedSlotHeader(pkt.Slice(20, 11), slot: 0, active: true);
        pkt[31] = 1; // isConnected
        BinaryPrimitives.WriteUInt32LittleEndian(pkt.Slice(32, 4), packetNumber);

        // Buttons/triggers/touch remain zero; sticks are 128 (neutral).
        pkt[40] = 128;
        pkt[41] = 128;
        pkt[42] = 128;
        pkt[43] = 128;

        BinaryPrimitives.WriteUInt64LittleEndian(pkt.Slice(68, 8), motionTimestampUs);
        BinaryPrimitives.WriteSingleLittleEndian(pkt.Slice(76, 4), axes.AccelX);
        BinaryPrimitives.WriteSingleLittleEndian(pkt.Slice(80, 4), axes.AccelY);
        BinaryPrimitives.WriteSingleLittleEndian(pkt.Slice(84, 4), axes.AccelZ);
        BinaryPrimitives.WriteSingleLittleEndian(pkt.Slice(88, 4), axes.GyroPitch);
        BinaryPrimitives.WriteSingleLittleEndian(pkt.Slice(92, 4), axes.GyroYaw);
        BinaryPrimitives.WriteSingleLittleEndian(pkt.Slice(96, 4), axes.GyroRoll);

        FinalizeCrc32(pkt);
        written = DsuConstants.DataResponseSize;
        return true;
    }

    private static void WriteHeader(
        Span<byte> packet,
        ReadOnlySpan<byte> magic,
        ushort payloadLen,
        uint senderId,
        uint messageType)
    {
        magic.CopyTo(packet[..4]);
        BinaryPrimitives.WriteUInt16LittleEndian(packet.Slice(4, 2), DsuConstants.ProtocolVersion);
        BinaryPrimitives.WriteUInt16LittleEndian(packet.Slice(6, 2), payloadLen);
        BinaryPrimitives.WriteUInt32LittleEndian(packet.Slice(8, 4), 0u);
        BinaryPrimitives.WriteUInt32LittleEndian(packet.Slice(12, 4), senderId);
        BinaryPrimitives.WriteUInt32LittleEndian(packet.Slice(16, 4), messageType);
    }

    private static void WriteSharedSlotHeader(Span<byte> dst, byte slot, bool active)
    {
        dst[0] = slot;
        if (!active)
            return;

        dst[1] = DsuConstants.SlotStateConnected;
        dst[2] = DsuConstants.DeviceModelFullGyro;
        dst[3] = DsuConstants.ConnectionTypeBluetooth;
        DsuConstants.Slot0Mac.CopyTo(dst.Slice(4, 6));
        dst[10] = DsuConstants.BatteryFull;
    }

    private static void FinalizeCrc32(Span<byte> packet)
    {
        uint crc = ComputePacketCrc32(packet);
        BinaryPrimitives.WriteUInt32LittleEndian(packet.Slice(8, 4), crc);
    }

    private static uint[] BuildCrc32Table()
    {
        var table = new uint[256];
        for (uint i = 0; i < 256; i++)
        {
            uint c = i;
            for (int bit = 0; bit < 8; bit++)
                c = (c & 1) != 0 ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
            table[i] = c;
        }

        return table;
    }
}
