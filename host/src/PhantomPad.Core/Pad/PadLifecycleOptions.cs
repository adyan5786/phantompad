namespace PhantomPad.Core.Pad;

public sealed record PadLifecycleOptions
{
    public TimeSpan UserGrace { get; init; } = TimeSpan.Zero;

    public TimeSpan ErrorGrace { get; init; } = TimeSpan.Zero;

    public TimeSpan SuspendGrace { get; init; } = TimeSpan.FromSeconds(15);

    public TimeSpan IdleGrace { get; init; } = TimeSpan.FromSeconds(15);

    public TimeSpan LinkLostGrace { get; init; } = TimeSpan.FromSeconds(20);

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
