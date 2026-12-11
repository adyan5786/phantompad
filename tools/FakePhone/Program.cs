using System.Net;
using PhantomPad.Core.Protocol;
using PhantomPad.Tools.FakePhone;

if (!TryParseArgs(args, out FakePhoneOptions? options, out string? error))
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

using var runner = new FakePhoneRunner();
Console.WriteLine($"FakePhone -> {options.HostEndPoint} scenario={options.Scenario} rate={options.RateHz}Hz duration={options.DurationMs}ms");
#if DEV_INSECURE_LINK
try
{
    await runner.RunAsync(options, cts.Token);
}
catch (OperationCanceledException)
{
}

Console.WriteLine($"Done: session=0x{runner.SessionId:X8} sent={runner.FramesSent} acks={runner.AcksReceived}");
return 0;
#else
Console.Error.WriteLine("FakePhone CLI dev-link requires Debug configuration (DEV_INSECURE_LINK).");
return 1;
#endif

static bool TryParseArgs(string[] args, out FakePhoneOptions options, out string? error)
{
    IPAddress host = IPAddress.Loopback;
    int port = ProtocolConstants.DefaultUdpPort;
    FakePhoneScenario scenario = FakePhoneScenario.HoldA;
    int rateHz = 125;
    int durationMs = 2000;
    bool sendBye = false;

    for (int i = 0; i < args.Length; i++)
    {
        string arg = args[i];
        switch (arg)
        {
            case "--host" when i + 1 < args.Length:
                if (!IPAddress.TryParse(args[++i], out host!))
                {
                    options = new FakePhoneOptions();
                    error = "Invalid --host IP address.";
                    return false;
                }
                break;

            case "--port" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out port) || port is < 1 or > 65535)
                {
                    options = new FakePhoneOptions();
                    error = "Invalid --port (1..65535).";
                    return false;
                }
                break;

            case "--scenario" when i + 1 < args.Length:
                if (!FakePhoneRunner.TryParseScenario(args[++i], out scenario))
                {
                    options = new FakePhoneOptions();
                    error = "Invalid --scenario. Use: hold-a | sweep | mash | idle.";
                    return false;
                }
                break;

            case "--rate" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out rateHz) || rateHz is < 1 or > 1000)
                {
                    options = new FakePhoneOptions();
                    error = "Invalid --rate (1..1000 Hz).";
                    return false;
                }
                break;

            case "--duration-ms" when i + 1 < args.Length:
                if (!int.TryParse(args[++i], out durationMs) || durationMs <= 0)
                {
                    options = new FakePhoneOptions();
                    error = "Invalid --duration-ms (> 0).";
                    return false;
                }
                break;

            case "--bye":
                sendBye = true;
                break;

            default:
                options = new FakePhoneOptions();
                error = $"Unknown or incomplete argument: {arg}";
                return false;
        }
    }

    if (scenario == FakePhoneScenario.Idle && !args.Contains("--rate"))
        rateHz = 30;

    options = new FakePhoneOptions
    {
        HostEndPoint = new IPEndPoint(host, port),
        Scenario = scenario,
        RateHz = rateHz,
        DurationMs = durationMs,
        SendByeOnStop = sendBye,
    };
    error = null;
    return true;
}
