using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.Motion;

public readonly record struct MotionSample(
    short GyroX,
    short GyroY,
    short GyroZ,
    short AccelX,
    short AccelY,
    short AccelZ,
    ushort MotionFlags,
    ulong PhoneTimestampUs)
{
    public bool IsValid => (MotionFlags & ProtocolConstants.MotionFlagValid) != 0;

    public static MotionSample FromStatePayload(in StatePayload payload) => new(
        payload.GyroX,
        payload.GyroY,
        payload.GyroZ,
        payload.AccelX,
        payload.AccelY,
        payload.AccelZ,
        payload.MotionFlags,
        payload.PhoneTimestampUs);
}

public interface IMotionSink
{
    void OnSessionStateChanged(bool isActive);

    void OnMotionSample(in MotionSample sample);
}
