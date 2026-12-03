using System.Net;
using System.Runtime.InteropServices;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Windows.Pad;

namespace PhantomPad.App;

internal static class Program
{
    private const int AttachParentProcess = -1;

    [STAThread]
    private static int Main(string[] args)
    {
        if (!TryParseDevLinkArgs(args, out bool devLink, out int port, out string? error))
        {
            AttachParentConsoleIfNeeded();
            Console.Error.WriteLine(error);
            return 1;
        }

        if (!devLink)
            return 0;

        AttachParentConsoleIfNeeded();

#if DEV_INSECURE_LINK
        return RunDevLinkAsync(port).GetAwaiter().GetResult();
#else
        Console.Error.WriteLine("--dev-link is only compiled in Debug builds.");
        return 1;
#endif
    }

    private static bool TryParseDevLinkArgs(string[] args, out bool devLink, out int port, out string? error)
    {
        devLink = false;
        port = ProtocolConstants.DefaultUdpPort;
        error = null;

        for (int i = 0; i < args.Length; i++)
        {
            string arg = args[i];
            if (string.Equals(arg, "--dev-link", StringComparison.Ordinal))
            {
                devLink = true;
                continue;
            }

            if (string.Equals(arg, "--port", StringComparison.Ordinal))
            {
                if (i + 1 >= args.Length || !int.TryParse(args[++i], out port) || port is < 1 or > 65535)
                {
                    error = "Invalid --port value. Expected 1..65535.";
                    return false;
                }
                continue;
            }

            if (arg.StartsWith("--port=", StringComparison.Ordinal))
            {
                if (!int.TryParse(arg.AsSpan("--port=".Length), out port) || port is < 1 or > 65535)
                {
                    error = "Invalid --port value. Expected 1..65535.";
                    return false;
                }
                continue;
            }
        }

        return true;
    }

#if DEV_INSECURE_LINK
    private static async Task<int> RunDevLinkAsync(int port)
    {
        using var pad = new ViGemPad();
        using var transport = new UdpTransport(new IPEndPoint(IPAddress.Any, port));
        using var host = new DevLinkHost(transport, pad, SystemClock.Instance);
        using var csvLogger = new RollingStatsCsvLogger(RollingStatsCsvLogger.GetDefaultLogDirectory(), SystemClock.Instance);
        using var cts = new CancellationTokenSource();

        ConsoleCancelEventHandler cancelHandler = (_, e) =>
        {
            e.Cancel = true;
            cts.Cancel();
        };
        Console.CancelKeyPress += cancelHandler;

        try
        {
            Console.WriteLine($"PhantomPad dev-link listening on UDP {transport.LocalEndPoint} (insecure plaintext Debug mode)");
            Task rxTask = transport.RunAsync(host.OnDatagramReceived, cts.Token);

            using var timer = new PeriodicTimer(TimeSpan.FromSeconds(1));
            try
            {
                while (await timer.WaitForNextTickAsync(cts.Token).ConfigureAwait(false))
                {
                    HostStatsSample sample = host.TakeStatsSample();
                    csvLogger.WriteSample(in sample);
                    Console.WriteLine($"frames/s={sample.FramesPerSec} stale_drops={sample.StaleDrops} longest_gap_ms={sample.LongestGapMs:F1} loss={sample.LossPct:F1}% load={sample.HostLoadPct}%");
                }
            }
            catch (OperationCanceledException)
            {
            }

            await rxTask.ConfigureAwait(false);
            return 0;
        }
        finally
        {
            Console.CancelKeyPress -= cancelHandler;
        }
    }
#endif

    private static void AttachParentConsoleIfNeeded()
    {
        if (OperatingSystem.IsWindows() && !Console.IsOutputRedirected)
            _ = AttachConsole(AttachParentProcess);
    }

    [DllImport("kernel32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool AttachConsole(int dwProcessId);
}
