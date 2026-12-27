using System.Buffers.Binary;
using PhantomPad.Core.Motion;

namespace PhantomPad.Core.Pad;

/// <summary>
/// Zero-allocation builder for the 63-byte ViGEmBus DS4_REPORT_EX HID payload.
///
/// Motion scales (DS4 HID / SDL right-handed frame: +X right, +Y up, +Z toward player):
///   - Gyroscope:     16 LSB per deg/s   (wGyroX = +pitch, wGyroY = -yaw, wGyroZ = -roll)
///   - Accelerometer: 8192 LSB per g     (wAccelX = -dsuAx, wAccelY = -dsuAy, wAccelZ = -dsuAz)
///   - Timestamp:     16-bit counter in 16/3 us (~5.33 us) ticks
///
/// Verified USB-right landscape (ROTATION_90) reference poses (D-043):
///   1. Flat face up:    phone (0, 0, +4096)    -> DSU (0, -1, 0) -> DS4 (0, +8192, 0)
///   2. Upright facing:  phone (+4096, 0, 0)    -> DSU (0, 0, +1) -> DS4 (0, 0, -8192)
///   3. Tilted right:    phone (0, +4096, 0)    -> DSU (+1, 0, 0) -> DS4 (-8192, 0, 0)
///   4. Tilted forward:  phone (-4096, 0, 0)    -> DSU (0, 0, -1) -> DS4 (0, 0, +8192)
/// </summary>
public sealed class Ds4ReportExBuilder
{
    public const int ReportSize = 63;

    public const float GyroScaleLsbPerDegPerSec = 16f;
    public const float AccelScaleLsbPerG = 8192f;

    public const ushort DefaultStepTicks = 1500; // 8000 us * 3 / 16 = 1500 ticks (~125 Hz)
    public const ushort MaxStepTicks = 32767;

    private const ushort DpadNorth = 0x0;
    private const ushort DpadNorthEast = 0x1;
    private const ushort DpadEast = 0x2;
    private const ushort DpadSouthEast = 0x3;
    private const ushort DpadSouth = 0x4;
    private const ushort DpadSouthWest = 0x5;
    private const ushort DpadWest = 0x6;
    private const ushort DpadNorthWest = 0x7;
    private const ushort DpadNone = 0x8;

    private const ushort BtnSquare = 1 << 4;
    private const ushort BtnCross = 1 << 5;
    private const ushort BtnCircle = 1 << 6;
    private const ushort BtnTriangle = 1 << 7;
    private const ushort BtnL1 = 1 << 8;
    private const ushort BtnR1 = 1 << 9;
    private const ushort BtnL2Digital = 1 << 10;
    private const ushort BtnR2Digital = 1 << 11;
    private const ushort BtnShare = 1 << 12;
    private const ushort BtnOptions = 1 << 13;
    private const ushort BtnL3 = 1 << 14;
    private const ushort BtnR3 = 1 << 15;

    private const byte SpecialPs = 1 << 0;
    private const byte BatteryLevelFull = 0xFF;
    private const byte BatterySpecialUsbFull = 0x1B;
    private const byte TouchInactiveId = 0x80;

    private bool _hasWritten;
    private ushort _timestampTicks;
    private bool _hasPhoneTimestamp;
    private ulong _lastPhoneTimestampUs;
    private int _tickRemainder;

    public ushort LastTimestamp => _timestampTicks;

    public void Reset()
    {
        _hasWritten = false;
        _timestampTicks = 0;
        _hasPhoneTimestamp = false;
        _lastPhoneTimestampUs = 0;
        _tickRemainder = 0;
    }

    public bool TryWrite(Span<byte> destination, in PadState state) =>
        TryWrite(destination, in state, default);

    public bool TryWrite(Span<byte> destination, in PadState state, in MotionSample motion)
    {
        if (destination.Length < ReportSize)
            return false;

        Span<byte> report = destination[..ReportSize];
        report.Clear();

        report[0] = MapStickX(state.LeftX);
        report[1] = MapStickY(state.LeftY);
        report[2] = MapStickX(state.RightX);
        report[3] = MapStickY(state.RightY);

        ushort wButtons = BuildButtons(in state);
        BinaryPrimitives.WriteUInt16LittleEndian(report.Slice(4, 2), wButtons);

        if ((state.Buttons & PadButtons.Guide) != 0)
            report[6] = SpecialPs;

        report[7] = state.LeftTrigger;
        report[8] = state.RightTrigger;

        ushort timestamp = AdvanceTimestamp(motion.PhoneTimestampUs);
        BinaryPrimitives.WriteUInt16LittleEndian(report.Slice(9, 2), timestamp);

        report[11] = BatteryLevelFull;

        if (motion.IsValid)
        {
            DsuMotionAxes dsu = DsuMotionConverter.Convert(in motion);
            BinaryPrimitives.WriteInt16LittleEndian(report.Slice(12, 2), ScaleClampShort(dsu.GyroPitch * GyroScaleLsbPerDegPerSec));
            BinaryPrimitives.WriteInt16LittleEndian(report.Slice(14, 2), ScaleClampShort(-dsu.GyroYaw * GyroScaleLsbPerDegPerSec));
            BinaryPrimitives.WriteInt16LittleEndian(report.Slice(16, 2), ScaleClampShort(-dsu.GyroRoll * GyroScaleLsbPerDegPerSec));
            BinaryPrimitives.WriteInt16LittleEndian(report.Slice(18, 2), ScaleClampShort(-dsu.AccelX * AccelScaleLsbPerG));
            BinaryPrimitives.WriteInt16LittleEndian(report.Slice(20, 2), ScaleClampShort(-dsu.AccelY * AccelScaleLsbPerG));
            BinaryPrimitives.WriteInt16LittleEndian(report.Slice(22, 2), ScaleClampShort(-dsu.AccelZ * AccelScaleLsbPerG));
        }

        report[29] = BatterySpecialUsbFull;

        // Mark all 6 touch finger tracking IDs (current + 2 previous dual-touch packets) inactive.
        report[34] = TouchInactiveId;
        report[38] = TouchInactiveId;
        report[43] = TouchInactiveId;
        report[47] = TouchInactiveId;
        report[52] = TouchInactiveId;
        report[56] = TouchInactiveId;

        return true;
    }

