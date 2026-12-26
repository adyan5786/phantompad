namespace PhantomPad.Core.Pad;

public enum PadError
{
    None = 0,
    DriverMissing = 1,
    PlugFailed = 2,
    NotPlugged = 3,
}

public readonly record struct PadResult(bool IsSuccess, PadError Error)
{
    public static PadResult Ok() => new(true, PadError.None);

    public static PadResult Fail(PadError error) =>
        error == PadError.None
            ? throw new ArgumentException("Failure must specify a non-None PadError.", nameof(error))
            : new(false, error);
}

public readonly record struct PadResult<T>(bool IsSuccess, T? Value, PadError Error)
{
    public static PadResult<T> Ok(T value)
    {
        ArgumentNullException.ThrowIfNull(value);
        return new(true, value, PadError.None);
    }

    public static PadResult<T> Fail(PadError error) =>
        error == PadError.None
            ? throw new ArgumentException("Failure must specify a non-None PadError.", nameof(error))
            : new(false, default, error);
}
