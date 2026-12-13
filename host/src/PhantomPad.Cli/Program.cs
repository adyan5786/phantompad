using System.Net;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Pad;
using PhantomPad.Windows.Runtime;
#if DEV_INSECURE_LINK
using PhantomPad.Core.Session;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
#endif

namespace PhantomPad.Cli;

internal static class Program
{
    private static int Main(string[] args) => Execute(args);

    internal static int Execute(string[] args)
    {
        if (!TryParseArgs(args, out bool devLink, out bool pairMode, out bool listenMode, out bool networkCheck, out bool allowPublic, out int port, out string? hostName, out string? error))
        {
            Console.Error.WriteLine(error);
            return 1;
        }

        if (!devLink && !pairMode && !listenMode && !networkCheck)
            return 0;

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
        using var runtime = new HostRuntime();
        using PairingSessionHandle pairing = runtime.StartPairing(new HostRuntimeOptions
        {
            Port = (ushort)port,
            HostName = hostName,
            AllowPublic = allowPublic,
            EnableStatsCsv = false,
            Log = Console.WriteLine,
        });
        using var cts = new CancellationTokenSource();

        ConsoleCancelEventHandler cancelHandler = (_, e) =>
        {
            e.Cancel = true;
            cts.Cancel();
        };
        Console.CancelKeyPress += cancelHandler;

        pairing.Window.RequestReceived += (deviceName, code6) =>
        {
            Console.WriteLine();
            Console.WriteLine($"Pairing request from '{deviceName}' | Code: {code6}");
            Console.Write("Confirm pairing? [y/n]: ");
        };

        pairing.Window.Closed += reason =>
        {
            Console.WriteLine($"Pairing window closed ({reason}).");
        };

        pairing.Host.PairingSucceeded += record =>
        {
            Console.WriteLine($"Paired and saved '{record.Name}' ({record.DeviceId[..12]}...).");
        };

        pairing.Host.PairingFailed += reason =>
        {
            Console.WriteLine($"Pairing failed: {reason}");
        };

        try
        {
            pairing.Window.Open();
            Console.WriteLine($"PhantomPad pairing listening on UDP {pairing.LocalEndPoint} (120 s window open)");
            Console.WriteLine("Commands: [p]air (open 120s), [c]lose, [l]ist paired devices, [q]uit");

            while (!cts.IsCancellationRequested)
            {
                string? line = await Task.Run(Console.ReadLine, cts.Token).ConfigureAwait(false);
                if (line is null)
                    break;

                string cmd = line.Trim().ToLowerInvariant();
                if (pairing.Window.HasActiveRequest && !string.IsNullOrEmpty(pairing.Window.ActiveCode6))
                {
                    if (cmd is "y" or "yes")
                    {
                        if (pairing.Window.ConfirmActiveRequest())
                            Console.WriteLine("Host confirmed. Waiting for phone confirmation...");
                        continue;
                    }

                    if (cmd is "n" or "no")
                    {
                        pairing.Window.DeclineActiveRequest();
                        continue;
                    }
                }

                switch (cmd)
                {
                    case "p":
                    case "pair":
                        pairing.Window.Open();
                        Console.WriteLine("Pairing window opened for 120 s.");
                        break;

                    case "c":
                    case "close":
                        pairing.Window.Close();
                        break;

                    case "l":
                    case "list":
                        IReadOnlyList<TrustedDeviceRecord> devices = pairing.Store.GetDevices();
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
        using var runtime = new HostRuntime();
        using var cts = new CancellationTokenSource();

        ConsoleCancelEventHandler cancelHandler = (_, e) =>
        {
            e.Cancel = true;
            cts.Cancel();
        };
        Console.CancelKeyPress += cancelHandler;

        runtime.DeviceConnected += name => Console.WriteLine($"Device authenticated (Noise IK): {name}");
        runtime.VersionMismatch += msg => Console.Error.WriteLine(msg);

        try
        {
            var options = new HostRuntimeOptions
            {
                Port = (ushort)port,
                HostName = hostName,
                AllowPublic = allowPublic,
                DiscoveryArmed = true,
                EnableStatsCsv = true,
                Log = Console.WriteLine,
            };

            if (!runtime.TryStartListening(options))
            {
                Console.Error.WriteLine(runtime.LastError ?? "Failed to start host.");
                return 1;
            }

            Console.WriteLine($"PhantomPad secure host listening on UDP {runtime.LocalEndPoint} (Noise IK)");

            using var timer = new PeriodicTimer(TimeSpan.FromSeconds(1));
            try
            {
                while (await timer.WaitForNextTickAsync(cts.Token).ConfigureAwait(false))
                {
                    HostStatsSample? maybeSample = runtime.TakeStatsSample();
                    if (maybeSample is HostStatsSample sample)
                        Console.WriteLine($"frames/s={sample.FramesPerSec} stale_drops={sample.StaleDrops} longest_gap_ms={sample.LongestGapMs:F1} loss={sample.LossPct:F1}% load={sample.HostLoadPct}%");
                }
            }
            catch (OperationCanceledException)
            {
            }

            runtime.StopListening();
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
}