    private ushort AdvanceTimestamp(ulong phoneTimestampUs)
    {
        if (!_hasWritten)
        {
            _hasWritten = true;
            _timestampTicks = 0;
            _tickRemainder = 0;
            if (phoneTimestampUs != 0)
            {
                _hasPhoneTimestamp = true;
                _lastPhoneTimestampUs = phoneTimestampUs;
            }
            return _timestampTicks;
        }

        ushort step;
        if (phoneTimestampUs != 0 && _hasPhoneTimestamp && phoneTimestampUs > _lastPhoneTimestampUs)
        {
            ulong deltaUs = phoneTimestampUs - _lastPhoneTimestampUs;
            _lastPhoneTimestampUs = phoneTimestampUs;

            const ulong maxDeltaForClamp = ((ulong)MaxStepTicks * 16UL) / 3UL + 16UL;
            if (deltaUs >= maxDeltaForClamp)
            {
                step = MaxStepTicks;
                _tickRemainder = 0;
            }
            else
            {
                ulong scaled = deltaUs * 3UL + (ulong)_tickRemainder;
                ulong ticks = scaled / 16UL;
                int rem = (int)(scaled % 16UL);

                if (ticks == 0)
                {
                    step = 1;
                    _tickRemainder = 0;
                }
                else if (ticks > MaxStepTicks)
                {
                    step = MaxStepTicks;
                    _tickRemainder = 0;
                }
                else
                {
                    step = (ushort)ticks;
                    _tickRemainder = rem;
                }
            }
        }
        else
        {
            if (phoneTimestampUs != 0 && !_hasPhoneTimestamp)
            {
                _hasPhoneTimestamp = true;
                _lastPhoneTimestampUs = phoneTimestampUs;
            }
            else if (phoneTimestampUs > _lastPhoneTimestampUs)
            {
                _lastPhoneTimestampUs = phoneTimestampUs;
            }

            step = DefaultStepTicks;
            _tickRemainder = 0;
        }

        _timestampTicks = unchecked((ushort)(_timestampTicks + step));
        return _timestampTicks;
    }

    private static byte MapStickX(short value) => (byte)((value + 32768) >> 8);

    private static byte MapStickY(short value)
    {
        int inverted = value == short.MinValue ? short.MaxValue : -value;
        return (byte)((inverted + 32768) >> 8);
    }

    private static ushort BuildButtons(in PadState state)
    {
        PadButtons buttons = state.Buttons;
        ushort result = BuildDpadHat(buttons);

        if ((buttons & PadButtons.X) != 0) result |= BtnSquare;
        if ((buttons & PadButtons.A) != 0) result |= BtnCross;
        if ((buttons & PadButtons.B) != 0) result |= BtnCircle;
        if ((buttons & PadButtons.Y) != 0) result |= BtnTriangle;
        if ((buttons & PadButtons.LB) != 0) result |= BtnL1;
        if ((buttons & PadButtons.RB) != 0) result |= BtnR1;
        if (state.LeftTrigger > 0) result |= BtnL2Digital;
        if (state.RightTrigger > 0) result |= BtnR2Digital;
        if ((buttons & PadButtons.Back) != 0) result |= BtnShare;
        if ((buttons & PadButtons.Start) != 0) result |= BtnOptions;
        if ((buttons & PadButtons.LStick) != 0) result |= BtnL3;
        if ((buttons & PadButtons.RStick) != 0) result |= BtnR3;

        return result;
    }

    private static ushort BuildDpadHat(PadButtons buttons)
    {
        bool up = (buttons & PadButtons.DUp) != 0;
        bool down = (buttons & PadButtons.DDown) != 0;
        bool left = (buttons & PadButtons.DLeft) != 0;
        bool right = (buttons & PadButtons.DRight) != 0;

        // SOCD cancellation: opposing directions cancel to neutral.
        if (up && down) { up = false; down = false; }
        if (left && right) { left = false; right = false; }

        if (up)
        {
            if (right) return DpadNorthEast;
            if (left) return DpadNorthWest;
            return DpadNorth;
        }
        if (down)
        {
            if (right) return DpadSouthEast;
            if (left) return DpadSouthWest;
            return DpadSouth;
        }
        if (right) return DpadEast;
        if (left) return DpadWest;
        return DpadNone;
    }

    private static short ScaleClampShort(float value)
    {
        if (!float.IsFinite(value))
            return 0;
        float rounded = MathF.Round(value);
        if (rounded <= short.MinValue)
            return short.MinValue;
        if (rounded >= short.MaxValue)
            return short.MaxValue;
        return (short)rounded;
    }
}
