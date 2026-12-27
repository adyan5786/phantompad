using System.Net;
using System.Net.Sockets;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Transport;
using Xunit;

namespace PhantomPad.Core.Tests.Transport;

public sealed class SupervisedUdpTransportTests
{
    [Fact]
    public void SingleNetworkChangeEvent_RebindsOnceAfter500MsDebounceAndRefreshesPolicy()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var policy = new InterfacePolicy();
        var created = new List<FakeTransport>();
        var logs = new List<string>();
        int policyRefreshCount = 0;

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            policy,
            refreshPolicy: p =>
            {
                policyRefreshCount++;
                p.UpdateAdapters([
                    new NetworkAdapterInfo(7 + policyRefreshCount, "id", "Wi-Fi", "Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
                ]);
            },
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            },
            log: logs.Add);

        Assert.Single(created);
        Assert.Equal(1, policyRefreshCount);
        Assert.True(policy.IsAllowed(8));

        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(499));
        Assert.Single(created);
        Assert.Equal(1, policyRefreshCount);

        clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(2, created.Count);
        Assert.Equal(2, policyRefreshCount);
        Assert.True(created[0].Disposed);
        Assert.False(created[1].Disposed);
        Assert.True(policy.IsAllowed(9));
        Assert.False(policy.IsAllowed(8));

        string logLine = Assert.Single(logs);
        Assert.Contains("network change", logLine, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public void BurstOfNetworkChangeEvents_RebindsOnceAfterLastEvent()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var created = new List<FakeTransport>();

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            });

        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(200));
        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(200));
        changeSource.Raise();

        clock.Advance(TimeSpan.FromMilliseconds(499));
        Assert.Single(created);

        clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(2, created.Count);
        Assert.True(created[0].Disposed);
    }

    [Fact]
    public async Task PersistentSocketErrorAndRepeatedBindFailures_BackOffWithExpectedSchedule()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var created = new List<FakeTransport>();
        var logs = new List<string>();
        int remainingFailures = 6;

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                if (created.Count > 0 && remainingFailures > 0)
                {
                    remainingFailures--;
                    throw new SocketException((int)SocketError.NetworkDown);
                }

                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            },
            log: logs.Add);

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        Task runTask = supervisor.RunAsync((_, _, _) => { }, cts.Token);

        await created[0].RunStarted.WaitAsync(cts.Token);
        created[0].FailWith(SocketError.NetworkDown);

        // Wait until HandlePersistentSocketError schedules the first backoff timer (250 ms).
        await SpinWaitUntilAsync(() => clock.PendingCount == 1, cts.Token);

        TimeSpan[] expectedDelays =
        [
            TimeSpan.FromMilliseconds(250),
            TimeSpan.FromMilliseconds(500),
            TimeSpan.FromSeconds(1),
            TimeSpan.FromSeconds(2),
            TimeSpan.FromSeconds(5),
            TimeSpan.FromSeconds(5),
            TimeSpan.FromSeconds(5),
        ];

        for (int i = 0; i < expectedDelays.Length; i++)
        {
            Assert.Single(created);
            clock.Advance(expectedDelays[i] - TimeSpan.FromMilliseconds(1));
            Assert.Single(created);

            clock.Advance(TimeSpan.FromMilliseconds(1));
            if (i < expectedDelays.Length - 1)
                Assert.Equal(1, clock.PendingCount);
        }

        Assert.Equal(2, created.Count);
        Assert.Equal(0, clock.PendingCount);
        await created[1].RunStarted.WaitAsync(cts.Token);
        Assert.Contains(logs, l => l.Contains("NetworkDown", StringComparison.Ordinal));

        cts.Cancel();
        await runTask;
    }

    [Fact]
    public async Task ReceivingAndSending_ContinueOnNewSocketAfterRebind()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var created = new List<FakeTransport>();
        var receivedFrames = new List<byte[]>();
        var secondReceived = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            });

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        Task runTask = supervisor.RunAsync((frame, _, _) =>
        {
            receivedFrames.Add(frame.ToArray());
            if (receivedFrames.Count == 2)
                secondReceived.TrySetResult();
        }, cts.Token);

        await created[0].RunStarted.WaitAsync(cts.Token);
        var remote = new IPEndPoint(IPAddress.Loopback, 50000);
        created[0].Deliver([1, 2, 3], remote, 4);
        Assert.Equal(3, supervisor.Send([9, 8, 7], remote));
        Assert.Single(created[0].SentFrames);

        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(500));

        Assert.Equal(2, created.Count);
        await created[1].RunStarted.WaitAsync(cts.Token);

        created[1].Deliver([4, 5, 6, 7], remote, 5);
        await secondReceived.Task.WaitAsync(cts.Token);

        Assert.Equal(4, supervisor.Send([1, 1, 1, 1], remote));
        Assert.Single(created[1].SentFrames);
        Assert.Equal(2, receivedFrames.Count);
        Assert.Equal(new byte[] { 1, 2, 3 }, receivedFrames[0]);
        Assert.Equal(new byte[] { 4, 5, 6, 7 }, receivedFrames[1]);

        cts.Cancel();
        await runTask;
    }

    [Fact]
    public async Task Dispose_CancelsPendingDebounceAndBackoffTimers()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var created = new List<FakeTransport>();

        var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            });

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        Task runTask = supervisor.RunAsync((_, _, _) => { }, cts.Token);

        await created[0].RunStarted.WaitAsync(cts.Token);
        created[0].FailWith(SocketError.NetworkReset);
        await SpinWaitUntilAsync(() => clock.PendingCount == 1, cts.Token);

        changeSource.Raise();
        Assert.Equal(2, clock.PendingCount);

        supervisor.Dispose();
        Assert.Equal(0, clock.PendingCount);
        Assert.False(changeSource.HasSubscribers);

        clock.Advance(TimeSpan.FromSeconds(10));
        Assert.Single(created);

        await runTask;
    }

    [Fact]
    public void UnchangedInterfaceAndSubnet_SkipsRebind()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var policy = new InterfacePolicy();
        var created = new List<FakeTransport>();
        var logs = new List<string>();
        int refreshCount = 0;

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            policy,
            refreshPolicy: p =>
            {
                refreshCount++;
                p.UpdateAdapters([
                    new NetworkAdapterInfo(8, "id", "Wi-Fi", "Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true, "255.255.255.0"),
                ]);
            },
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            },
            log: logs.Add);

        Assert.Single(created);
        Assert.Equal(1, refreshCount);

        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(500));

        Assert.Equal(2, refreshCount);
        Assert.Single(created);
        Assert.False(created[0].Disposed);
        Assert.Empty(logs);
    }

    [Fact]
    public void RealUdpTransportRebind_ClosesOldSocketBeforeRebindingSamePort()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var policy = new InterfacePolicy();
        int refreshCount = 0;
        var logs = new List<string>();
        int boundPort;

        using (var probe = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0)))
        {
            boundPort = ((IPEndPoint)probe.LocalEndPoint).Port;
        }

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Loopback, boundPort),
            policy,
            refreshPolicy: p =>
            {
                refreshCount++;
                p.UpdateAdapters([
                    new NetworkAdapterInfo(7 + refreshCount, "id", "Wi-Fi", "Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true, "255.255.255.0"),
                ]);
            },
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: static (ep, pol) => new UdpTransport(ep, pol),
            log: logs.Add);

        Assert.Equal(boundPort, ((IPEndPoint)supervisor.LocalEndPoint).Port);

        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(500));

        Assert.Equal(boundPort, ((IPEndPoint)supervisor.LocalEndPoint).Port);
        Assert.Equal(0, clock.PendingCount);
        string logLine = Assert.Single(logs);
        Assert.Contains("rebound", logLine, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public async Task OverlappingDebounceAndBackoff_SerializeFactoryCallsAndDisposeOldTransport()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var created = new List<FakeTransport>();
        int activeFactoryCalls = 0;
        int maxConcurrentFactoryCalls = 0;
        var secondFactoryEntered = new ManualResetEventSlim(false);
        var allowSecondFactoryExit = new ManualResetEventSlim(false);
        int factoryCallCount = 0;

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                int call = Interlocked.Increment(ref factoryCallCount);
                int concurrent = Interlocked.Increment(ref activeFactoryCalls);
                while (true)
                {
                    int observed = Volatile.Read(ref maxConcurrentFactoryCalls);
                    if (concurrent <= observed || Interlocked.CompareExchange(ref maxConcurrentFactoryCalls, concurrent, observed) == observed)
                        break;
                }

                try
                {
                    if (call == 2)
                    {
                        secondFactoryEntered.Set();
                        allowSecondFactoryExit.Wait(TimeSpan.FromSeconds(5));
                    }

                    var t = new FakeTransport(ep);
                    lock (created)
                        created.Add(t);
                    return t;
                }
                finally
                {
                    Interlocked.Decrement(ref activeFactoryCalls);
                }
            });

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        Task runTask = supervisor.RunAsync((_, _, _) => { }, cts.Token);
        await created[0].RunStarted.WaitAsync(cts.Token);

        // Trigger backoff timer first.
        created[0].FailWith(SocketError.NetworkDown);
        await SpinWaitUntilAsync(() => clock.PendingCount == 1, cts.Token);

        // Start a debounce rebind on a background thread and block inside _transportFactory.
        changeSource.Raise();
        Task advanceDebounce = Task.Run(() => clock.Advance(TimeSpan.FromMilliseconds(500)));
        Assert.True(secondFactoryEntered.Wait(TimeSpan.FromSeconds(5)));

        // Concurrently fire another network change while the first rebind is in _transportFactory.
        changeSource.Raise();
        Task advanceOverlap = Task.Run(() => clock.Advance(TimeSpan.FromMilliseconds(500)));

        // Give overlap task a moment to attempt entering _rebindGate.
        await Task.Delay(30, cts.Token);
        Assert.Equal(1, Volatile.Read(ref maxConcurrentFactoryCalls));

        allowSecondFactoryExit.Set();
        await Task.WhenAll(advanceDebounce, advanceOverlap);

        Assert.Equal(1, Volatile.Read(ref maxConcurrentFactoryCalls));
        Assert.True(created.Count >= 2);
        for (int i = 0; i < created.Count - 1; i++)
            Assert.True(created[i].Disposed);
        Assert.False(created[^1].Disposed);

        cts.Cancel();
        await runTask;
    }

    [Fact]
    public async Task RefreshPolicyThrows_LogsErrorWithoutCrashingOrBlockingDispose()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var policy = new InterfacePolicy();
        var logs = new List<string>();
        var created = new List<FakeTransport>();
        int refreshCount = 0;

        var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            policy,
            refreshPolicy: p =>
            {
                refreshCount++;
                if (refreshCount == 2)
                    throw new InvalidOperationException("boom");
                p.UpdateAdapters([
                    new NetworkAdapterInfo(8, "id", "Wi-Fi", "Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true, "255.255.255.0"),
                ]);
            },
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            },
            log: logs.Add);

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        Task runTask = supervisor.RunAsync((_, _, _) => { }, cts.Token);
        await created[0].RunStarted.WaitAsync(cts.Token);

        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(500));

        Assert.Equal(2, refreshCount);
        Assert.Contains(logs, l => l.Contains("boom", StringComparison.Ordinal));

        supervisor.Dispose();
        await runTask;
    }

    [Fact]
    public void BoundSignature_DetectsExternalPolicyRefreshAndCategoryChange()
    {
        var clock = new FakeClock();
        var changeSource = new FakeNetworkChangeSource();
        var policy = new InterfacePolicy();
        var created = new List<FakeTransport>();
        var currentCategory = NetworkCategory.Private;
        var currentIfIndex = 8;

        using var supervisor = new SupervisedUdpTransport(
            new IPEndPoint(IPAddress.Any, 45821),
            policy,
            refreshPolicy: p =>
            {
                p.UpdateAdapters([
                    new NetworkAdapterInfo(currentIfIndex, "id", "Wi-Fi", "Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, currentCategory, true, "255.255.255.0"),
                ]);
            },
            networkChangeSource: changeSource,
            clock: clock,
            transportFactory: (ep, _) =>
            {
                var t = new FakeTransport(ep);
                created.Add(t);
                return t;
            });

        Assert.Single(created);

        // External caller refreshes the shared policy before debounce runs.
        currentIfIndex = 9;
        policy.UpdateAdapters([
            new NetworkAdapterInfo(currentIfIndex, "id", "Wi-Fi", "Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, currentCategory, true, "255.255.255.0"),
        ]);

        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(500));
        Assert.Equal(2, created.Count);

        // Same IP/mask/ifIndex, but adapter category changed Private -> Public.
        currentCategory = NetworkCategory.Public;
        changeSource.Raise();
        clock.Advance(TimeSpan.FromMilliseconds(500));
        Assert.Equal(3, created.Count);
    }

    private static async Task SpinWaitUntilAsync(Func<bool> condition, CancellationToken ct)
    {
        while (!condition())
        {
            ct.ThrowIfCancellationRequested();
            await Task.Delay(1, ct);
        }
    }

    private sealed class FakeNetworkChangeSource : INetworkChangeSource
    {
        public event EventHandler? NetworkChanged;

        public bool HasSubscribers => NetworkChanged is not null;

        public void Raise() => NetworkChanged?.Invoke(this, EventArgs.Empty);

        public void Dispose()
        {
        }
    }

    private sealed class FakeTransport(IPEndPoint bindEndPoint) : ITransport
    {
        private readonly TaskCompletionSource _runStarted = new(TaskCreationOptions.RunContinuationsAsynchronously);
        private readonly TaskCompletionSource _failedOrCompleted = new(TaskCreationOptions.RunContinuationsAsynchronously);
        private DatagramReceiveHandler? _onReceive;

        public EndPoint LocalEndPoint { get; } = bindEndPoint;
        public Task RunStarted => _runStarted.Task;
        public List<byte[]> SentFrames { get; } = [];
        public bool Disposed { get; private set; }

        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            if (Disposed)
                return 0;

            SentFrames.Add(frame.ToArray());
            return frame.Length;
        }

        public async Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default)
        {
            _onReceive = onReceive;
            _runStarted.TrySetResult();

            using CancellationTokenRegistration reg = cancellationToken.Register(
                static s => ((TaskCompletionSource)s!).TrySetCanceled(),
                _failedOrCompleted);

            await _failedOrCompleted.Task.ConfigureAwait(false);
        }

        public void Deliver(byte[] frame, EndPoint remote, int ifIndex) =>
            _onReceive?.Invoke(frame, remote, ifIndex);

        public void FailWith(SocketError error) =>
            _failedOrCompleted.TrySetException(new SocketException((int)error));

        public void Dispose()
        {
            Disposed = true;
            _failedOrCompleted.TrySetResult();
        }
    }
}
