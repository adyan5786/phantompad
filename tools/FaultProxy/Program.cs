using System.Net;
using PhantomPad.Core.Protocol;
using PhantomPad.Tools.FaultProxy;

if (!TryParseArgs(args, out FaultProxyOptions options, out int blackoutAtMs, out int blackoutMs, out string? error))
{
    Console.Error.WriteLine(error);
    return 1;
}

using var cts = new CancellationTokenSource();
Console.CancelKeyPress += (_, e) =>
{
    e.Cancel = true;
    cts.Cancel();
};

using var proxy = new UdpFaultProxy(options);
Console.WriteLine(
    $"FaultProxy listening on {proxy.ListenEndPoint} -> {proxy.TargetEndPoint} " +
    $"(seed={options.Seed} loss={options.LossPercent}% delay={options.BaseDelayMs}ms jitter={options.JitterMs}ms reorder={options.ReorderPercent}% dup={options.DuplicatePercent}%)");

if (blackoutMs > 0)
{
    _ = Task.Run(async () =>
    {
        try
        {
            if (blackoutAtMs > 0)
                await Task.Delay(blackoutAtMs, cts.Token);
            Console.WriteLine($"Triggering blackout for {blackoutMs} ms...");
            proxy.TriggerBlackout(TimeSpan.FromMilliseconds(blackoutMs));
        }
        catch (OperationCanceledException)
        {
        }
    });
}

try
{
    await proxy.RunAsync(cts.Token);
}
catch (OperationCanceledException)
{
}

Console.WriteLine(
    $"Stopped: forwarded={proxy.ForwardedCount} dropped_loss={proxy.DroppedLossCount} " +
    $"dropped_blackout={proxy.DroppedBlackoutCount} reordered={proxy.ReorderedCount} duplicated={proxy.DuplicatedCount}");
return 0;

static bool TryParseArgs(
    string[] args,
    out FaultProxyOptions options,
    out int blackoutAtMs,
    out int blackoutMs,
    out string? error)
{
    int listenPort = 45822;
    IPAddress targetHost = IPAddress.Loopback;
    int targetPort = ProtocolConstants.DefaultUdpPort;
    int seed = 1;
    double lossPct = 0;
    int delayMs = 0;
    int jitterMs = 0;
    double reorderPct = 0;
    double dupPct = 0;
    blackoutAtMs = 0;
    blackoutMs = 0;

    for (int i = 0; i < args.Length; i++)
    {
        string arg = args[i];
        switch (arg)
        {
            case "--listen-port" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out listenPort) || listenPort is < 1 or > 65535)
                    return Fail("Invalid --listen-port (1..65535).", out options, out error);
                break;

            case "--target-host" when i + 1 < args.Length:
                if (!IPAddress.TryParse(args[++i], out targetHost!))
                    return Fail("Invalid --target-host IP.", out options, out error);
                break;

            case "--target-port" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out targetPort) || targetPort is < 1 or > 65535)
                    return Fail("Invalid --target-port (1..65535).", out options, out error);
                break;

            case "--seed" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out seed))
                    return Fail("Invalid --seed integer.", out options, out error);
                break;

            case "--loss" when i + 1 < args.Length:
                if (!double.TryParse(args[++i], out lossPct) || lossPct is < 0 or > 100)
                    return Fail("Invalid --loss percentage (0..100).", out options, out error);
                break;

            case "--delay" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out delayMs) || delayMs < 0)
                    return Fail("Invalid --delay ms (>= 0).", out options, out error);
                break;

            case "--jitter" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out jitterMs) || jitterMs < 0)
                    return Fail("Invalid --jitter ms (>= 0).", out options, out error);
                break;

            case "--reorder" when i + 1 < args.Length:
                if (!double.TryParse(args[++i], out reorderPct) || reorderPct is < 0 or > 100)
                    return Fail("Invalid --reorder percentage (0..100).", out options, out error);
                break;

            case "--duplicate" when i + 1 < args.Length:
                if (!double.TryParse(args[++i], out dupPct) || dupPct is < 0 or > 100)
                    return Fail("Invalid --duplicate percentage (0..100).", out options, out error);
                break;

            case "--blackout-ms" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out blackoutMs) || blackoutMs < 0)
                    return Fail("Invalid --blackout-ms (>= 0).", out options, out error);
                break;

            case "--blackout-at-ms" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out blackoutAtMs) || blackoutAtMs < 0)
                    return Fail("Invalid --blackout-at-ms (>= 0).", out options, out error);
                break;

            default:
                return Fail($"Unknown or incomplete argument: {arg}", out options, out error);
        }
    }

    options = new FaultProxyOptions
    {
        ListenEndPoint = new IPEndPoint(IPAddress.Loopback, listenPort),
        TargetEndPoint = new IPEndPoint(targetHost, targetPort),
        Seed = seed,
        LossPercent = lossPct,
        BaseDelayMs = delayMs,
        JitterMs = jitterMs,
        ReorderPercent = reorderPct,
        DuplicatePercent = dupPct,
    };
    error = null;
    return true;

    static bool Fail(string message, out FaultProxyOptions opts, out string? err)
    {
        opts = new FaultProxyOptions();
        err = message;
        return false;
    }
}
