using System.Diagnostics;
using System.Net;
using System.Security.Cryptography;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Transport;

namespace PhantomPad.Tools.FakePhone;

public enum FakePhoneScenario
{
    HoldA,
    Sweep,
    Mash,
    Idle,
}

public sealed record FakePhoneOptions
{
    public IPEndPoint HostEndPoint { get; init; } = new(IPAddress.Loopback, ProtocolConstants.DefaultUdpPort);

    public FakePhoneScenario Scenario { get; init; } = FakePhoneScenario.HoldA;

    public int RateHz { get; init; } = 125;

    public int DurationMs { get; init; } = 2000;

    public bool SendByeOnStop { get; init; }
}

public sealed class FakePhoneRunner : IDisposable
{
    private static readonly PadButtons[] MashButtons =
    [
        PadButtons.A,
        PadButtons.B,
        PadButtons.X,
        PadButtons.Y,
        PadButtons.LB,
        PadButtons.RB,
        PadButtons.DUp,
        PadButtons.DRight,
        PadButtons.DDown,
        PadButtons.DLeft,
    ];

    private readonly UdpTransport _transport;
    private readonly Bytes16 _clientId;
#if DEV_INSECURE_LINK
    private ulong _counter = 1;
    private uint _sessionId;
#endif
    private volatile bool _disposed;

    public FakePhoneRunner()
    {
        _transport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        Span<byte> idBytes = stackalloc byte[Bytes16.Size];
        RandomNumberGenerator.Fill(idBytes);
        Bytes16.TryFrom(idBytes, out _clientId);
    }

#if DEV_INSECURE_LINK
    public uint SessionId => _sessionId;
#else
    public uint SessionId => 0;
#endif

    public int FramesSent { get; private set; }

    public int AcksReceived { get; private set; }

    public PadState LastSentState { get; private set; } = PadState.Neutral;

    public static bool TryParseScenario(string value, out FakePhoneScenario scenario)
    {
        switch (value.Trim().ToLowerInvariant())
        {
            case "hold-a":
            case "holda":
                scenario = FakePhoneScenario.HoldA;
                return true;
            case "sweep":
            case "sweep-sticks":
                scenario = FakePhoneScenario.Sweep;
                return true;
            case "mash":
                scenario = FakePhoneScenario.Mash;
                return true;
            case "idle":
            case "heartbeat":
                scenario = FakePhoneScenario.Idle;
                return true;
            default:
                scenario = default;
                return false;
        }
    }

    public static PadState EvaluateScenario(FakePhoneScenario scenario, int stepIndex, double elapsedMs, int totalDurationMs)
    {
        switch (scenario)
        {
            case FakePhoneScenario.HoldA:
                return PadState.Neutral with { Buttons = PadButtons.A };

            case FakePhoneScenario.Sweep:
            {
                double t = totalDurationMs > 0 ? Math.Clamp(elapsedMs / totalDurationMs, 0.0, 1.0) : 0.0;
                double leftAngle = 2.0 * Math.PI * t;
                double rightAngle = -2.0 * Math.PI * t + Math.PI / 2.0;
                return PadState.Neutral with
                {
                    LeftX = (short)Math.Clamp(Math.Cos(leftAngle) * short.MaxValue, short.MinValue, short.MaxValue),
                    LeftY = (short)Math.Clamp(Math.Sin(leftAngle) * short.MaxValue, short.MinValue, short.MaxValue),
                    RightX = (short)Math.Clamp(Math.Cos(rightAngle) * short.MaxValue, short.MinValue, short.MaxValue),
                    RightY = (short)Math.Clamp(Math.Sin(rightAngle) * short.MaxValue, short.MinValue, short.MaxValue),
                };
            }

            case FakePhoneScenario.Mash:
            {
                // Toggle buttons at 20 Hz (50 ms per step) regardless of transport send rate.
                int mashStep = (int)(elapsedMs / 50.0);
                PadButtons btn = (mashStep & 1) == 0
                    ? MashButtons[(mashStep / 2) % MashButtons.Length]
                    : PadButtons.None;
                return PadState.Neutral with { Buttons = btn };
            }

            case FakePhoneScenario.Idle:
            default:
                _ = stepIndex;
                return PadState.Neutral;
        }
    }

    public async Task RunAsync(FakePhoneOptions options, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(options);
        await RunScriptAsync(
            options.HostEndPoint,
            [(options.Scenario, options.RateHz, options.DurationMs)],
            options.SendByeOnStop,
            cancellationToken).ConfigureAwait(false);
    }

