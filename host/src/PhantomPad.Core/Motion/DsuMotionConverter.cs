using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.Motion;

public enum PhoneLandscapeRotation
{
    Rotation90 = 0,
    Rotation270 = 1,
}

public readonly record struct DsuMotionAxes(
    float AccelX,
    float AccelY,
    float AccelZ,
    float GyroPitch,
    float GyroYaw,
    float GyroRoll);

public static class DsuMotionConverter
{
    private const float AccelScaleInv = 1f / ProtocolConstants.MotionAccelScale;
    private const float GyroScaleInv = 1f / ProtocolConstants.MotionGyroScale;

    public static DsuMotionAxes Convert(in MotionSample sample, PhoneLandscapeRotation rotation)
    {
        float ax = sample.AccelX * AccelScaleInv;
        float ay = sample.AccelY * AccelScaleInv;
        float az = sample.AccelZ * AccelScaleInv;

        float gx = sample.GyroX * GyroScaleInv;
        float gy = sample.GyroY * GyroScaleInv;
        float gz = sample.GyroZ * GyroScaleInv;

        return rotation == PhoneLandscapeRotation.Rotation270
            ? new DsuMotionAxes(
                NormalizeZero(ay),
                NormalizeZero(az),
                NormalizeZero(ax),
                NormalizeZero(gy),
                NormalizeZero(gz),
                NormalizeZero(gx))
            : new DsuMotionAxes(
                NormalizeZero(-ay),
                NormalizeZero(az),
                NormalizeZero(-ax),
                NormalizeZero(-gy),
                NormalizeZero(gz),
                NormalizeZero(-gx));
    }

    private static float NormalizeZero(float value) => value == 0f ? 0f : value;
}
