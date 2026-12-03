namespace PhantomPad.Core.Stats;

public readonly record struct LinkStatsSnapshot(
    double LatestRttMs,
    double SmoothedRttMs,
    double JitterMs,
    double LossPct,
    ulong WindowReceived,
    ulong WindowLost,
    uint RxOutOfOrder,
    byte HostLoadPct,
    byte HostQueueDepth,
    ulong AckCounter,
    long SampleCount);

public sealed class RttSmoother
{
    private readonly double _alpha;
    private bool _hasSample;
    private double _latestMs;
    private double _smoothedMs;

    public RttSmoother(double alpha = 0.125)
    {
        if (alpha is <= 0.0 or > 1.0 || double.IsNaN(alpha))
            throw new ArgumentOutOfRangeException(nameof(alpha), alpha, "Alpha must be in (0, 1].");

        _alpha = alpha;
    }

    public bool HasSample => _hasSample;

    public double LatestMs => _latestMs;

    public double SmoothedMs => _smoothedMs;

    public double Update(double sampleMs)
    {
        if (double.IsNaN(sampleMs) || double.IsInfinity(sampleMs) || sampleMs < 0.0)
            return _smoothedMs;

        _latestMs = sampleMs;
        if (!_hasSample)
        {
            _smoothedMs = sampleMs;
            _hasSample = true;
        }
        else
        {
            _smoothedMs += (sampleMs - _smoothedMs) * _alpha;
        }

        return _smoothedMs;
    }

    public void Reset()
    {
        _hasSample = false;
        _latestMs = 0.0;
        _smoothedMs = 0.0;
    }
}

public sealed class JitterCalculator
{
    private readonly double _gain;
    private bool _hasSample;
    private double _prevSampleMs;
    private double _jitterMs;

    public JitterCalculator(double gain = 1.0 / 16.0)
    {
        if (gain is <= 0.0 or > 1.0 || double.IsNaN(gain))
            throw new ArgumentOutOfRangeException(nameof(gain), gain, "Gain must be in (0, 1].");

        _gain = gain;
    }

    public bool HasSample => _hasSample;

    public double JitterMs => _jitterMs;

    public double Update(double sampleMs)
    {
        if (double.IsNaN(sampleMs) || double.IsInfinity(sampleMs) || sampleMs < 0.0)
            return _jitterMs;

        if (!_hasSample)
        {
            _prevSampleMs = sampleMs;
            _jitterMs = 0.0;
            _hasSample = true;
        }
        else
        {
            double diff = Math.Abs(sampleMs - _prevSampleMs);
            _jitterMs += (diff - _jitterMs) * _gain;
            _prevSampleMs = sampleMs;
        }

        return _jitterMs;
    }

    public void Reset()
    {
        _hasSample = false;
        _prevSampleMs = 0.0;
        _jitterMs = 0.0;
    }
}

public sealed class LossWindowCalculator
{
    private readonly ulong[] _receivedRing;
    private readonly ulong[] _lostRing;
    private int _head;
    private int _count;
    private ulong _windowReceived;
    private ulong _windowLost;
    private bool _hasBaseline;
    private ulong _lastCumulativeReceived;
    private ulong _lastCumulativeLost;

    public LossWindowCalculator(int windowSize = 100)
    {
        if (windowSize <= 0)
            throw new ArgumentOutOfRangeException(nameof(windowSize), windowSize, "WindowSize must be positive.");

        _receivedRing = new ulong[windowSize];
        _lostRing = new ulong[windowSize];
    }

    public int WindowSize => _receivedRing.Length;

    public ulong WindowReceived => _windowReceived;

    public ulong WindowLost => _windowLost;

    public double LossPct
    {
        get
        {
            ulong total = _windowReceived + _windowLost;
            if (total == 0)
                return 0.0;

            return Math.Clamp((_windowLost * 100.0) / total, 0.0, 100.0);
        }
    }

