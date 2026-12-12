namespace PhantomPad.Core;

/// <summary>
/// Measured protocol and host-side timing defaults (P5.6 / P5.7 30+ min soak runs).
/// </summary>
public static class PhantomPadDefaults
{
    public const int SendCapHz = 125;
    public const int SendMinIntervalMs = 8;
    public const int HeartbeatHz = 30;
    public const int HeartbeatIntervalMs = 33;

    public const int TapHoldMs = 30;
    public const int WatchdogMs = 250;

    public static readonly TimeSpan SuspendGrace = TimeSpan.FromSeconds(15);
    public static readonly TimeSpan IdleGrace = TimeSpan.FromSeconds(15);
    public static readonly TimeSpan LinkLostGrace = TimeSpan.FromSeconds(20);
}
