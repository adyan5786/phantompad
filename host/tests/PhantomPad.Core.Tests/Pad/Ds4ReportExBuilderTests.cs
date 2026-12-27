using System.Buffers.Binary;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using Xunit;

namespace PhantomPad.Core.Tests.Pad;

public sealed class Ds4ReportExBuilderTests
{
    [Fact]
    public void BackendSeam_TypesAndDefaultMembers_WorkAsExpected()
    {
        Assert.Equal(0, (int)VirtualControllerType.Xbox360);
        Assert.Equal(1, (int)VirtualControllerType.DualShock4);

        var feedback = new PadFeedback(200, 100, 10, 20, 30, true);
        Assert.Equal((byte)200, feedback.LargeMotor);
        Assert.Equal((byte)100, feedback.SmallMotor);
        Assert.Equal((byte)10, feedback.LightbarR);
        Assert.Equal((byte)20, feedback.LightbarG);
        Assert.Equal((byte)30, feedback.LightbarB);
        Assert.True(feedback.HasLightbar);

        using var pad = new FakePad();
        PadResult<IVirtualPad> okResult = PadResult<IVirtualPad>.Ok(pad);
        Assert.True(okResult.IsSuccess);
        Assert.Same(pad, okResult.Value);
        Assert.Equal(PadError.None, okResult.Error);

        Assert.Throws<ArgumentNullException>(() => PadResult<IVirtualPad>.Ok(null!));
        Assert.Throws<ArgumentException>(() => PadResult<IVirtualPad>.Fail(PadError.None));

        PadResult<IVirtualPad> failResult = PadResult<IVirtualPad>.Fail(PadError.DriverMissing);
        Assert.False(failResult.IsSuccess);
        Assert.Null(failResult.Value);
        Assert.Equal(PadError.DriverMissing, failResult.Error);

        IVirtualPadBackend backend = new StubBackend(pad);
        Assert.Equal("Stub", backend.Name);
        Assert.True(backend.CheckDriverAvailable().IsSuccess);
        Assert.Same(pad, backend.CreatePad(VirtualControllerType.DualShock4).Value);

        // Default IVirtualPad.SubmitMotion and Feedback event must be safe no-ops for Xbox 360 pads.
        IVirtualPad defaultPad = new DefaultMemberPad();
        PadFeedback? got = null;
        defaultPad.Feedback += f => got = f;
        defaultPad.SubmitMotion(new MotionSample(1, 2, 3, 4, 5, 6, ProtocolConstants.MotionFlagValid, 100));
        defaultPad.Feedback -= f => got = f;
        Assert.Null(got);
    }

    [Fact]
    public void TryWrite_BufferSmallerThan63_ReturnsFalseWithoutMutatingState()
    {
        var builder = new Ds4ReportExBuilder();
        byte[] first = new byte[Ds4ReportExBuilder.ReportSize];
        Assert.True(builder.TryWrite(first, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 4096, ProtocolConstants.MotionFlagValid, 1_000)));
        Assert.Equal((ushort)0, builder.LastTimestamp);

