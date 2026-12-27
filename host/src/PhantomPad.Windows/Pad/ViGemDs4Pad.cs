using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Exceptions;
using Nefarius.ViGEm.Client.Targets;
using Nefarius.ViGEm.Client.Targets.DualShock4;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;

namespace PhantomPad.Windows.Pad;

public sealed class ViGemDs4Pad : IVirtualPad
{
    private readonly Ds4ReportExBuilder _reportBuilder = new();
    private readonly byte[] _reportBuffer = new byte[Ds4ReportExBuilder.ReportSize];
    private readonly Lock _motionGate = new();

    private ViGEmClient? _client;
    private IDualShock4Controller? _controller;
    private MotionSample _latestMotion;
    private bool _disposed;

    public bool IsPlugged { get; private set; }

    public event Action<byte, byte>? Rumble;

    public event Action<PadFeedback>? Feedback;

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
#pragma warning disable CS0618
            controller.FeedbackReceived += OnFeedbackReceived;
#pragma warning restore CS0618
            controller.Connect();

            _reportBuilder.Reset();
            lock (_motionGate)
                _latestMotion = default;

            _client = client;
            _controller = controller;
            IsPlugged = true;
            return PadResult.Ok();
        }
        catch (VigemBusNotFoundException)
        {
            Cleanup(client, controller);
            return PadResult.Fail(PadError.DriverMissing);
        }
        catch (Exception)
        {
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
        _reportBuilder.Reset();
        lock (_motionGate)
            _latestMotion = default;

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

    private void OnFeedbackReceived(object? sender, DualShock4FeedbackReceivedEventArgs e)
    {
        Rumble?.Invoke(e.LargeMotor, e.SmallMotor);

        LightbarColor? color = e.LightbarColor;
        var feedback = color is null
            ? new PadFeedback(e.LargeMotor, e.SmallMotor, 0, 0, 0, HasLightbar: false)
            : new PadFeedback(e.LargeMotor, e.SmallMotor, color.Red, color.Green, color.Blue, HasLightbar: true);
        Feedback?.Invoke(feedback);
    }

    private void Cleanup(ViGEmClient? client, IDualShock4Controller? controller)
    {
        if (controller is not null)
        {
#pragma warning disable CS0618
            controller.FeedbackReceived -= OnFeedbackReceived;
#pragma warning restore CS0618
            try { controller.Disconnect(); } catch { /* best effort */ }
            if (controller is IDisposable disposableController)
            {
                try { disposableController.Dispose(); } catch { /* best effort */ }
            }
        }
        client?.Dispose();
    }
}
