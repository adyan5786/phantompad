using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.Session;

public enum SessionState
{
    Idle = 0,
    Handshaking = 1,
    Active = 2,
    LinkLost = 3,
    Ended = 4,
}

public enum SessionEventKind
{
    HandshakeOk = 0,
    HandshakeFail = 1,
    FrameValid = 2,
    WatchdogTimeout = 3,
    ByeReceived = 4,
    GraceExpired = 5,
    UserDisconnect = 6,
    Resume = 7,
}

public enum PadOutputKind
{
    None = 0,
    Start = 1,
    Input = 2,
    Neutralize = 3,
    End = 4,
}

public readonly record struct SessionEvent(
    SessionEventKind Kind,
    string? DeviceId = null,
    PadState PadState = default,
    SessionEndReason EndReason = SessionEndReason.User)
{
    public static SessionEvent HandshakeOk(string deviceId) =>
        new(SessionEventKind.HandshakeOk, DeviceId: deviceId);

    public static SessionEvent HandshakeFail() =>
        new(SessionEventKind.HandshakeFail);

    public static SessionEvent FrameValid(in PadState state) =>
        new(SessionEventKind.FrameValid, PadState: state);

    public static SessionEvent WatchdogTimeout() =>
        new(SessionEventKind.WatchdogTimeout);

    public static SessionEvent ByeReceived(ByeReason reason) =>
        new(SessionEventKind.ByeReceived, EndReason: ToSessionEndReason(reason));

    public static SessionEvent ByeReceived(SessionEndReason reason) =>
        new(SessionEventKind.ByeReceived, EndReason: reason);

    public static SessionEvent GraceExpired() =>
        new(SessionEventKind.GraceExpired);

    public static SessionEvent UserDisconnect() =>
        new(SessionEventKind.UserDisconnect);

    public static SessionEvent Resume(string deviceId) =>
        new(SessionEventKind.Resume, DeviceId: deviceId);

    public static SessionEndReason ToSessionEndReason(ByeReason reason) => reason switch
    {
        ByeReason.User => SessionEndReason.User,
        ByeReason.Error => SessionEndReason.Error,
        ByeReason.Suspend => SessionEndReason.Suspend,
        ByeReason.Idle => SessionEndReason.Idle,
        _ => SessionEndReason.Error,
    };
}

public readonly record struct PadOutput(
    PadOutputKind Kind,
    string? DeviceId = null,
    PadState PadState = default,
    SessionEndReason EndReason = default)
{
    public static PadOutput None => default;

    public static PadOutput Start(string deviceId) =>
        new(PadOutputKind.Start, DeviceId: deviceId);

    public static PadOutput Input(in PadState state) =>
        new(PadOutputKind.Input, PadState: state);

    public static PadOutput Neutralize() =>
        new(PadOutputKind.Neutralize);

    public static PadOutput End(SessionEndReason reason) =>
        new(PadOutputKind.End, EndReason: reason);
}

public readonly record struct SessionTransition(
    SessionState PreviousState,
    SessionState NewState,
    SessionEndReason? EndReason,
    bool Accepted,
    PadOutput Output);