        byte[] tooSmall = new byte[Ds4ReportExBuilder.ReportSize - 1];
        Assert.False(builder.TryWrite(tooSmall, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 4096, ProtocolConstants.MotionFlagValid, 9_000)));
        Assert.Equal((ushort)0, builder.LastTimestamp);

        byte[] next = new byte[Ds4ReportExBuilder.ReportSize];
        Assert.True(builder.TryWrite(next, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 4096, ProtocolConstants.MotionFlagValid, 9_000)));
        Assert.Equal((ushort)1500, builder.LastTimestamp);
    }

    [Fact]
    public void TryWrite_NeutralState_ProducesExpected63ByteReport()
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];
        Array.Fill(report, (byte)0xAA);

        Assert.True(builder.TryWrite(report, PadState.Neutral));

        Assert.Equal((byte)128, report[0]);
        Assert.Equal((byte)128, report[1]);
        Assert.Equal((byte)128, report[2]);
        Assert.Equal((byte)128, report[3]);
        Assert.Equal((ushort)0x0008, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(4, 2)));
        Assert.Equal((byte)0, report[6]);
        Assert.Equal((byte)0, report[7]);
        Assert.Equal((byte)0, report[8]);
        Assert.Equal((ushort)0, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));
        Assert.Equal((byte)0xFF, report[11]);
        for (int i = 12; i < 24; i++)
            Assert.Equal((byte)0, report[i]);
        Assert.Equal((byte)0x1B, report[29]);

        int[] touchIdOffsets = [34, 38, 43, 47, 52, 56];
        foreach (int offset in touchIdOffsets)
            Assert.Equal((byte)0x80, report[offset]);
    }

    [Theory]
    [InlineData(PadButtons.X, 1 << 4)]
    [InlineData(PadButtons.A, 1 << 5)]
    [InlineData(PadButtons.B, 1 << 6)]
    [InlineData(PadButtons.Y, 1 << 7)]
    [InlineData(PadButtons.LB, 1 << 8)]
    [InlineData(PadButtons.RB, 1 << 9)]
    [InlineData(PadButtons.Back, 1 << 12)]
    [InlineData(PadButtons.Start, 1 << 13)]
    [InlineData(PadButtons.LStick, 1 << 14)]
    [InlineData(PadButtons.RStick, 1 << 15)]
    public void TryWrite_MapsEveryStandardButton(PadButtons button, int expectedBit)
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];
        var state = new PadState(button, 0, 0, 0, 0, 0, 0);

        Assert.True(builder.TryWrite(report, in state));

        ushort wButtons = BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(4, 2));
        Assert.Equal((ushort)(expectedBit | 0x08), wButtons);
        Assert.Equal((byte)0, report[6]);
    }

    [Fact]
    public void TryWrite_GuideButton_SetsPsSpecialBit0()
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];
        var state = new PadState(PadButtons.Guide, 0, 0, 0, 0, 0, 0);

        Assert.True(builder.TryWrite(report, in state));

        Assert.Equal((byte)0x01, report[6]);
    }

    [Fact]
    public void TryWrite_MapsGuideButtonToSpecialByte()
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];
        var state = new PadState(PadButtons.Guide, 0, 0, 0, 0, 0, 0);

        Assert.True(builder.TryWrite(report, in state));
        Assert.Equal((byte)0x01, report[6]);
        Assert.Equal((ushort)0x08, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(4, 2)));
    }

    [Theory]
    [InlineData(PadButtons.None, 0x8)]
    [InlineData(PadButtons.DUp, 0x0)]
    [InlineData(PadButtons.DUp | PadButtons.DRight, 0x1)]
    [InlineData(PadButtons.DRight, 0x2)]
    [InlineData(PadButtons.DDown | PadButtons.DRight, 0x3)]
    [InlineData(PadButtons.DDown, 0x4)]
    [InlineData(PadButtons.DDown | PadButtons.DLeft, 0x5)]
    [InlineData(PadButtons.DLeft, 0x6)]
    [InlineData(PadButtons.DUp | PadButtons.DLeft, 0x7)]
    [InlineData(PadButtons.DUp | PadButtons.DDown, 0x8)]
    [InlineData(PadButtons.DLeft | PadButtons.DRight, 0x8)]
    [InlineData(PadButtons.DUp | PadButtons.DDown | PadButtons.DRight, 0x2)]
    [InlineData(PadButtons.DLeft | PadButtons.DRight | PadButtons.DUp, 0x0)]
    public void TryWrite_MapsEightWayDpadHatWithSocdCancellation(PadButtons dpad, ushort expectedHat)
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];
        var state = new PadState(dpad, 0, 0, 0, 0, 0, 0);

        Assert.True(builder.TryWrite(report, in state));
        ushort wButtons = BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(4, 2));
        Assert.Equal(expectedHat, (ushort)(wButtons & 0x0F));
    }

    [Fact]
    public void TryWrite_MapsSticksWithYInverted_AndAnalogDigitalTriggers()
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];

        var state1 = new PadState(PadButtons.None, short.MinValue, short.MaxValue, short.MaxValue, short.MinValue, 1, 255);
        Assert.True(builder.TryWrite(report, in state1));
        Assert.Equal((byte)0, report[0]);
        Assert.Equal((byte)0, report[1]);     // +32767 up -> 0 in DS4
        Assert.Equal((byte)255, report[2]);
        Assert.Equal((byte)255, report[3]);   // -32768 down -> 255 in DS4
        Assert.Equal((byte)1, report[7]);
        Assert.Equal((byte)255, report[8]);
        ushort buttons1 = BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(4, 2));
        Assert.True((buttons1 & (1 << 10)) != 0);
        Assert.True((buttons1 & (1 << 11)) != 0);

        var state2 = new PadState(PadButtons.None, 0, -32767, 0, 0, 0, 0);
        Assert.True(builder.TryWrite(report, in state2));
        Assert.Equal((byte)128, report[0]);
        Assert.Equal((byte)255, report[1]);   // -32767 down -> 255 in DS4
        Assert.Equal((byte)128, report[2]);
        Assert.Equal((byte)128, report[3]);
        Assert.Equal((byte)0, report[7]);
        Assert.Equal((byte)0, report[8]);
        ushort buttons2 = BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(4, 2));
        Assert.True((buttons2 & (1 << 10)) == 0);
        Assert.True((buttons2 & (1 << 11)) == 0);
    }

    [Theory]
    [InlineData(0, 0, 4096, 0, 8192, 0)]       // Flat face up (screen up)
    [InlineData(4096, 0, 0, 0, 0, -8192)]      // Upright facing player
    [InlineData(0, 4096, 0, -8192, 0, 0)]      // Tilted right (USB port down)
    [InlineData(-4096, 0, 0, 0, 0, 8192)]      // Tilted forward (screen away)
    public void TryWrite_MotionReferencePoses_MatchD043Table(
        short phoneAx, short phoneAy, short phoneAz,
        short ds4Ax, short ds4Ay, short ds4Az)
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];
        var motion = new MotionSample(0, 0, 0, phoneAx, phoneAy, phoneAz, ProtocolConstants.MotionFlagValid, 1000);

        Assert.True(builder.TryWrite(report, PadState.Neutral, in motion));

        Assert.Equal(ds4Ax, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(18, 2)));
        Assert.Equal(ds4Ay, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(20, 2)));
        Assert.Equal(ds4Az, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(22, 2)));
    }

    [Fact]
    public void TryWrite_MapsGyroScale_ClampsExtremes_AndIgnoresInvalidMotion()
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];

        // DSU: GyroPitch = -gy/16, GyroYaw = -gz/16, GyroRoll = +gx/16
        // DS4: wGyroX = +GyroPitch*16 = -gy, wGyroY = -GyroYaw*16 = +gz, wGyroZ = -GyroRoll*16 = -gx
        var gyroSample = new MotionSample(
            GyroX: -320, GyroY: -480, GyroZ: 640,
            AccelX: 0, AccelY: 0, AccelZ: 0,
            ProtocolConstants.MotionFlagValid, 1000);
        Assert.True(builder.TryWrite(report, PadState.Neutral, in gyroSample));
        Assert.Equal((short)480, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(12, 2)));
        Assert.Equal((short)640, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(14, 2)));
        Assert.Equal((short)320, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(16, 2)));

        // Clamp large accel (> 4g) cleanly to short.MinValue / short.MaxValue.
        var clampSample = new MotionSample(0, 0, 0, 32767, -32768, 32767, ProtocolConstants.MotionFlagValid, 9000);
        Assert.True(builder.TryWrite(report, PadState.Neutral, in clampSample));
        Assert.Equal(short.MaxValue, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(18, 2)));
        Assert.Equal(short.MaxValue, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(20, 2)));
        Assert.Equal(short.MinValue, BinaryPrimitives.ReadInt16LittleEndian(report.AsSpan(22, 2)));

        // Invalid motion flag leaves sensor fields zeroed.
        var invalidSample = new MotionSample(100, 200, 300, 4096, 4096, 4096, MotionFlags: 0, 17000);
        Assert.True(builder.TryWrite(report, PadState.Neutral, in invalidSample));
        for (int i = 12; i < 24; i++)
            Assert.Equal((byte)0, report[i]);
    }

    [Fact]
    public void TryWrite_TimestampIncrementsMonotonicallyIn5_33UsUnits_AndWrapsCleanly()
    {
        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];

        // First write starts at 0.
        Assert.True(builder.TryWrite(report, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 0, 0, 10_000)));
        Assert.Equal((ushort)0, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));

        // +8000 us -> +1500 ticks (exact: 8000 * 3 / 16 = 1500).
        Assert.True(builder.TryWrite(report, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 0, 0, 18_000)));
        Assert.Equal((ushort)1500, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));

        // Non-increasing or zero timestamp advances by default step (1500).
        Assert.True(builder.TryWrite(report, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 0, 0, 18_000)));
        Assert.Equal((ushort)3000, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));

        Assert.True(builder.TryWrite(report, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 0, 0, 0)));
        Assert.Equal((ushort)4500, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));

        // Very large delta clamps to 32767 ticks per step and wraps cleanly past ushort.MaxValue.
        Assert.True(builder.TryWrite(report, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 0, 0, 1_000_000)));
        Assert.Equal((ushort)37267, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));

        Assert.True(builder.TryWrite(report, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 0, 0, 2_000_000)));
        Assert.Equal(unchecked((ushort)(37267 + 32767)), BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));

        builder.Reset();
        Assert.Equal((ushort)0, builder.LastTimestamp);
        Assert.True(builder.TryWrite(report, PadState.Neutral, new MotionSample(0, 0, 0, 0, 0, 0, 0, 5_000)));
        Assert.Equal((ushort)0, BinaryPrimitives.ReadUInt16LittleEndian(report.AsSpan(9, 2)));
    }

    [Fact]
    public void TryWrite_AllocatesZeroBytesOnHotPath_D030()
    {
        // Sanity check that GC.GetAllocatedBytesForCurrentThread is active on this runtime.
        long sanityBefore = GC.GetAllocatedBytesForCurrentThread();
        _ = new byte[64];
        long sanityAfter = GC.GetAllocatedBytesForCurrentThread();
        Assert.True(sanityAfter > sanityBefore, "Thread allocation counter did not report a known allocation.");

        var builder = new Ds4ReportExBuilder();
        byte[] report = new byte[Ds4ReportExBuilder.ReportSize];
        var state = new PadState(PadButtons.A | PadButtons.RB | PadButtons.DUp, 12345, -23456, -1000, 2000, 128, 255);
        ulong ts = 1000;

        // Warmup >= 10,000 iterations (D-030).
        for (int i = 0; i < 15_000; i++)
        {
            ts += 8000;
            var motion = new MotionSample(160, -320, 480, 0, 0, 4096, ProtocolConstants.MotionFlagValid, ts);
            if (!builder.TryWrite(report, in state, in motion))
                Assert.Fail("Warmup TryWrite failed.");
        }

        long minAlloc = long.MaxValue;
        for (int round = 0; round < 5; round++)
        {
            long before = GC.GetAllocatedBytesForCurrentThread();
            for (int i = 0; i < 2_000; i++)
            {
                ts += 8000;
                var motion = new MotionSample(160, -320, 480, 0, 0, 4096, ProtocolConstants.MotionFlagValid, ts);
                if (!builder.TryWrite(report, in state, in motion))
                    Assert.Fail("Measurement TryWrite failed.");
            }
            long delta = GC.GetAllocatedBytesForCurrentThread() - before;
            if (delta < minAlloc)
                minAlloc = delta;
        }

        Assert.Equal(0L, minAlloc);
    }

    private sealed class StubBackend(IVirtualPad pad) : IVirtualPadBackend
    {
        public string Name => "Stub";
        public PadResult CheckDriverAvailable() => PadResult.Ok();
        public PadResult<IVirtualPad> CreatePad(VirtualControllerType type) => PadResult<IVirtualPad>.Ok(pad);
    }

    private sealed class DefaultMemberPad : IVirtualPad
    {
        public bool IsPlugged => false;
        public event Action<byte, byte>? Rumble { add { } remove { } }
        public PadResult Plug() => PadResult.Ok();
        public void Unplug() { }
        public PadResult Submit(in PadState state) => PadResult.Ok();
        public void Dispose() { }
    }
}
