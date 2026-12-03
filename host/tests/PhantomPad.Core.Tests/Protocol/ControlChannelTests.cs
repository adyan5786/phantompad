using PhantomPad.Core.Protocol;
using PhantomPad.Core.Tests.Time;
using Xunit;

namespace PhantomPad.Core.Tests.Protocol;

public sealed class ControlChannelTests
{
    [Fact]
    public void Send_RetransmitsAt50_100_200_400Ms_ThenFailsWithTimeout_UnderFaultSimFullLoss()
    {
        var clock = new FakeClock();
        var sender = new ControlChannel(clock);
        var receiver = new ControlChannel(clock);
        var forwardSim = new FaultSim(new FaultSimOptions { Seed = 10, LossRate = 1.0 });

        var attempts = new List<(long TimeMs, ushort MsgId, byte Attempt)>();
        var failures = new List<(long TimeMs, ushort MsgId, ProtocolErrorCode Error)>();
        var delivered = new List<ControlMessage>();

        var start = clock.UtcNow;
        sender.Transmit += tx =>
        {
            long elapsedMs = (long)(clock.UtcNow - start).TotalMilliseconds;
            attempts.Add((elapsedMs, tx.Prefix.MsgId, tx.Prefix.Attempt));
            _ = forwardSim.Simulate([(checked((int)elapsedMs), tx)]);
        };
        sender.Failed += (msgId, err) =>
            failures.Add(((long)(clock.UtcNow - start).TotalMilliseconds, msgId, err));
        receiver.Delivered += msg => delivered.Add(msg);

        Assert.True(sender.TrySend(MessageType.Config, [1, 2, 3, 4], out ushort sentId));
        Assert.Equal((ushort)1, sentId);

        for (int ms = 1; ms <= 1200; ms++)
        {
            clock.Advance(TimeSpan.FromMilliseconds(1));
            sender.Tick();
        }

        Assert.Equal(
            [
                (0L, (ushort)1, (byte)0),
                (50L, (ushort)1, (byte)1),
                (150L, (ushort)1, (byte)2),
                (350L, (ushort)1, (byte)3),
                (750L, (ushort)1, (byte)4),
            ],
            attempts);
        Assert.Equal([(1150L, (ushort)1, ProtocolErrorCode.Timeout)], failures);
        Assert.Empty(delivered);
        Assert.Equal(0, sender.PendingSendCount);
    }

    [Fact]
    public void FaultSim_PacketLoss_RecoversViaRetransmitAndDeliversOnceInOrder()
    {
        RunFaultSimTransfer(
            messageCount: 24,
            initialMsgId: 1,
            forwardOptions: new FaultSimOptions
            {
                Seed = 101,
                LossRate = 0.45,
                BaseDelayMs = 4,
                JitterMs = 6,
            },
            ackOptions: new FaultSimOptions
            {
                Seed = 202,
                LossRate = 0.0,
                BaseDelayMs = 2,
            });
    }

    [Fact]
    public void FaultSim_Duplicates_DeliversEachMessageOnceAndReAcks()
    {
        int acksSent = 0;
        RunFaultSimTransfer(
            messageCount: 20,
            initialMsgId: 1,
            forwardOptions: new FaultSimOptions
            {
                Seed = 303,
                DuplicateRate = 0.9,
                DuplicateMaxDelayMs = 15,
                BaseDelayMs = 2,
                JitterMs = 4,
            },
            ackOptions: new FaultSimOptions
            {
                Seed = 404,
                DuplicateRate = 0.5,
                BaseDelayMs = 2,
            },
            onReceiverAckSent: () => acksSent++);

        Assert.True(acksSent > 20, $"Expected duplicate packets to trigger re-ACKs (>20), got {acksSent}.");
    }

    [Fact]
    public void FaultSim_Reordering_BuffersOutOfOrderAndDeliversInStrictOrder()
    {
        int bufferedCount = 0;
        RunFaultSimTransfer(
            messageCount: 30,
            initialMsgId: 1,
            forwardOptions: new FaultSimOptions
            {
                Seed = 505,
                ReorderRate = 0.85,
                ReorderMaxDelayMs = 60,
                BaseDelayMs = 5,
                JitterMs = 10,
            },
            ackOptions: new FaultSimOptions
            {
                Seed = 606,
                ReorderRate = 0.5,
                ReorderMaxDelayMs = 20,
                BaseDelayMs = 2,
            },
            burstSize: 10,
            onReceiveStatus: status =>
            {
                if (status == ControlReceiveStatus.Buffered)
                    bufferedCount++;
            });

        Assert.True(bufferedCount > 0, "Expected out-of-order packets to exercise receiver reorder buffer.");
    }

    [Fact]
    public void FaultSim_AckLoss_RetransmitsDedupesAndCompletesWithoutRedelivery()
    {
        int duplicateCount = 0;
        RunFaultSimTransfer(
            messageCount: 20,
            initialMsgId: 1,
            forwardOptions: new FaultSimOptions
            {
                Seed = 707,
                LossRate = 0.0,
                BaseDelayMs = 3,
            },
            ackOptions: new FaultSimOptions
            {
                Seed = 808,
                LossRate = 0.35,
                BaseDelayMs = 3,
                JitterMs = 5,
            },
            onReceiveStatus: status =>
            {
                if (status == ControlReceiveStatus.Duplicate)
                    duplicateCount++;
            });

        Assert.True(duplicateCount > 0, "Expected ACK loss to trigger sender retransmits and receiver duplicate detection.");
    }

