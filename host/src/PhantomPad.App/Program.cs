using System.Net;
using System.Runtime.InteropServices;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Pad;
using PhantomPad.Windows.Trust;

namespace PhantomPad.App;

internal static class Program
{
    private const int AttachParentProcess = -1;

    [STAThread]
    private static int Main(string[] args) => Execute(args);

    internal static int Execute(string[] args)
    {
        if (!TryParseArgs(args, out bool devLink, out bool pairMode, out bool listenMode, out bool networkCheck, out bool allowPublic, out int port, out string? hostName, out string? error))
        {
            AttachParentConsoleIfNeeded();
            Console.Error.WriteLine(error);
            return 1;
        }

        if (!devLink && !pairMode && !listenMode && !networkCheck)
            return 0;

        AttachParentConsoleIfNeeded();

        if (networkCheck)
        {
            NetworkCheckResult check = NetworkInfo.RunNetworkCheck();
            Console.Write(NetworkInfo.FormatNetworkCheck(check));
            return 0;
        }

        if (pairMode)
            return RunPairingConsoleAsync(port, hostName, allowPublic).GetAwaiter().GetResult();

        if (listenMode)
            return RunSecureLinkAsync(port, hostName, allowPublic).GetAwaiter().GetResult();

#if DEV_INSECURE_LINK
        return RunDevLinkAsync(port).GetAwaiter().GetResult();
#else
        Console.Error.WriteLine("--dev-link is only compiled in Debug builds.");
        return 1;
#endif
    }

    internal static bool TryParseArgs(
        string[] args,
        out bool devLink,
        out bool pairMode,
        out bool listenMode,
        out bool networkCheck,
        out bool allowPublic,
        out int port,
        out string? hostName,
        out string? error)
    {
        devLink = false;
        pairMode = false;
        listenMode = false;
        networkCheck = false;
        allowPublic = false;
        port = ProtocolConstants.DefaultUdpPort;
        hostName = null;
        error = null;

        for (int i = 0; i < args.Length; i++)
        {
            string arg = args[i];
            if (string.Equals(arg, "--dev-link", StringComparison.Ordinal))
            {
                devLink = true;
                continue;
            }

            if (string.Equals(arg, "--pair", StringComparison.Ordinal))
            {
                pairMode = true;
                continue;
            }

            if (string.Equals(arg, "--listen", StringComparison.Ordinal) ||
                string.Equals(arg, "--serve", StringComparison.Ordinal))
            {
                listenMode = true;
                continue;
            }

            if (string.Equals(arg, "--network-check", StringComparison.Ordinal))
            {
                networkCheck = true;
                continue;
            }

            if (string.Equals(arg, "--allow-public", StringComparison.Ordinal))
            {
                allowPublic = true;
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

            if (string.Equals(arg, "--name", StringComparison.Ordinal))
            {
                if (i + 1 >= args.Length)
                {
                    error = "Missing value for --name.";
                    return false;
                }
                hostName = args[++i];
                continue;
            }
        }

        return true;
    }

    private static async Task<int> RunPairingConsoleAsync(int port, string? hostName, bool allowPublic)
    {
        var store = new WindowsTrustedStore();
        _ = store.GetOrCreateHostIdentity();

        var policy = new InterfacePolicy(allowPublic);
        using var transport = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, port),
            policy,
            refreshPolicy: static p => p.UpdateAdapters(NetworkInfo.GetAdapters()),
            log: Console.WriteLine);
        using var window = new PairingWindow(SystemClock.Instance);
        using var pairingHost = new PairingHost(transport, store, window, SystemClock.Instance, hostName);
        using var cts = new CancellationTokenSource();

        ConsoleCancelEventHandler cancelHandler = (_, e) =>
        {
            e.Cancel = true;
            cts.Cancel();
        };
        Console.CancelKeyPress += cancelHandler;

        window.RequestReceived += (deviceName, code6) =>
        {
            Console.WriteLine();
            Console.WriteLine($"Pairing request from '{deviceName}' | Code: {code6}");
            Console.Write("Confirm pairing? [y/n]: ");
        };

