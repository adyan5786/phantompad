using System.Buffers.Binary;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Protocol;
using Xunit;

namespace PhantomPad.Core.Tests.Motion;

public sealed class DsuMotionAndCodecTests
{
    [Fact]
    public void ComputePacketCrc32_IgnoresCrcFieldAndMatchesStandardIeee()
    {
        // Standard IEEE 802.3 CRC32("123456789") = 0xCBF43926 when bytes [8..11] are outside or zeroed.
        // Construct a 12-byte packet where bytes 0..7 + 12..12 hold "123456789" around zeroed [8..11]?
        // Better: verify known 20-byte packet CRC32 with non-zero bytes in [8..11] equals CRC32 with zeroed [8..11].
        byte[] packet = "DSUC\xe9\x03\x04\x00\xDE\xAD\xBE\xEF\x44\x33\x22\x11\x00\x00\x10\x00"u8.ToArray();
        uint crcA = DsuCodec.ComputePacketCrc32(packet);
        BinaryPrimitives.WriteUInt32LittleEndian(packet.AsSpan(8, 4), 0u);
        uint crcB = DsuCodec.ComputePacketCrc32(packet);
        uint refCrc = ComputeIeeeCrc32Bitwise(packet);

        Assert.Equal(crcB, crcA);
        Assert.Equal(refCrc, crcA);
        Assert.Equal(0xCBF43926u, ComputeIeeeCrc32Bitwise("123456789"u8));
    }

    private static uint ComputeIeeeCrc32Bitwise(ReadOnlySpan<byte> data)
    {
        uint crc = 0xFFFFFFFFu;
        foreach (byte b in data)
        {
            crc ^= b;
            for (int bit = 0; bit < 8; bit++)
                crc = (crc & 1) != 0 ? (crc >> 1) ^ 0xEDB88320u : (crc >> 1);
        }
        return crc ^ 0xFFFFFFFFu;
    }

    [Fact]
    public void AxisConversion_BothLandscapeRotations_MatchDualShock4Frame()
    {
        // Flat face-up: phone +Z = +1g (4096) -> DS4 +Y = +1g in both rotations
        var flat = new MotionSample(0, 0, 0, 0, 0, 4096, ProtocolConstants.MotionFlagValid, 100);
        DsuMotionAxes flat90 = DsuMotionConverter.Convert(in flat, PhoneLandscapeRotation.Rotation90);
        DsuMotionAxes flat270 = DsuMotionConverter.Convert(in flat, PhoneLandscapeRotation.Rotation270);
        Assert.Equal(new DsuMotionAxes(0f, 1f, 0f, 0f, 0f, 0f), flat90);
        Assert.Equal(new DsuMotionAxes(0f, 1f, 0f, 0f, 0f, 0f), flat270);

        // Tilted onto left edge (DS4 +X = +1g) & upright facing player (DS4 +Z = +1g):
        // Rotation90: top of phone is left (+Y_p = left, -Y_p = right), right of portrait (+X_p) is away (-Z_ds4)
        var rot90Sample = new MotionSample(
            GyroX: -320,  // -20 deg/s around +X_p -> +20 deg/s DS4 Roll (+Z_ds4)
            GyroY: -480,  // -30 deg/s around +Y_p -> +30 deg/s DS4 Pitch (+X_ds4)
            GyroZ: 640,   // +40 deg/s around +Z_p -> +40 deg/s DS4 Yaw (+Y_ds4)
            AccelX: -2048, // -0.5g on +X_p -> +0.5g on DS4 +Z
            AccelY: -4096, // -1.0g on +Y_p -> +1.0g on DS4 +X
            AccelZ: 1024,  // +0.25g on +Z_p -> +0.25g on DS4 +Y
            ProtocolConstants.MotionFlagValid,
            200);
        DsuMotionAxes out90 = DsuMotionConverter.Convert(in rot90Sample, PhoneLandscapeRotation.Rotation90);
        Assert.Equal(1.0f, out90.AccelX, 4);
        Assert.Equal(0.25f, out90.AccelY, 4);
        Assert.Equal(0.5f, out90.AccelZ, 4);
        Assert.Equal(30f, out90.GyroPitch, 4);
        Assert.Equal(40f, out90.GyroYaw, 4);
        Assert.Equal(20f, out90.GyroRoll, 4);

        // Rotation270: top of phone is right (+Y_p = right), right of portrait (+X_p) is toward player (+Z_ds4)
        var rot270Sample = new MotionSample(
            GyroX: 320,   // +20 deg/s -> +20 deg/s DS4 Roll
            GyroY: 480,   // +30 deg/s -> +30 deg/s DS4 Pitch
            GyroZ: 640,   // +40 deg/s -> +40 deg/s DS4 Yaw
            AccelX: 2048, // +0.5g -> +0.5g DS4 +Z
            AccelY: 4096, // +1.0g -> +1.0g DS4 +X
            AccelZ: 1024, // +0.25g -> +0.25g DS4 +Y
            ProtocolConstants.MotionFlagValid,
            300);
        DsuMotionAxes out270 = DsuMotionConverter.Convert(in rot270Sample, PhoneLandscapeRotation.Rotation270);
        Assert.Equal(out90, out270);
    }

