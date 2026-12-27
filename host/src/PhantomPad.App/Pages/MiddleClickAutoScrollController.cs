namespace PhantomPad.App.Pages;

internal sealed class MiddleClickAutoScrollController
{
    public const double DefaultDeadzonePx = 8.0;
    public const double DefaultSpeedFactor = 0.25;
    public const double MaxDeltaPerTick = 48.0;

    private readonly double _deadzonePx;
    private readonly double _speedFactor;
    private double _anchorY;
    private double _currentY;

    public MiddleClickAutoScrollController(
        double deadzonePx = DefaultDeadzonePx,
        double speedFactor = DefaultSpeedFactor)
    {
        _deadzonePx = deadzonePx;
        _speedFactor = speedFactor;
    }

    public bool IsActive { get; private set; }
    public double AnchorY => _anchorY;

    public bool Toggle(double pointerY)
    {
        if (IsActive)
        {
            Cancel();
            return false;
        }

        IsActive = true;
        _anchorY = pointerY;
        _currentY = pointerY;
        return true;
    }

    public void UpdatePointer(double pointerY)
    {
        if (!IsActive)
            return;

        _currentY = pointerY;
    }

    public double ComputeTickDelta()
    {
        if (!IsActive)
            return 0.0;

        double offset = _currentY - _anchorY;
        double magnitude = Math.Abs(offset) - _deadzonePx;
        if (magnitude <= 0.0)
            return 0.0;

        double delta = Math.Sign(offset) * magnitude * _speedFactor;
        return Math.Clamp(delta, -MaxDeltaPerTick, MaxDeltaPerTick);
    }

    public void Cancel()
    {
        IsActive = false;
        _anchorY = 0.0;
        _currentY = 0.0;
    }
}