    public double UpdateCumulative(ulong cumulativeReceived, ulong cumulativeLost)
    {
        if (_hasBaseline && (cumulativeReceived < _lastCumulativeReceived || cumulativeLost < _lastCumulativeLost))
            Reset();

        ulong deltaReceived = _hasBaseline ? cumulativeReceived - _lastCumulativeReceived : cumulativeReceived;
        ulong deltaLost = _hasBaseline ? cumulativeLost - _lastCumulativeLost : cumulativeLost;
        _hasBaseline = true;
        _lastCumulativeReceived = cumulativeReceived;
        _lastCumulativeLost = cumulativeLost;

        return UpdateDelta(deltaReceived, deltaLost);
    }

    public double UpdateDelta(ulong deltaReceived, ulong deltaLost)
    {
        if (deltaReceived == 0 && deltaLost == 0)
            return LossPct;

        if (_count == _receivedRing.Length)
        {
            _windowReceived -= _receivedRing[_head];
            _windowLost -= _lostRing[_head];
        }
        else
        {
            _count++;
        }

        _receivedRing[_head] = deltaReceived;
        _lostRing[_head] = deltaLost;
        _windowReceived += deltaReceived;
        _windowLost += deltaLost;

        _head++;
        if (_head == _receivedRing.Length)
            _head = 0;

        return LossPct;
    }

    public void Reset()
    {
        Array.Clear(_receivedRing);
        Array.Clear(_lostRing);
        _head = 0;
        _count = 0;
        _windowReceived = 0;
        _windowLost = 0;
        _hasBaseline = false;
        _lastCumulativeReceived = 0;
        _lastCumulativeLost = 0;
    }
}

public sealed class LinkStatsCalculator
{
    private readonly RttSmoother _rtt;
    private readonly JitterCalculator _jitter;
    private readonly LossWindowCalculator _loss;

    private uint _rxOutOfOrder;
    private byte _hostLoadPct = 255;
    private byte _hostQueueDepth;
    private ulong _ackCounter;
    private long _sampleCount;

    public LinkStatsCalculator(
        int lossWindowSize = 100,
        double rttAlpha = 0.125,
        double jitterGain = 1.0 / 16.0)
    {
        _rtt = new RttSmoother(rttAlpha);
        _jitter = new JitterCalculator(jitterGain);
        _loss = new LossWindowCalculator(lossWindowSize);
    }

    public LinkStatsSnapshot RecordAck(
        long rttUs,
        uint rxReceived,
        uint rxLost,
        uint rxOutOfOrder,
        byte hostLoadPct,
        byte hostQueueDepth,
        ulong ackCounter)
    {
        if (rttUs >= 0)
        {
            double rttMs = rttUs / 1000.0;
            _rtt.Update(rttMs);
            _jitter.Update(rttMs);
        }

        _loss.UpdateCumulative(rxReceived, rxLost);
        _rxOutOfOrder = rxOutOfOrder;
        _hostLoadPct = hostLoadPct;
        _hostQueueDepth = hostQueueDepth;
        _ackCounter = ackCounter;
        _sampleCount++;

        return Snapshot();
    }

    public LinkStatsSnapshot Snapshot() => new(
        LatestRttMs: _rtt.LatestMs,
        SmoothedRttMs: _rtt.SmoothedMs,
        JitterMs: _jitter.JitterMs,
        LossPct: _loss.LossPct,
        WindowReceived: _loss.WindowReceived,
        WindowLost: _loss.WindowLost,
        RxOutOfOrder: _rxOutOfOrder,
        HostLoadPct: _hostLoadPct,
        HostQueueDepth: _hostQueueDepth,
        AckCounter: _ackCounter,
        SampleCount: _sampleCount);

    public void Reset()
    {
        _rtt.Reset();
        _jitter.Reset();
        _loss.Reset();
        _rxOutOfOrder = 0;
        _hostLoadPct = 255;
        _hostQueueDepth = 0;
        _ackCounter = 0;
        _sampleCount = 0;
    }
}
