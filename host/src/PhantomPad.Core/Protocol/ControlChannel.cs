using PhantomPad.Core.Time;

namespace PhantomPad.Core.Protocol;

public readonly record struct ControlTransmit(
    MessageType Type,
    ReliablePrefix Prefix,
    ReadOnlyMemory<byte> Body);

public readonly record struct ControlMessage(
    MessageType Type,
    ushort MsgId,
    ReadOnlyMemory<byte> Body);

public enum ControlReceiveStatus
{
    Delivered = 0,
    Buffered = 1,
    Duplicate = 2,
    Dropped = 3,
}

public sealed record ControlChannelOptions
{
    public ushort InitialTxMsgId { get; init; } = 1;

    public ushort InitialRxMsgId { get; init; } = 1;

    public int MaxInFlight { get; init; } = ControlChannel.WindowSize;
}

public sealed class ControlChannel
{
    public const int WindowSize = 64;
    public const int MaxRetries = 4;
    public const int MaxReliableBodySize = ProtocolConstants.MaxPayloadSize - ProtocolConstants.ReliablePrefixSize;

    private static readonly int[] RetryDelaysMs = [50, 100, 200, 400];
    private const int FinalAckTimeoutMs = 400;

    private readonly IClock _clock;
    private readonly int _maxInFlight;
    private readonly object _gate = new();

    private readonly List<PendingSend> _pending = new();
    private ushort _txNextMsgId;

    private ushort _rxHighWaterMark;
    private ulong _rxSeenMask;
    private ushort _rxNextDeliverMsgId;
    private readonly Dictionary<ushort, ControlMessage> _reorderBuffer = new();

    public ControlChannel(IClock clock, ControlChannelOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(clock);
        options ??= new ControlChannelOptions();

        if (options.InitialTxMsgId == 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.InitialTxMsgId, "InitialTxMsgId must be 1..65535.");
        if (options.InitialRxMsgId == 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.InitialRxMsgId, "InitialRxMsgId must be 1..65535.");
        if (options.MaxInFlight <= 0 || options.MaxInFlight > WindowSize)
            throw new ArgumentOutOfRangeException(nameof(options), options.MaxInFlight, $"MaxInFlight must be 1..{WindowSize}.");

        _clock = clock;
        _maxInFlight = options.MaxInFlight;
        _txNextMsgId = options.InitialTxMsgId;
        _rxNextDeliverMsgId = options.InitialRxMsgId;
        _rxHighWaterMark = PrevMsgId(options.InitialRxMsgId);
    }

    public event Action<ControlTransmit>? Transmit;

    public event Action<ushort>? SendAck;

    public event Action<ControlMessage>? Delivered;

    public event Action<ushort>? Acked;

    public event Action<ushort, ProtocolErrorCode>? Failed;

    public int PendingSendCount
    {
        get { lock (_gate) return _pending.Count; }
    }

    public int BufferedReceiveCount
    {
        get { lock (_gate) return _reorderBuffer.Count; }
    }

    public ushort NextTxMsgId
    {
        get { lock (_gate) return _txNextMsgId; }
    }

    public ushort NextDeliverMsgId
    {
        get { lock (_gate) return _rxNextDeliverMsgId; }
    }

    public bool TrySend(MessageType type, ReadOnlySpan<byte> body, out ushort msgId)
    {
        if (!IsSupportedReliableType(type) || body.Length > MaxReliableBodySize)
        {
            msgId = 0;
            return false;
        }

        ControlTransmit initialTransmit;
        lock (_gate)
        {
            if (_pending.Count >= _maxInFlight)
            {
                msgId = 0;
                return false;
            }

            msgId = _txNextMsgId;
            _txNextMsgId = NextMsgId(_txNextMsgId);

            byte[] copy = body.Length == 0 ? [] : body.ToArray();
            long nowTicks = _clock.UtcNow.UtcTicks;
            long nextDueTicks = nowTicks + TimeSpan.FromMilliseconds(RetryDelaysMs[0]).Ticks;

            _pending.Add(new PendingSend(msgId, type, copy, attempt: 0, nextDueTicks));
            initialTransmit = new ControlTransmit(type, new ReliablePrefix(msgId, 0, 0), copy);
        }

        Transmit?.Invoke(initialTransmit);
        return true;
    }

    public void Tick()
    {
        List<ControlTransmit>? retransmits = null;
        List<ushort>? failures = null;

        lock (_gate)
        {
            if (_pending.Count == 0)
                return;

            long nowTicks = _clock.UtcNow.UtcTicks;
            for (int i = _pending.Count - 1; i >= 0; i--)
            {
                PendingSend item = _pending[i];
                if (nowTicks < item.NextDueTicks)
                    continue;

                if (item.Attempt >= MaxRetries)
                {
                    _pending.RemoveAt(i);
                    failures ??= new List<ushort>(1);
                    failures.Add(item.MsgId);
                    continue;
                }

                item.Attempt++;
                int delayMs = item.Attempt < RetryDelaysMs.Length
                    ? RetryDelaysMs[item.Attempt]
                    : FinalAckTimeoutMs;
                item.NextDueTicks = nowTicks + TimeSpan.FromMilliseconds(delayMs).Ticks;

                retransmits ??= new List<ControlTransmit>(1);
                retransmits.Add(new ControlTransmit(item.Type, new ReliablePrefix(item.MsgId, item.Attempt, 0), item.Body));
            }
        }

        if (retransmits is not null)
        {
            for (int i = retransmits.Count - 1; i >= 0; i--)
                Transmit?.Invoke(retransmits[i]);
        }

        if (failures is not null)
        {
            for (int i = failures.Count - 1; i >= 0; i--)
                Failed?.Invoke(failures[i], ProtocolErrorCode.Timeout);
        }
    }

