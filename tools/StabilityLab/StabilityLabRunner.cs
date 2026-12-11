using System.Globalization;
using System.Net;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using PhantomPad.Tools.FakePhone;
using PhantomPad.Tools.FaultProxy;
using StatsSummary;
using Torann;

namespace PhantomPad.Tools.StabilityLab;

public sealed class StabilityLabRunner
{
    private readonly IClock _clock;

    public StabilityLabRunner(IClock? clock = null)
    {
        _clock = clock ?? SystemClock.Instance;
    }

    public async Task<IReadOnlyList<LabRunResult>> RunMatrixAsync(CancellationToken cancellationToken = default)
    {
        await RunSingleScenarioAsync(
            new LabScenarioSpec("warmup", "Warmup", LabFaultKind.SteadyFault, SteadyRunMs: 300),
            cancellationToken).ConfigureAwait(false);

        var results = new List<LabRunResult>(LabMatrix.FixedScenarios.Count);
        foreach (LabScenarioSpec spec in LabMatrix.FixedScenarios)
        {
            cancellationToken.ThrowIfCancellationRequested();
            LabRunResult result = await RunSingleScenarioAsync(spec, cancellationToken).ConfigureAwait(false);
            results.Add(result);
        }

        return results;
    }

    public async Task<(bool Passed, SoakAnomalyCounters Counters, string FailureReason)> RunSoakAsync(
        int durationSeconds,
        CancellationToken cancellationToken = default)
    {
        await RunSingleScenarioAsync(
            new LabScenarioSpec("warmup", "Warmup", LabFaultKind.SteadyFault, SteadyRunMs: 300),
            cancellationToken).ConfigureAwait(false);

        long memBefore = GC.GetTotalMemory(true);
        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        var store = new LabTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey), "SoakPhone", phoneKp.PublicKey, _clock.UtcNow, _clock.UtcNow));

        using var pad = new LabVirtualPad(_clock);
        using var hostTransport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var host = new SecureLinkHost(hostTransport, store, pad, _clock, new SecureLinkHostOptions { HostName = "SoakHost" });
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        Task hostTask = hostTransport.RunAsync(host.OnDatagramReceived, cts.Token);

        await using var phone = new SecureFakePhoneClient(phoneKp, hostId.PublicKey, (IPEndPoint)hostTransport.LocalEndPoint, _clock);

        long stuckButtons = 0;
        long unexpectedDisconnects = 0;
        long unhandledExceptions = 0;

        try
        {
            await phone.ConnectAsync(cts.Token).ConfigureAwait(false);
            long endTicks = _clock.UtcNow.UtcTicks + TimeSpan.FromSeconds(durationSeconds).Ticks;
            FakePhoneScenario[] cycle = [FakePhoneScenario.Mash, FakePhoneScenario.Sweep, FakePhoneScenario.HoldA, FakePhoneScenario.Idle];
            int idx = 0;

            while (_clock.UtcNow.UtcTicks < endTicks && !cts.IsCancellationRequested)
            {
                FakePhoneScenario mode = cycle[idx % cycle.Length];
                idx++;
                phone.SetInputMode(mode, mode == FakePhoneScenario.Idle ? 30 : 125);
                await Task.Delay(1000, cts.Token).ConfigureAwait(false);

                if (mode == FakePhoneScenario.Idle)
                {
                    await Task.Delay(80, cts.Token).ConfigureAwait(false);
                    if (pad.CurrentState != PadState.Neutral)
                        stuckButtons++;
                }

                if (!phone.IsEstablished || host.SessionState != SessionState.Active)
                    unexpectedDisconnects++;
            }

            await phone.SendByeAndStopAsync(ByeReason.User, cts.Token).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { }
        catch (Exception) { unhandledExceptions++; }
        finally
        {
            cts.Cancel();
            try { await hostTask.ConfigureAwait(false); } catch { }
        }

        long memAfter = GC.GetTotalMemory(true);
        var counters = new SoakAnomalyCounters(
            stuckButtons,
            unhandledExceptions + phone.ExceptionCount,
            pad.ErrorCount,
            unexpectedDisconnects,
            Math.Max(0, memAfter - memBefore));

        bool passed = LabAssertions.EvaluateSoak(counters, out string reason);
        return (passed, counters, reason);
    }

    private async Task<LabRunResult> RunSingleScenarioAsync(LabScenarioSpec spec, CancellationToken cancellationToken)
    {
        long memBefore = GC.GetTotalMemory(true);
        long runStartTicks = _clock.UtcNow.UtcTicks;
        string dateUtc = _clock.UtcNow.UtcDateTime.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);

        int exceptions = 0;
        bool stuckButtons = false;
        bool neutralized = false;
        double watchdogLatencyMs = 0;
        double reconnectTimeMs = 0;
        double p50 = 0, p95 = 0, p99 = 0, lossPct = 0, longestGapMs = 0;

        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        var store = new LabTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey), "LabPhone", phoneKp.PublicKey, _clock.UtcNow, _clock.UtcNow));

        using var pad = new LabVirtualPad(_clock);
        var hostTransport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        var host = new SecureLinkHost(hostTransport, store, pad, _clock, new SecureLinkHostOptions { HostName = "LabHost" });
        using var hostCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        Task hostTask = hostTransport.RunAsync(host.OnDatagramReceived, hostCts.Token);

        var proxyA = new UdpFaultProxy(new FaultProxyOptions
        {
            ListenEndPoint = new IPEndPoint(IPAddress.Loopback, 0),
            TargetEndPoint = (IPEndPoint)hostTransport.LocalEndPoint,
            Seed = 42,
            LossPercent = spec.LossPercent,
            JitterMs = spec.JitterMs,
            ReorderPercent = spec.ReorderPercent,
            DuplicatePercent = spec.DuplicatePercent,
        });
        UdpFaultProxy? proxyB = spec.Kind == LabFaultKind.NetworkSwitch
            ? new UdpFaultProxy(new FaultProxyOptions
            {
                ListenEndPoint = new IPEndPoint(IPAddress.Loopback, 0),
                TargetEndPoint = (IPEndPoint)hostTransport.LocalEndPoint,
                Seed = 43,
            })
            : null;

        using var proxyCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        Task proxyATask = proxyA.RunAsync(proxyCts.Token);
        Task proxyBTask = proxyB?.RunAsync(proxyCts.Token) ?? Task.CompletedTask;

        await using var phone = new SecureFakePhoneClient(phoneKp, hostId.PublicKey, proxyA.ListenEndPoint, _clock);

        try
        {
            await phone.ConnectAsync(cancellationToken).ConfigureAwait(false);

            phone.SetInputMode(FakePhoneScenario.Mash, 125);
            await Task.Delay(250, cancellationToken).ConfigureAwait(false);
            phone.SetInputMode(FakePhoneScenario.Sweep, 125);
            await Task.Delay(250, cancellationToken).ConfigureAwait(false);
            phone.SetInputMode(FakePhoneScenario.Idle, 30);
            await Task.Delay(200, cancellationToken).ConfigureAwait(false);
            if (pad.CurrentState != PadState.Neutral)
                stuckButtons = true;

            phone.SetInputMode(FakePhoneScenario.HoldA, 125);
            if (!await WaitUntilAsync(() => pad.CurrentState.Buttons == PadButtons.A, 2000, cancellationToken).ConfigureAwait(false))
                stuckButtons = true;

            pad.ResetStats();

            switch (spec.Kind)
            {
                case LabFaultKind.SteadyFault:
                {
                    await Task.Delay(spec.SteadyRunMs, cancellationToken).ConfigureAwait(false);
                    HostStatsSample sample = host.TakeStatsSample();
                    lossPct = sample.LossPct;
                    longestGapMs = Math.Max(sample.LongestGapMs, pad.MaxGapMs);
                    ComputeRtts(phone.SnapshotRtts(), out p50, out p95, out p99);

                    proxyA.TriggerBlackout(TimeSpan.FromMilliseconds(350));
                    neutralized = await WaitUntilAsync(
                        () => host.SessionState == SessionState.LinkLost && pad.CurrentState == PadState.Neutral,
                        1000, cancellationToken).ConfigureAwait(false);
                    if (neutralized)
                        watchdogLatencyMs = Math.Max(0, (pad.LastNeutralTransitionTicks - pad.LastNonNeutralTicks) / (double)TimeSpan.TicksPerMillisecond);

                    long recoverStart = _clock.UtcNow.UtcTicks;
                    bool recovered = await WaitUntilAsync(
                        () => host.SessionState == SessionState.Active && pad.CurrentState.Buttons == PadButtons.A,
                        3000, cancellationToken).ConfigureAwait(false);
                    reconnectTimeMs = recovered ? (_clock.UtcNow.UtcTicks - recoverStart) / (double)TimeSpan.TicksPerMillisecond : 99999;
                    break;
                }

                case LabFaultKind.Blackout:
                {
                    proxyA.TriggerBlackout(TimeSpan.FromMilliseconds(spec.BlackoutMs));
                    neutralized = await WaitUntilAsync(
                        () => host.SessionState == SessionState.LinkLost && pad.CurrentState == PadState.Neutral,
                        1000, cancellationToken).ConfigureAwait(false);
                    if (neutralized)
                        watchdogLatencyMs = Math.Max(0, (pad.LastNeutralTransitionTicks - pad.LastNonNeutralTicks) / (double)TimeSpan.TicksPerMillisecond);

                    await Task.Delay(Math.Max(0, spec.BlackoutMs - 200), cancellationToken).ConfigureAwait(false);
                    long recoverStart = _clock.UtcNow.UtcTicks;
                    bool recovered = await WaitUntilAsync(
                        () => host.SessionState == SessionState.Active && pad.CurrentState.Buttons == PadButtons.A,
                        (int)spec.ReconnectBudgetMs + 1500, cancellationToken).ConfigureAwait(false);
                    reconnectTimeMs = recovered ? (_clock.UtcNow.UtcTicks - recoverStart) / (double)TimeSpan.TicksPerMillisecond : 99999;
                    HostStatsSample sample = host.TakeStatsSample();
                    lossPct = sample.LossPct;
                    longestGapMs = Math.Max(sample.LongestGapMs, pad.MaxGapMs);
                    ComputeRtts(phone.SnapshotRtts(), out p50, out p95, out p99);
                    break;
                }

                case LabFaultKind.HostRestart:
                {
                    var hostEp = (IPEndPoint)hostTransport.LocalEndPoint;
                    hostCts.Cancel();
                    host.Dispose();
                    hostTransport.Dispose();
                    try { await hostTask.ConfigureAwait(false); } catch { }

                    neutralized = pad.CurrentState == PadState.Neutral;
                    if (neutralized)
                        watchdogLatencyMs = Math.Max(0, (pad.LastNeutralTransitionTicks - pad.LastNonNeutralTicks) / (double)TimeSpan.TicksPerMillisecond);

                    await Task.Delay(200, cancellationToken).ConfigureAwait(false);
                    hostTransport = new UdpTransport(hostEp);
                    host = new SecureLinkHost(hostTransport, store, pad, _clock, new SecureLinkHostOptions { HostName = "LabHost" });
                    using var restartCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
                    Task restartedTask = hostTransport.RunAsync(host.OnDatagramReceived, restartCts.Token);

                    long recoverStart = _clock.UtcNow.UtcTicks;
                    bool recovered = await WaitUntilAsync(
                        () => host.SessionState == SessionState.Active && pad.CurrentState.Buttons == PadButtons.A,
                        (int)spec.ReconnectBudgetMs + 1500, cancellationToken).ConfigureAwait(false);
                    reconnectTimeMs = recovered ? (_clock.UtcNow.UtcTicks - recoverStart) / (double)TimeSpan.TicksPerMillisecond : 99999;
                    HostStatsSample sample = host.TakeStatsSample();
                    lossPct = sample.LossPct;
                    longestGapMs = Math.Max(sample.LongestGapMs, pad.MaxGapMs);
                    ComputeRtts(phone.SnapshotRtts(), out p50, out p95, out p99);

                    await phone.SendByeAndStopAsync(ByeReason.User, cancellationToken).ConfigureAwait(false);
                    restartCts.Cancel();
                    try { await restartedTask.ConfigureAwait(false); } catch { }
                    break;
                }

                case LabFaultKind.NetworkSwitch:
                {
                    proxyA.TriggerBlackout(TimeSpan.FromSeconds(30));
                    neutralized = await WaitUntilAsync(
                        () => host.SessionState == SessionState.LinkLost && pad.CurrentState == PadState.Neutral,
                        1000, cancellationToken).ConfigureAwait(false);
                    if (neutralized)
                        watchdogLatencyMs = Math.Max(0, (pad.LastNeutralTransitionTicks - pad.LastNonNeutralTicks) / (double)TimeSpan.TicksPerMillisecond);

                    long recoverStart = _clock.UtcNow.UtcTicks;
                    await phone.SwitchEndPointAsync(proxyB!.ListenEndPoint, cancellationToken).ConfigureAwait(false);
                    bool recovered = await WaitUntilAsync(
                        () => host.SessionState == SessionState.Active && pad.CurrentState.Buttons == PadButtons.A,
                        (int)spec.ReconnectBudgetMs + 1500, cancellationToken).ConfigureAwait(false);
                    reconnectTimeMs = recovered ? (_clock.UtcNow.UtcTicks - recoverStart) / (double)TimeSpan.TicksPerMillisecond : 99999;
                    HostStatsSample sample = host.TakeStatsSample();
                    lossPct = sample.LossPct;
                    longestGapMs = Math.Max(sample.LongestGapMs, pad.MaxGapMs);
                    ComputeRtts(phone.SnapshotRtts(), out p50, out p95, out p99);
                    break;
                }
            }

            if (spec.Kind != LabFaultKind.HostRestart)
            {
                phone.SetInputMode(FakePhoneScenario.Idle, 30);
                if (!await WaitUntilAsync(() => pad.CurrentState == PadState.Neutral, 1000, cancellationToken).ConfigureAwait(false))
                    stuckButtons = true;
                await phone.SendByeAndStopAsync(ByeReason.User, cancellationToken).ConfigureAwait(false);
            }
        }
        catch (Exception)
        {
            exceptions++;
        }
        finally
        {
            proxyCts.Cancel();
            proxyA.Dispose();
            proxyB?.Dispose();
            try { await Task.WhenAll(proxyATask, proxyBTask).ConfigureAwait(false); } catch { }

            hostCts.Cancel();
            host.Dispose();
            hostTransport.Dispose();
            try { await hostTask.ConfigureAwait(false); } catch { }
        }

        long memAfter = GC.GetTotalMemory(true);
        double durationSec = (_clock.UtcNow.UtcTicks - runStartTicks) / (double)TimeSpan.TicksPerSecond;

        var metrics = new LabRunMetrics(
            dateUtc,
            spec.SetupLabel,
            durationSec,
            p50,
            p95,
            p99,
            lossPct,
            longestGapMs,
            stuckButtons,
            neutralized,
            watchdogLatencyMs,
            reconnectTimeMs,
            Math.Max(0, memAfter - memBefore),
            exceptions + (int)phone.ExceptionCount + (int)pad.ErrorCount);

        return LabAssertions.Evaluate(spec, metrics);
    }

    private async Task<bool> WaitUntilAsync(Func<bool> condition, int timeoutMs, CancellationToken ct)
    {
        long deadline = _clock.UtcNow.UtcTicks + TimeSpan.FromMilliseconds(timeoutMs).Ticks;
        while (_clock.UtcNow.UtcTicks < deadline)
        {
            if (condition()) return true;
            await Task.Delay(5, ct).ConfigureAwait(false);
        }
        return condition();
    }

    private static void ComputeRtts(double[] sorted, out double p50, out double p95, out double p99)
    {
        p50 = StatsAnalyzer.Percentile(sorted, 0.50);
        p95 = StatsAnalyzer.Percentile(sorted, 0.95);
        p99 = StatsAnalyzer.Percentile(sorted, 0.99);
    }
}
