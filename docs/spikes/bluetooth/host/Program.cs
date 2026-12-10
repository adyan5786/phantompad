using System.Buffers.Binary;
using System.Diagnostics;

namespace BtSpikeHost;

internal static class Program
{
    private const int FrameSize = 40;
    private static readonly Guid DefaultUuid = Guid.Parse("7f3c9a10-4b2d-4c8e-9f1a-5068616e746f");

    private static bool _pacedTx;
    private static int _txHz = 125;

    public static int Main(string[] args)
    {
        string impl = "32feet";
        bool requireAuth = true;
        bool requireEncrypt = true;
        bool singleSession = false;
        Guid serviceUuid = DefaultUuid;

        for (int i = 0; i < args.Length; i++)
        {
            switch (args[i])
            {
                case "--impl" when i + 1 < args.Length:
                    impl = args[++i].ToLowerInvariant();
                    break;
                case "--uuid" when i + 1 < args.Length:
                    serviceUuid = Guid.Parse(args[++i]);
                    break;
                case "--no-auth":
                    requireAuth = false;
                    requireEncrypt = false;
                    break;
                case "--auth":
                    requireAuth = true;
                    requireEncrypt = true;
                    break;
                case "--single":
                    singleSession = true;
                    break;
                case "--paced-tx":
                    _pacedTx = true;
                    break;
                case "--tx-hz" when i + 1 < args.Length:
                    _txHz = int.Parse(args[++i]);
                    _pacedTx = true;
                    break;
            }
        }

        Console.WriteLine($"BtSpikeHost impl={impl} uuid={serviceUuid} auth={requireAuth} encrypt={requireEncrypt} single={singleSession}");

        if (impl == "32feet")
        {
            ThirtyTwoFeetRfcommServer.Run(serviceUuid, requireAuth, requireEncrypt, singleSession, HandleClient);
        }
        else if (impl == "winsock")
        {
            WinsockRfcommServer.Run(serviceUuid, requireAuth, requireEncrypt, singleSession, HandleClient);
        }
        else
        {
            Console.Error.WriteLine($"Unknown --impl '{impl}' (use 32feet or winsock)");
            return 2;
        }

        return 0;
    }