    [Fact]
    public void FaultSim_MsgIdWrap_SkipsZeroAndMaintainsOrderAndDedupAcross65535()
    {
        var deliveredIds = RunFaultSimTransfer(
            messageCount: 80,
            initialMsgId: 65500,
            forwardOptions: new FaultSimOptions
            {
                Seed = 909,
                LossRate = 0.08,
                DuplicateRate = 0.4,
                ReorderRate = 0.5,
                ReorderMaxDelayMs = 30,
                BaseDelayMs = 3,
                JitterMs = 5,
            },
            ackOptions: new FaultSimOptions
            {
                Seed = 1010,
                LossRate = 0.08,
                DuplicateRate = 0.25,
                BaseDelayMs = 2,
            },
            burstSize: 8);

        Assert.DoesNotContain((ushort)0, deliveredIds);
        int wrapIndex = deliveredIds.IndexOf(ushort.MaxValue);
        Assert.True(wrapIndex >= 0 && wrapIndex + 1 < deliveredIds.Count);
        Assert.Equal((ushort)1, deliveredIds[wrapIndex + 1]);
    }

    [Fact]
    public void Receive_RejectsZeroIdReservedBitsAndStaleWindowEntries()
    {
        var clock = new FakeClock();
        var receiver = new ControlChannel(clock);
        var acked = new List<ushort>();
        var delivered = new List<ushort>();
        receiver.SendAck += id => acked.Add(id);
        receiver.Delivered += m => delivered.Add(m.MsgId);

        Assert.Equal(ControlReceiveStatus.Dropped, receiver.Receive(MessageType.Config, new ReliablePrefix(0, 0, 0), [1]));
        Assert.Equal(ControlReceiveStatus.Dropped, receiver.Receive(MessageType.Config, new ReliablePrefix(1, 0, 1), [1]));
        Assert.Equal(ControlReceiveStatus.Dropped, receiver.Receive(MessageType.State, new ReliablePrefix(1, 0, 0), [1]));
        Assert.Equal(ControlReceiveStatus.Dropped, receiver.Receive(MessageType.Config, new ReliablePrefix(1, 0, 0), new byte[ControlChannel.MaxReliableBodySize + 1]));

        for (ushort id = 1; id <= 70; id++)
            Assert.Equal(ControlReceiveStatus.Delivered, receiver.Receive(MessageType.Config, new ReliablePrefix(id, 0, 0), [(byte)id]));

        // id 7 is at diff -63 from highWaterMark 70 (inside 64-entry window -> Duplicate + re-ACK)
        int ackCountBefore = acked.Count;
        Assert.Equal(ControlReceiveStatus.Duplicate, receiver.Receive(MessageType.Config, new ReliablePrefix(7, 1, 0), [7]));
        Assert.Equal(ackCountBefore + 1, acked.Count);
        Assert.Equal((ushort)7, acked[^1]);

        // id 6 is at diff -64 from highWaterMark 70 (older than 64-entry window -> Dropped, no ACK)
        Assert.Equal(ControlReceiveStatus.Dropped, receiver.Receive(MessageType.Config, new ReliablePrefix(6, 1, 0), [6]));
        Assert.Equal(ackCountBefore + 1, acked.Count);
        Assert.Equal(70, delivered.Count);
    }

    [Fact]
    public void ReceivePayload_IntegratesWithFrameWriterAndFrameReader()
    {
        var clock = new FakeClock();
        var sender = new ControlChannel(clock);
        var receiver = new ControlChannel(clock);

        var config = new ConfigPayload(125, 30, ConfigFeatures.Rumble | ConfigFeatures.Motion);
        var deliveredConfigs = new List<ConfigPayload>();

        sender.Transmit += tx =>
        {
            Span<byte> frame = stackalloc byte[ProtocolConstants.MaxFrameSize];
            var header = new FrameHeader(ProtocolConstants.Version1, tx.Type, FrameFlags.Reliable, 0x11223344, 1);
            Assert.True(FrameWriter.TryWriteHeader(frame, header, out int hdrLen));
            Assert.True(FrameWriter.TryWriteReliablePrefix(frame[hdrLen..], tx.Prefix, out int pfxLen));
            tx.Body.Span.CopyTo(frame[(hdrLen + pfxLen)..]);
            int total = hdrLen + pfxLen + tx.Body.Length;

            Assert.True(FrameReader.TryReadHeader(frame[..total], out FrameHeader parsedHeader, out ReadOnlySpan<byte> payload, out _));
            Assert.Equal(ControlReceiveStatus.Delivered, receiver.ReceivePayload(parsedHeader, payload));
        };

        receiver.SendAck += ackId => sender.ReceiveAck(ackId);
        receiver.Delivered += msg =>
        {
            Assert.True(FrameReader.TryReadConfig(msg.Body.Span, out ConfigPayload parsed, out _));
            deliveredConfigs.Add(parsed);
        };

        Span<byte> scratch = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var dummyHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.Config, FrameFlags.Reliable, 1, 1);
        Assert.True(FrameWriter.TryWriteConfig(scratch, dummyHeader, new ReliablePrefix(1, 0, 0), config, out int written));
        ReadOnlySpan<byte> configBody = scratch.Slice(ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize, ProtocolConstants.ConfigBodySize);

