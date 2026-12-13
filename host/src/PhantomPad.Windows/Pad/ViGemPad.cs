using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Exceptions;
using Nefarius.ViGEm.Client.Targets;
using Nefarius.ViGEm.Client.Targets.Xbox360;
using PhantomPad.Core.Pad;

namespace PhantomPad.Windows.Pad;

public sealed class ViGemPad : IVirtualPad
{
    private ViGEmClient? _client;
    private IXbox360Controller? _controller;
    private bool _disposed;

    public bool IsPlugged { get; private set; }

    public event Action<byte, byte>? Rumble;

    public static bool IsDriverInstalled()
    {
        try
        {
            using var client = new ViGEmClient();
            return true;
        }
        catch (VigemBusNotFoundException)
        {
            return false;
        }
        catch (Exception)
        {
            return false;
        }
    }

    public PadResult Plug()
    {
        if (_disposed)
            return PadResult.Fail(PadError.PlugFailed);
        if (IsPlugged)
            return PadResult.Ok();

        ViGEmClient? client = null;
        IXbox360Controller? controller = null;
        try
        {
            client = new ViGEmClient();
            controller = client.CreateXbox360Controller();
            controller.AutoSubmitReport = false;
            controller.FeedbackReceived += OnFeedbackReceived;
            controller.Connect();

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
        if (!IsPlugged || _controller is null)
            return PadResult.Fail(PadError.NotPlugged);

        var buttons = state.Buttons;
        _controller.SetButtonState(Xbox360Button.A, (buttons & PadButtons.A) != 0);
        _controller.SetButtonState(Xbox360Button.B, (buttons & PadButtons.B) != 0);
        _controller.SetButtonState(Xbox360Button.X, (buttons & PadButtons.X) != 0);
        _controller.SetButtonState(Xbox360Button.Y, (buttons & PadButtons.Y) != 0);
        _controller.SetButtonState(Xbox360Button.LeftShoulder, (buttons & PadButtons.LB) != 0);
        _controller.SetButtonState(Xbox360Button.RightShoulder, (buttons & PadButtons.RB) != 0);
        _controller.SetButtonState(Xbox360Button.Back, (buttons & PadButtons.Back) != 0);
        _controller.SetButtonState(Xbox360Button.Start, (buttons & PadButtons.Start) != 0);
        _controller.SetButtonState(Xbox360Button.LeftThumb, (buttons & PadButtons.LStick) != 0);
        _controller.SetButtonState(Xbox360Button.RightThumb, (buttons & PadButtons.RStick) != 0);
        _controller.SetButtonState(Xbox360Button.Up, (buttons & PadButtons.DUp) != 0);
        _controller.SetButtonState(Xbox360Button.Down, (buttons & PadButtons.DDown) != 0);
        _controller.SetButtonState(Xbox360Button.Left, (buttons & PadButtons.DLeft) != 0);
        _controller.SetButtonState(Xbox360Button.Right, (buttons & PadButtons.DRight) != 0);
        _controller.SetButtonState(Xbox360Button.Guide, (buttons & PadButtons.Guide) != 0);

        _controller.SetAxisValue(Xbox360Axis.LeftThumbX, state.LeftX);
        _controller.SetAxisValue(Xbox360Axis.LeftThumbY, state.LeftY);
        _controller.SetAxisValue(Xbox360Axis.RightThumbX, state.RightX);
        _controller.SetAxisValue(Xbox360Axis.RightThumbY, state.RightY);

        _controller.SetSliderValue(Xbox360Slider.LeftTrigger, state.LeftTrigger);
        _controller.SetSliderValue(Xbox360Slider.RightTrigger, state.RightTrigger);

        _controller.SubmitReport();
        return PadResult.Ok();
    }

    public void Unplug()
    {
        if (!IsPlugged)
            return;

        IsPlugged = false;
        Cleanup(_client, _controller);
        _client = null;
        _controller = null;
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        Unplug();
    }

    private void OnFeedbackReceived(object? sender, Xbox360FeedbackReceivedEventArgs e) =>
        Rumble?.Invoke(e.LargeMotor, e.SmallMotor);

    private void Cleanup(ViGEmClient? client, IXbox360Controller? controller)
    {
        if (controller is not null)
        {
            controller.FeedbackReceived -= OnFeedbackReceived;
            try { controller.Disconnect(); } catch { /* best effort */ }
        }
        client?.Dispose();
    }
}