    private static void HandleClient(Stream stream, string peer)
    {
        byte[] rxBuf = new byte[FrameSize];
        byte[] txBuf = new byte[FrameSize];
        long hostSeq = 0;
        long rxFrames = 0;
        long txFrames = 0;
        long prevRxTicks = 0;
        double maxGapMs = 0;
        var gapSamples = new List<double>(40_000);
        long startTicks = Stopwatch.GetTimestamp();
        long lastReportTicks = startTicks;

        long lastClientSeq = -1;
        long lastClientTxNs = 0;
        using var cts = new CancellationTokenSource();
        Task? txTask = null;
        if (_pacedTx)
        {
            txTask = Task.Run(() =>
            {
                byte[] pacedTxBuf = new byte[FrameSize];
                long periodTicks = Stopwatch.Frequency / _txHz;
                long nextTick = Stopwatch.GetTimestamp();
                try
                {
                    while (!cts.IsCancellationRequested)
                    {
                        long now = Stopwatch.GetTimestamp();
                        long waitTicks = nextTick - now;
                        if (waitTicks > Stopwatch.Frequency / 500)
                        {
                            Thread.Sleep(1);
                            continue;
                        }
                        while (Stopwatch.GetTimestamp() < nextTick) { }
                        long seqSnap = Volatile.Read(ref lastClientSeq);
                        long txNsSnap = Volatile.Read(ref lastClientTxNs);
                        long hostTxNs = (long)(Stopwatch.GetTimestamp() * (1_000_000_000.0 / Stopwatch.Frequency));
                        BinaryPrimitives.WriteInt64LittleEndian(pacedTxBuf.AsSpan(0, 8), hostSeq++);
                        BinaryPrimitives.WriteInt64LittleEndian(pacedTxBuf.AsSpan(8, 8), hostTxNs);
                        BinaryPrimitives.WriteInt64LittleEndian(pacedTxBuf.AsSpan(16, 8), seqSnap);
                        BinaryPrimitives.WriteInt64LittleEndian(pacedTxBuf.AsSpan(24, 8), txNsSnap);
                        pacedTxBuf.AsSpan(32, 8).Clear();
                        stream.Write(pacedTxBuf, 0, FrameSize);
                        Interlocked.Increment(ref txFrames);
                        nextTick += periodTicks;
                    }
                }
                catch { }
            });
        }

        try
        {
            while (true)
            {
                int filled = 0;
                while (filled < FrameSize)
                {
                    int n = stream.Read(rxBuf, filled, FrameSize - filled);
                    if (n <= 0)
                    {
                        goto Disconnected;
                    }
                    filled += n;
                }

                long nowTicks = Stopwatch.GetTimestamp();
                if (prevRxTicks != 0)
                {
                    double gapMs = (nowTicks - prevRxTicks) * 1000.0 / Stopwatch.Frequency;
                    gapSamples.Add(gapMs);
                    if (gapMs > maxGapMs)
                    {
                        maxGapMs = gapMs;
                    }
                }
                prevRxTicks = nowTicks;
                rxFrames++;

                long clientSeq = BinaryPrimitives.ReadInt64LittleEndian(rxBuf.AsSpan(0, 8));
                long clientTxNs = BinaryPrimitives.ReadInt64LittleEndian(rxBuf.AsSpan(8, 8));

                if (_pacedTx)
                {
                    Volatile.Write(ref lastClientSeq, clientSeq);
                    Volatile.Write(ref lastClientTxNs, clientTxNs);
                }
                else
                {
                    long hostTxNs = (long)(nowTicks * (1_000_000_000.0 / Stopwatch.Frequency));
                    BinaryPrimitives.WriteInt64LittleEndian(txBuf.AsSpan(0, 8), hostSeq++);
                    BinaryPrimitives.WriteInt64LittleEndian(txBuf.AsSpan(8, 8), hostTxNs);
                    BinaryPrimitives.WriteInt64LittleEndian(txBuf.AsSpan(16, 8), clientSeq);
                    BinaryPrimitives.WriteInt64LittleEndian(txBuf.AsSpan(24, 8), clientTxNs);
                    txBuf.AsSpan(32, 8).Clear();

                    stream.Write(txBuf, 0, FrameSize);
                    txFrames++;
                }

                if ((nowTicks - lastReportTicks) >= Stopwatch.Frequency)
                {
                    double elapsedS = (nowTicks - startTicks) * 1.0 / Stopwatch.Frequency;
                    Console.WriteLine($"[host {elapsedS:F1}s] rx={rxFrames} tx={Volatile.Read(ref txFrames)} maxGapMs={maxGapMs:F2}");
                    lastReportTicks = nowTicks;
                }
            }
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[host] Session error for {peer}: {ex.GetType().Name}: {ex.Message}");
        }

    Disconnected:
        cts.Cancel();
        txTask?.Wait(1000);
        double totalS = (Stopwatch.GetTimestamp() - startTicks) * 1.0 / Stopwatch.Frequency;
        gapSamples.Sort();
        double p50Gap = Percentile(gapSamples, 0.50);
        double p99Gap = Percentile(gapSamples, 0.99);
        Console.WriteLine(
            $"[host] Disconnected {peer}: duration={totalS:F2}s rx={rxFrames} tx={Volatile.Read(ref txFrames)} " +
            $"rxGapMs(p50={p50Gap:F2}, p99={p99Gap:F2}, max={maxGapMs:F2})");
    }

    private static double Percentile(List<double> sorted, double p)
    {
        if (sorted.Count == 0) return 0;
        int idx = Math.Clamp((int)Math.Ceiling(p * sorted.Count) - 1, 0, sorted.Count - 1);
        return sorted[idx];
    }
}