        Assert.True(sender.TrySend(MessageType.Config, configBody, out ushort msgId));
        Assert.Equal((ushort)1, msgId);
        Assert.Equal(0, sender.PendingSendCount);
        Assert.Equal([config], deliveredConfigs);
    }

    private static List<ushort> RunFaultSimTransfer(
        int messageCount,
        ushort initialMsgId,
        FaultSimOptions forwardOptions,
        FaultSimOptions ackOptions,
        int burstSize = 4,
        Action? onReceiverAckSent = null,
        Action<ControlReceiveStatus>? onReceiveStatus = null)
    {
        var clock = new FakeClock();
        var options = new ControlChannelOptions
        {
            InitialTxMsgId = initialMsgId,
            InitialRxMsgId = initialMsgId,
        };
        var sender = new ControlChannel(clock, options);
        var receiver = new ControlChannel(clock, options);
        var forwardSim = new FaultSim(forwardOptions);
        var ackSim = new FaultSim(ackOptions);

        DateTimeOffset start = clock.UtcNow;
        var wire = new PriorityQueue<WireEvent, (int TimeMs, long Seq)>();
        long seq = 0;

        int NowMs() => checked((int)(clock.UtcNow - start).TotalMilliseconds);

        void EnqueueForward(ControlTransmit tx)
        {
            IReadOnlyList<ScheduledPacket<ControlTransmit>> scheduled = forwardSim.Simulate([(NowMs(), tx)]);
            for (int i = 0; i < scheduled.Count; i++)
            {
                ScheduledPacket<ControlTransmit> pkt = scheduled[i];
                long s = seq++;
                wire.Enqueue(new WireEvent(pkt.DeliveryTimeMs, s, pkt.Payload, null), (pkt.DeliveryTimeMs, s));
            }
        }

        void EnqueueAck(ushort ackMsgId)
        {
            onReceiverAckSent?.Invoke();
            IReadOnlyList<ScheduledPacket<ushort>> scheduled = ackSim.Simulate([(NowMs(), ackMsgId)]);
            for (int i = 0; i < scheduled.Count; i++)
            {
                ScheduledPacket<ushort> pkt = scheduled[i];
                long s = seq++;
                wire.Enqueue(new WireEvent(pkt.DeliveryTimeMs, s, null, pkt.Payload), (pkt.DeliveryTimeMs, s));
            }
        }

        var delivered = new List<ControlMessage>(messageCount);
        var failures = new List<(ushort MsgId, ProtocolErrorCode Error)>();

        sender.Transmit += EnqueueForward;
        sender.Failed += (id, err) => failures.Add((id, err));
        receiver.SendAck += EnqueueAck;
        receiver.Delivered += msg => delivered.Add(msg);

        var expectedIds = new List<ushort>(messageCount);
        var expectedBodies = new List<byte[]>(messageCount);

        int sent = 0;
        while (sent < messageCount || sender.PendingSendCount > 0 || wire.Count > 0)
        {
            while (sent < messageCount && sender.PendingSendCount < burstSize)
            {
                byte[] body = [(byte)(sent & 0xFF), (byte)((sent >> 8) & 0xFF), (byte)(sent * 7)];
                Assert.True(sender.TrySend(MessageType.Layout, body, out ushort msgId));
                expectedIds.Add(msgId);
                expectedBodies.Add(body);
                sent++;
            }

            clock.Advance(TimeSpan.FromMilliseconds(1));
            int now = NowMs();

            while (wire.TryPeek(out WireEvent ev, out _) && ev.DeliveryTimeMs <= now)
            {
                wire.Dequeue();
                if (ev.Forward is { } tx)
                {
                    ControlReceiveStatus status = receiver.Receive(tx.Type, tx.Prefix, tx.Body.Span);
                    onReceiveStatus?.Invoke(status);
                }
                else if (ev.AckMsgId is { } ackId)
                {
                    sender.ReceiveAck(ackId);
                }
            }

            sender.Tick();
        }

        Assert.Empty(failures);
        Assert.Equal(0, sender.PendingSendCount);
        Assert.Equal(0, receiver.BufferedReceiveCount);
        Assert.Equal(messageCount, delivered.Count);

        for (int i = 0; i < messageCount; i++)
        {
            Assert.Equal(MessageType.Layout, delivered[i].Type);
            Assert.Equal(expectedIds[i], delivered[i].MsgId);
            Assert.Equal(expectedBodies[i], delivered[i].Body.ToArray());
        }

        return expectedIds;
    }

    private readonly record struct WireEvent(
        int DeliveryTimeMs,
        long Sequence,
        ControlTransmit? Forward,
        ushort? AckMsgId);
}
