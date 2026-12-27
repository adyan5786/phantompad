using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Exceptions;
using Nefarius.ViGEm.Client.Targets;
using Nefarius.ViGEm.Client.Targets.DualShock4;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;

namespace PhantomPad.Windows.Pad;

public sealed class ViGemDs4Pad : IVirtualPad
{
    internal const byte OutputReportId = 0x05;
    private const byte FlagRumble = 0x01;
    private const byte FlagLightbar = 0x02;
    private const int MinOutputReportLength = 9;
    private const int MaxOutputReportLength = 64;
    private const int FeedbackPollTimeoutMs = 250;
    private const int FeedbackThreadJoinTimeoutMs = 1000;

    private readonly Ds4ReportExBuilder _reportBuilder = new();
    private readonly byte[] _reportBuffer = new byte[Ds4ReportExBuilder.ReportSize];
    private readonly Lock _motionGate = new();

    private ViGEmClient? _client;
    private IDualShock4Controller? _controller;
    private Thread? _feedbackThread;
    private bool _stopFeedback;
    private PadFeedback _lastFeedback;
    private MotionSample _latestMotion;
    private bool _disposed;

    public bool IsPlugged { get; private set; }

    public event Action<byte, byte>? Rumble;

    public event Action<PadFeedback>? Feedback;

    public static bool TryParseDs4OutputReport(
        ReadOnlySpan<byte> report,
        in PadFeedback previous,
        out PadFeedback updated,
        out bool rumbleUpdated,
        out bool lightbarUpdated)
    {
        if (report.Length < MinOutputReportLength || report[0] != OutputReportId)
        {
            updated = previous;
            rumbleUpdated = false;
            lightbarUpdated = false;
            return false;
        }

        byte flags = report[1];
        rumbleUpdated = (flags & FlagRumble) != 0;
        lightbarUpdated = (flags & FlagLightbar) != 0;

        byte smallMotor = rumbleUpdated ? report[4] : previous.SmallMotor;
        byte largeMotor = rumbleUpdated ? report[5] : previous.LargeMotor;
        byte lightbarR = lightbarUpdated ? report[6] : previous.LightbarR;
        byte lightbarG = lightbarUpdated ? report[7] : previous.LightbarG;
        byte lightbarB = lightbarUpdated ? report[8] : previous.LightbarB;
        bool hasLightbar = lightbarUpdated || previous.HasLightbar;

        updated = new PadFeedback(largeMotor, smallMotor, lightbarR, lightbarG, lightbarB, hasLightbar);
        return true;
    }

    public PadResult Plug()
    {
        if (_disposed)
            return PadResult.Fail(PadError.PlugFailed);
        if (IsPlugged)
            return PadResult.Ok();

        ViGEmClient? client = null;
        IDualShock4Controller? controller = null;
        try
        {
            client = new ViGEmClient();
            controller = client.CreateDualShock4Controller();
            controller.Connect();

            _reportBuilder.Reset();
            lock (_motionGate)
                _latestMotion = default;
            _lastFeedback = default;

            Volatile.Write(ref _stopFeedback, false);
            _client = client;
            _controller = controller;
            IsPlugged = true;

            IDualShock4Controller activeController = controller;
            var thread = new Thread(() => FeedbackLoop(activeController))
            {
                IsBackground = true,
                Name = "PhantomPad.Ds4Feedback",
            };
            _feedbackThread = thread;
            thread.Start();

            return PadResult.Ok();
        }
        catch (VigemBusNotFoundException)
        {
            IsPlugged = false;
            Cleanup(client, controller);
            return PadResult.Fail(PadError.DriverMissing);
        }
        catch (Exception)
        {
            IsPlugged = false;
            Cleanup(client, controller);
            return PadResult.Fail(PadError.PlugFailed);
        }
    }

    public PadResult Submit(in PadState state)
    {
        IDualShock4Controller? controller = Volatile.Read(ref _controller);
        if (!IsPlugged || controller is null)
            return PadResult.Fail(PadError.NotPlugged);

        MotionSample motion;
        lock (_motionGate)
            motion = _latestMotion;

        if (!_reportBuilder.TryWrite(_reportBuffer, in state, in motion))
            return PadResult.Fail(PadError.PlugFailed);

        try
        {
            controller.SubmitRawReport(_reportBuffer);
            return PadResult.Ok();
        }
        catch (Exception)
        {
            return PadResult.Fail(PadError.PlugFailed);
        }
    }

    public void SubmitMotion(in MotionSample sample)
    {
        lock (_motionGate)
            _latestMotion = sample;
    }

    public void Unplug()
    {
        if (!IsPlugged)
            return;

        IsPlugged = false;
        Volatile.Write(ref _stopFeedback, true);
        StopFeedbackThread();

        _reportBuilder.Reset();
        lock (_motionGate)
            _latestMotion = default;
        _lastFeedback = default;

        ViGEmClient? client = Interlocked.Exchange(ref _client, null);
        IDualShock4Controller? controller = Interlocked.Exchange(ref _controller, null);
        Cleanup(client, controller);
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        Unplug();
    }

    private void FeedbackLoop(IDualShock4Controller controller)
    {
        byte[] buffer = new byte[MaxOutputReportLength];
        while (!Volatile.Read(ref _stopFeedback))
        {
            try
            {
                IEnumerable<byte>? raw = controller.AwaitRawOutputReport(FeedbackPollTimeoutMs, out bool timedOut);
                if (timedOut || Volatile.Read(ref _stopFeedback) || raw is null)
                    continue;

                int len = 0;
                foreach (byte b in raw)
                {
                    if (len >= buffer.Length)
                        break;
                    buffer[len++] = b;
                }

                if (!TryParseDs4OutputReport(
                        buffer.AsSpan(0, len),
                        in _lastFeedback,
                        out PadFeedback updated,
                        out bool rumbleUpdated,
                        out bool lightbarUpdated))
                {
                    continue;
                }

                _lastFeedback = updated;

                if (rumbleUpdated)
                    Rumble?.Invoke(updated.LargeMotor, updated.SmallMotor);

                if (rumbleUpdated || lightbarUpdated)
                    Feedback?.Invoke(updated);
            }
            catch (Exception)
            {
                break;
            }
        }
    }

    private void StopFeedbackThread()
    {
        Volatile.Write(ref _stopFeedback, true);
        Thread? thread = Interlocked.Exchange(ref _feedbackThread, null);
        if (thread is not null && thread != Thread.CurrentThread)
        {
            try { thread.Join(FeedbackThreadJoinTimeoutMs); } catch { /* best effort */ }
        }
    }

    private void Cleanup(ViGEmClient? client, IDualShock4Controller? controller)
    {
        StopFeedbackThread();

        if (controller is not null)
        {
            try { controller.Disconnect(); } catch { /* best effort */ }
            if (controller is IDisposable disposableController)
            {
                try { disposableController.Dispose(); } catch { /* best effort */ }
            }
        }
        client?.Dispose();
    }
}