    public bool ReceiveAck(ushort ackMsgId)
    {
        if (ackMsgId == 0)
            return false;

        bool found = false;
        lock (_gate)
        {
            for (int i = 0; i < _pending.Count; i++)
            {
                if (_pending[i].MsgId == ackMsgId)
                {
                    _pending.RemoveAt(i);
                    found = true;
                    break;
                }
            }
        }

        if (found)
            Acked?.Invoke(ackMsgId);

        return found;
    }

    public ControlReceiveStatus ReceivePayload(in FrameHeader header, ReadOnlySpan<byte> payload)
    {
        if (!FrameReader.TryUnwrapReliable(in header, payload, out bool hasReliable, out ReliablePrefix reliable, out ReadOnlySpan<byte> body, out _))
            return ControlReceiveStatus.Dropped;

        if (!hasReliable)
            return ControlReceiveStatus.Dropped;

        return Receive(header.Type, in reliable, body);
    }

    public ControlReceiveStatus Receive(MessageType type, in ReliablePrefix prefix, ReadOnlySpan<byte> body)
    {
        if (prefix.MsgId == 0 ||
            prefix.Reserved != 0 ||
            !IsSupportedReliableType(type) ||
            body.Length > MaxReliableBodySize)
        {
            return ControlReceiveStatus.Dropped;
        }

        ControlReceiveStatus status;
        List<ControlMessage>? toDeliver = null;
        bool sendAck = false;

        lock (_gate)
        {
            int diffHwm = RingDiff(prefix.MsgId, _rxHighWaterMark);
            if (diffHwm <= -WindowSize)
                return ControlReceiveStatus.Dropped;

            if (diffHwm <= 0)
            {
                int bit = -diffHwm;
                ulong mask = 1UL << bit;
                if ((_rxSeenMask & mask) != 0)
                {
                    status = ControlReceiveStatus.Duplicate;
                    sendAck = true;
                }
                else
                {
                    _rxSeenMask |= mask;
                    sendAck = true;
                    status = AcceptInOrderOrBufferLocked(prefix.MsgId, type, body, out toDeliver);
                }
            }
            else
            {
                int diffDeliver = RingDiff(prefix.MsgId, _rxNextDeliverMsgId);
                if (diffDeliver < 0 || diffDeliver >= WindowSize)
                    return ControlReceiveStatus.Dropped;

                _rxHighWaterMark = prefix.MsgId;
                _rxSeenMask = diffHwm >= WindowSize
                    ? 1UL
                    : (_rxSeenMask << diffHwm) | 1UL;

                sendAck = true;
                status = AcceptInOrderOrBufferLocked(prefix.MsgId, type, body, out toDeliver);
            }
        }

        if (sendAck)
            SendAck?.Invoke(prefix.MsgId);

        if (toDeliver is not null)
        {
            for (int i = 0; i < toDeliver.Count; i++)
                Delivered?.Invoke(toDeliver[i]);
        }

        return status;
    }

    private ControlReceiveStatus AcceptInOrderOrBufferLocked(
        ushort msgId,
        MessageType type,
        ReadOnlySpan<byte> body,
        out List<ControlMessage>? toDeliver)
    {
        byte[] copy = body.Length == 0 ? [] : body.ToArray();
        var message = new ControlMessage(type, msgId, copy);

        if (msgId != _rxNextDeliverMsgId)
        {
            _reorderBuffer[msgId] = message;
            toDeliver = null;
            return ControlReceiveStatus.Buffered;
        }

        toDeliver = new List<ControlMessage>(1 + _reorderBuffer.Count) { message };
        _rxNextDeliverMsgId = NextMsgId(_rxNextDeliverMsgId);

        while (_reorderBuffer.Remove(_rxNextDeliverMsgId, out ControlMessage next))
        {
            toDeliver.Add(next);
            _rxNextDeliverMsgId = NextMsgId(_rxNextDeliverMsgId);
        }

        return ControlReceiveStatus.Delivered;
    }

    private static bool IsSupportedReliableType(MessageType type) => type switch
    {
        MessageType.Bye or MessageType.PairReq or MessageType.PairResp or MessageType.Config or MessageType.Layout => true,
        _ => false,
    };

    internal static int RingDiff(ushort a, ushort b)
    {
        int diff = a - b;
        if (diff > 32767)
            diff -= 65535;
        else if (diff < -32767)
            diff += 65535;
        return diff;
    }

    internal static ushort NextMsgId(ushort id) => id == ushort.MaxValue ? (ushort)1 : (ushort)(id + 1);

    internal static ushort PrevMsgId(ushort id) => id <= 1 ? ushort.MaxValue : (ushort)(id - 1);

    private sealed class PendingSend(ushort msgId, MessageType type, byte[] body, byte attempt, long nextDueTicks)
    {
        public ushort MsgId { get; } = msgId;
        public MessageType Type { get; } = type;
        public byte[] Body { get; } = body;
        public byte Attempt { get; set; } = attempt;
        public long NextDueTicks { get; set; } = nextDueTicks;
    }
}
