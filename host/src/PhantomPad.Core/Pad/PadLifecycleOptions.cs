namespace PhantomPad.Core.Pad;

public sealed record PadLifecycleOptions
{
    public TimeSpan UserGrace { get; init; } = TimeSpan.Zero;

    public TimeSpan ErrorGrace { get; init; } = TimeSpan.Zero;

    public TimeSpan SuspendGrace { get; init; } = PhantomPadDefaults.SuspendGrace;

    public TimeSpan IdleGrace { get; init; } = PhantomPadDefaults.IdleGrace;

    public TimeSpan LinkLostGrace { get; init; } = PhantomPadDefaults.LinkLostGrace;

    public TimeSpan GetGrace(SessionEndReason reason) => reason switch
    {
        SessionEndReason.User => UserGrace,
        SessionEndReason.Error => ErrorGrace,
        SessionEndReason.Suspend => SuspendGrace,
        SessionEndReason.Idle => IdleGrace,
        SessionEndReason.LinkLost => LinkLostGrace,
        _ => throw new ArgumentOutOfRangeException(nameof(reason), reason, "Unknown session end reason."),
    };
}