    [Fact]
    public void RequestValidation_RejectsCrcCorruptionMagicVersionLengthAndFields()
    {
        using var client = new FakeDsuClient();
        byte[][] validPackets =
        [
            client.BuildVersionRequest(),
            client.BuildInfoRequest(0, 1, 2, 3),
            client.BuildDataRequest(flags: DsuConstants.DataFlagSlot, slot: 0),
        ];

        foreach (byte[] pkt in validPackets)
        {
            Assert.True(DsuCodec.TryReadRequest(pkt, out _));

            // Flip every bit in turn across first & last byte and header fields
            for (int i = 0; i < pkt.Length; i++)
            {
                byte[] mutated = pkt.ToArray();
                mutated[i] ^= 0x01;
                Assert.False(DsuCodec.TryReadRequest(mutated, out _));
            }

            // Truncation
            for (int len = 0; len < pkt.Length; len++)
                Assert.False(DsuCodec.TryReadRequest(pkt.AsSpan(0, len), out _));

            // Trailing garbage
            byte[] extended = [.. pkt, 0x00];
            Assert.False(DsuCodec.TryReadRequest(extended, out _));
        }

        // Wrong magic ("DSUS") with valid CRC
        byte[] badMagic = client.BuildVersionRequest();
        badMagic[3] = (byte)'S';
        BinaryPrimitives.WriteUInt32LittleEndian(badMagic.AsSpan(8, 4), DsuCodec.ComputePacketCrc32(badMagic));
        Assert.False(DsuCodec.TryReadRequest(badMagic, out _));

        // Wrong version (1002) with valid CRC
        byte[] badVersion = client.BuildVersionRequest();
        BinaryPrimitives.WriteUInt16LittleEndian(badVersion.AsSpan(4, 2), 1002);
        BinaryPrimitives.WriteUInt32LittleEndian(badVersion.AsSpan(8, 4), DsuCodec.ComputePacketCrc32(badVersion));
        Assert.False(DsuCodec.TryReadRequest(badVersion, out _));

        // Info count 0 and slot 4 with valid CRC
        byte[] zeroCount = client.BuildInfoRequest();
        Assert.False(DsuCodec.TryReadRequest(zeroCount, out _));
        byte[] badSlot = client.BuildInfoRequest(4);
        Assert.False(DsuCodec.TryReadRequest(badSlot, out _));

        // Data request with invalid flag bit (0x04) or slot >= 4
        byte[] badFlag = client.BuildDataRequest(flags: 0x04, slot: 0);
        Assert.False(DsuCodec.TryReadRequest(badFlag, out _));
        byte[] badDataSlot = client.BuildDataRequest(flags: DsuConstants.DataFlagSlot, slot: 4);
        Assert.False(DsuCodec.TryReadRequest(badDataSlot, out _));
    }

    [Fact]
    public void RequestValidation_SeededFuzz_NeverThrowsAndRejectsRandomPackets()
    {
        var rng = new Random(0x50504453);
        byte[] buf = new byte[600];

        for (int i = 0; i < 10_000; i++)
        {
            int len = rng.Next(0, buf.Length);
            rng.NextBytes(buf.AsSpan(0, len));
            bool ok = DsuCodec.TryReadRequest(buf.AsSpan(0, len), out _);
            Assert.False(ok);
        }
    }
}