    public async Task RunScriptAsync(
        IPEndPoint hostEndPoint,
        IReadOnlyList<(FakePhoneScenario Scenario, int RateHz, int DurationMs)> segments,
        bool sendByeOnStop = false,
        CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(hostEndPoint);
        ArgumentNullException.ThrowIfNull(segments);
        ObjectDisposedException.ThrowIf(_disposed, this);

#if !DEV_INSECURE_LINK
        throw new NotSupportedException("FakePhoneRunner dev-link requires a Debug build (DEV_INSECURE_LINK).");
#else
        using var loopCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        var helloAckTcs = new TaskCompletionSource<uint>(TaskCreationOptions.RunContinuationsAsynchronously);

        Task rxTask = _transport.RunAsync((frame, _, _) =>
        {
            if (!FrameReader.TryReadHeader(frame, out FrameHeader header, out ReadOnlySpan<byte> body, out _))
                return;

            if (header.Type == MessageType.HelloAck &&
                header.SessionId != 0 &&
                FrameReader.TryReadHelloAck(body, out HelloAckPayload ack, out _) &&
                !ack.AuthRequired)
            {
                helloAckTcs.TrySetResult(header.SessionId);
            }
            else if (header.Type == MessageType.Ack && header.SessionId == _sessionId)
            {
                AcksReceived++;
            }
        }, loopCts.Token);

        try
        {
            _sessionId = await HandshakeWithRetryAsync(hostEndPoint, helloAckTcs.Task, loopCts.Token).ConfigureAwait(false);

            foreach (var (scenario, rateHz, durationMs) in segments)
            {
                if (rateHz is < ProtocolConstants.MinInputRateHz or > ProtocolConstants.MaxInputRateHz)
                    throw new ArgumentOutOfRangeException(nameof(segments), rateHz, "RateHz must be 1..1000.");

                double effectiveRate = scenario == FakePhoneScenario.Idle && rateHz <= 0 ? 30.0 : rateHz;
                double intervalMs = scenario == FakePhoneScenario.Idle && rateHz == 30
                    ? 33.0
                    : 1000.0 / effectiveRate;

                await StreamSegmentAsync(hostEndPoint, scenario, intervalMs, durationMs, loopCts.Token).ConfigureAwait(false);
            }

            if (sendByeOnStop)
                SendBye(hostEndPoint, ByeReason.User);
        }
        finally
        {
            loopCts.Cancel();
            await rxTask.ConfigureAwait(false);
        }
#endif
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        _transport.Dispose();
    }

#if DEV_INSECURE_LINK
    private async Task<uint> HandshakeWithRetryAsync(
        IPEndPoint hostEndPoint,
        Task<uint> helloAckTask,
        CancellationToken cancellationToken)
    {
        for (int attempt = 0; attempt < 20; attempt++)
        {
            cancellationToken.ThrowIfCancellationRequested();
            SendHello(hostEndPoint);

            Task delay = Task.Delay(150, cancellationToken);
            Task completed = await Task.WhenAny(helloAckTask, delay).ConfigureAwait(false);
            if (completed == helloAckTask)
                return await helloAckTask.ConfigureAwait(false);
        }

        throw new TimeoutException("Timed out waiting for HELLO_ACK from host.");
    }

    private async Task StreamSegmentAsync(
        IPEndPoint hostEndPoint,
        FakePhoneScenario scenario,
        double intervalMs,
        int durationMs,
        CancellationToken cancellationToken)
    {
        long startTs = Stopwatch.GetTimestamp();
        double freqMs = Stopwatch.Frequency / 1000.0;
        int step = 0;

        while (!cancellationToken.IsCancellationRequested)
        {
            double elapsedMs = (Stopwatch.GetTimestamp() - startTs) / freqMs;
            if (elapsedMs >= durationMs)
                break;

            PadState state = EvaluateScenario(scenario, step, elapsedMs, durationMs);
            SendState(hostEndPoint, state);
            LastSentState = state;
            FramesSent++;
            step++;

            double nextTargetMs = step * intervalMs;
            double waitMs = nextTargetMs - ((Stopwatch.GetTimestamp() - startTs) / freqMs);
            if (waitMs >= 1.0)
                await Task.Delay((int)waitMs, cancellationToken).ConfigureAwait(false);
        }
    }

    private void SendHello(IPEndPoint hostEndPoint)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.HelloPayloadSize];
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Hello, FrameFlags.None, 0, 1);
        var payload = new HelloPayload(1, 1, ProtocolCapabilities.Rumble, _clientId, Bytes16.Zero, 125);
        if (FrameWriter.TryWriteHello(buf, in header, in payload, out int written))
            _transport.Send(buf.Slice(0, written), hostEndPoint);
    }

    private void SendState(IPEndPoint hostEndPoint, in PadState state)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        ulong counter = _counter++;
        ulong tsUs = (ulong)(Stopwatch.GetTimestamp() * 1_000_000L / Stopwatch.Frequency);
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, _sessionId, counter);
        var payload = StatePayload.FromPadState(state, PadButtons.None, tsUs);
        if (FrameWriter.TryWriteState(buf, in header, in payload, out int written))
            _transport.Send(buf.Slice(0, written), hostEndPoint);
    }

    private void SendBye(IPEndPoint hostEndPoint, ByeReason reason)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize + ProtocolConstants.ByeBodySize];
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, _sessionId, _counter++);
        var reliable = new ReliablePrefix(1, 0);
        var bye = new ByePayload(reason, ProtocolErrorCode.None);
        if (FrameWriter.TryWriteBye(buf, in header, in bye, reliable, out int written))
            _transport.Send(buf.Slice(0, written), hostEndPoint);
    }
#endif
}