        window.Closed += reason =>
        {
            Console.WriteLine($"Pairing window closed ({reason}).");
        };

        pairingHost.PairingSucceeded += record =>
        {
            Console.WriteLine($"Paired and saved '{record.Name}' ({record.DeviceId[..12]}...).");
        };

        pairingHost.PairingFailed += reason =>
        {
            Console.WriteLine($"Pairing failed: {reason}");
        };

        try
        {
            Task rxTask = transport.RunAsync(pairingHost.OnDatagramReceived, cts.Token);
            window.Open();
            Console.WriteLine($"PhantomPad pairing listening on UDP {transport.LocalEndPoint} (120 s window open)");
            Console.WriteLine("Commands: [p]air (open 120s), [c]lose, [l]ist paired devices, [q]uit");

            while (!cts.IsCancellationRequested)
            {
                string? line = await Task.Run(Console.ReadLine, cts.Token).ConfigureAwait(false);
                if (line is null)
                    break;

                string cmd = line.Trim().ToLowerInvariant();
                if (window.HasActiveRequest && !string.IsNullOrEmpty(window.ActiveCode6))
                {
                    if (cmd is "y" or "yes")
                    {
                        if (window.ConfirmActiveRequest())
                            Console.WriteLine("Host confirmed. Waiting for phone confirmation...");
                        continue;
                    }

                    if (cmd is "n" or "no")
                    {
                        window.DeclineActiveRequest();
                        continue;
                    }
                }

                switch (cmd)
                {
                    case "p":
                    case "pair":
                        window.Open();
                        Console.WriteLine("Pairing window opened for 120 s.");
                        break;

                    case "c":
                    case "close":
                        window.Close();
                        break;

                    case "l":
                    case "list":
                        IReadOnlyList<TrustedDeviceRecord> devices = store.GetDevices();
                        Console.WriteLine($"Trusted devices ({devices.Count}):");
                        for (int i = 0; i < devices.Count; i++)
                            Console.WriteLine($"  - {devices[i].Name} ({devices[i].DeviceId[..12]}...) revoked={devices[i].Revoked}");
                        break;

                    case "q":
                    case "quit":
                        cts.Cancel();
                        break;

                    case "":
                        break;

                    default:
                        Console.WriteLine("Unknown command. Use p/c/l/q (or y/n for an active request).");
                        break;
                }
            }

            await rxTask.ConfigureAwait(false);
            return 0;
        }
        catch (OperationCanceledException)
        {
            return 0;
        }
        finally
        {
            Console.CancelKeyPress -= cancelHandler;
        }
    }

    private static async Task<int> RunSecureLinkAsync(int port, string? hostName, bool allowPublic)
    {
        var store = new WindowsTrustedStore();
        _ = store.GetOrCreateHostIdentity();

        var policy = new InterfacePolicy(allowPublic);
        using var pad = new ViGemPad();
        using var transport = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, port),
            policy,
            refreshPolicy: static p => p.UpdateAdapters(NetworkInfo.GetAdapters()),
            log: Console.WriteLine);
        var options = new SecureLinkHostOptions
        {
            HostName = hostName,
            UdpPort = (ushort)port,
            DiscoveryArmed = true,
        };
        using var host = new SecureLinkHost(transport, store, pad, SystemClock.Instance, options);
        using var csvLogger = new RollingStatsCsvLogger(RollingStatsCsvLogger.GetDefaultLogDirectory(), SystemClock.Instance);
        using var cts = new CancellationTokenSource();

        ConsoleCancelEventHandler cancelHandler = (_, e) =>
        {
            e.Cancel = true;
            cts.Cancel();
        };
        Console.CancelKeyPress += cancelHandler;

        host.DeviceConnected += name => Console.WriteLine($"Device authenticated (Noise IK): {name}");
        host.VersionMismatch += msg => Console.Error.WriteLine(msg);

        try
        {
            Console.WriteLine($"PhantomPad secure host listening on UDP {transport.LocalEndPoint} (Noise IK)");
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
