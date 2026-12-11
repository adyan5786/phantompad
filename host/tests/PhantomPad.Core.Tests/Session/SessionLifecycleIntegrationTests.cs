using System.Net;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Pad;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;
using Xunit;

namespace PhantomPad.Core.Tests.Session;

public sealed class SessionLifecycleIntegrationTests
{
    [Fact]
    public void LinkLoss_NeutralizesAt250MsWatchdog_AndReconnectWithin20sGrace_ReusesSamePad()
    {
        using var h = new IntegrationHarness();
        int pluggedEvents = 0;
        int unpluggedEvents = 0;
        int neutralizedEvents = 0;
        h.Host.PadLifecycle.Plugged += () => pluggedEvents++;
        h.Host.PadLifecycle.Unplugged += () => unpluggedEvents++;
        h.Host.PadLifecycle.Neutralized += () => neutralizedEvents++;

        h.ConnectPhone();
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.A });
        Assert.Equal(1, pluggedEvents);
        Assert.Equal(0, unpluggedEvents);
        Assert.True(h.Pad.IsPlugged);
        Assert.Equal(PadButtons.A, h.Pad.Submissions[^1].Buttons);

        // Blackout -> watchdog neutralizes at exactly 250 ms, pad remains plugged during 20 s grace.
        h.Link.Blackout = true;
        h.Clock.Advance(TimeSpan.FromMilliseconds(249));
        Assert.Equal(SessionState.Active, h.Host.SessionState);
        Assert.Equal(0, neutralizedEvents);

        h.Clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(SessionState.LinkLost, h.Host.SessionState);
        Assert.Equal(1, neutralizedEvents);
        Assert.Equal(PadState.Neutral, h.Pad.Submissions[^1]);
        Assert.True(h.Pad.IsPlugged);

        // Advance 19 s (within 20 s LinkLost grace), then reconnect -> re-uses existing pad.
        h.Clock.Advance(TimeSpan.FromSeconds(19));
        Assert.True(h.Pad.IsPlugged);
        Assert.Equal(0, unpluggedEvents);

        h.Link.Blackout = false;
        h.ReconnectPhone();
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.B });

        Assert.Equal(SessionState.Active, h.Host.SessionState);
        Assert.True(h.Pad.IsPlugged);
        Assert.Equal(1, pluggedEvents);
        Assert.Equal(0, unpluggedEvents);
        Assert.Equal(PadButtons.B, h.Pad.Submissions[^1].Buttons);
    }

    [Fact]
    public void LinkLoss_After20sGrace_UnplugsAtOnce_AndReconnectAfterGrace_ReplugsPad()
    {
        using var h = new IntegrationHarness();
        int pluggedEvents = 0;
        int unpluggedEvents = 0;
        h.Host.PadLifecycle.Plugged += () => pluggedEvents++;
        h.Host.PadLifecycle.Unplugged += () => unpluggedEvents++;

        h.ConnectPhone();
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.X });
        Assert.Equal(1, pluggedEvents);

        h.Link.Blackout = true;
        h.Clock.Advance(TimeSpan.FromMilliseconds(250));
        Assert.Equal(SessionState.LinkLost, h.Host.SessionState);
        Assert.False(h.Host.PadLifecycle.HasPendingUnplug); // HostSession owns LinkLost grace; PadLifecycle LinkLostGrace == 0.

        h.Clock.Advance(TimeSpan.FromSeconds(19) + TimeSpan.FromMilliseconds(999));
        Assert.True(h.Pad.IsPlugged);
        Assert.Equal(0, unpluggedEvents);

        h.Clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(SessionState.Ended, h.Host.SessionState);
        Assert.False(h.Pad.IsPlugged);
        Assert.Equal(1, unpluggedEvents);

        // Late STATE after grace expiry is dropped.
        h.Link.Blackout = false;
        int subCount = h.Pad.Submissions.Count;
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.Y });
        Assert.Equal(subCount, h.Pad.Submissions.Count);
        Assert.False(h.Pad.IsPlugged);

        // Reconnect after grace -> plugs a fresh pad.
        h.ReconnectPhone();
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.Y });
        Assert.Equal(SessionState.Active, h.Host.SessionState);
        Assert.True(h.Pad.IsPlugged);
        Assert.Equal(2, pluggedEvents);
        Assert.Equal(1, unpluggedEvents);
        Assert.Equal(PadButtons.Y, h.Pad.Submissions[^1].Buttons);
    }

    [Fact]
    public void SuspendAndIdleBye_ReuseWithin15sGrace_AndReplugAfterGrace()
    {
        using var h = new IntegrationHarness();
        int pluggedEvents = 0;
        int unpluggedEvents = 0;
        h.Host.PadLifecycle.Plugged += () => pluggedEvents++;
        h.Host.PadLifecycle.Unplugged += () => unpluggedEvents++;

        h.ConnectPhone();
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.A });

        h.Phone.SendBye(ByeReason.Suspend);
        Assert.Equal(SessionState.Ended, h.Host.SessionState);
        Assert.True(h.Pad.IsPlugged);
        Assert.Equal(PadState.Neutral, h.Pad.Submissions[^1]);

        h.Clock.Advance(TimeSpan.FromSeconds(14));
        Assert.True(h.Pad.IsPlugged);

        h.ReconnectPhone();
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.B });
        Assert.Equal(1, pluggedEvents);
        Assert.Equal(0, unpluggedEvents);
        Assert.Equal(PadButtons.B, h.Pad.Submissions[^1].Buttons);

        h.Phone.SendBye(ByeReason.Idle);
        Assert.Equal(SessionState.Ended, h.Host.SessionState);
        h.Clock.Advance(TimeSpan.FromSeconds(15));
        Assert.False(h.Pad.IsPlugged);
        Assert.Equal(1, unpluggedEvents);

        h.ReconnectPhone();
        h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.X });
        Assert.Equal(2, pluggedEvents);
        Assert.Equal(1, unpluggedEvents);
        Assert.Equal(PadButtons.X, h.Pad.Submissions[^1].Buttons);
    }

    [Fact]
    public void ByeUser_UnplugsImmediately_AndFaultSimJitterSessionStaysActive()
    {
        var faultOptions = new FaultSimOptions
        {
            Seed = 42,
            LossRate = 0.05,
            DuplicateRate = 0.05,
            ReorderRate = 0.05,
            BaseDelayMs = 2,
            JitterMs = 4,
            ReorderMaxDelayMs = 15,
        };
        using var h = new IntegrationHarness(faultOptions);
        int pluggedEvents = 0;
        int unpluggedEvents = 0;
        h.Host.PadLifecycle.Plugged += () => pluggedEvents++;
        h.Host.PadLifecycle.Unplugged += () => unpluggedEvents++;

        h.ConnectPhone();
        for (int i = 0; i < 60; i++)
        {
            h.Phone.SendState(PadState.Neutral with { Buttons = PadButtons.A });
            h.Clock.Advance(TimeSpan.FromMilliseconds(8));
        }

        Assert.Equal(SessionState.Active, h.Host.SessionState);
        Assert.Equal(1, pluggedEvents);
        Assert.Equal(0, unpluggedEvents);

        h.Phone.SendBye(ByeReason.User);
        h.Clock.Advance(TimeSpan.FromMilliseconds(100));
        Assert.Equal(SessionState.Ended, h.Host.SessionState);
        Assert.False(h.Pad.IsPlugged);
        Assert.Equal(1, unpluggedEvents);
    }

    private sealed class IntegrationHarness : IDisposable
    {
        private readonly KeyPair _phoneKp;
        private readonly HostIdentityKeyPair _hostId;
        private readonly InMemoryTrustedStore _store;

        public IntegrationHarness(FaultSimOptions? faultOptions = null)
        {
            Clock = new FakeClock();
            Pad = new FakePad();
            _store = new InMemoryTrustedStore();
            _hostId = _store.GetOrCreateHostIdentity();
            _phoneKp = SecureSession.GenerateStaticKeyPair();
            _store.SaveDevice(new TrustedDeviceRecord(
                Convert.ToHexString(_phoneKp.PublicKey),
                "TestPhone",
                _phoneKp.PublicKey,
                Clock.UtcNow,
                Clock.UtcNow));

            Link = new InProcessFaultLink(Clock, faultOptions);
            Host = new SecureLinkHost(
                Link.HostTransport,
                _store,
                Pad,
                Clock,
                new SecureLinkHostOptions { HostName = "TestPC", AckInterval = TimeSpan.Zero });
            Link.AttachHost(Host);
            Phone = new FakePhoneHarness(Link, _phoneKp, _hostId.PublicKey, Clock);
        }

        public FakeClock Clock { get; }
        public FakePad Pad { get; }
        public InProcessFaultLink Link { get; }
        public SecureLinkHost Host { get; }
        public FakePhoneHarness Phone { get; private set; }

        public void ConnectPhone()
        {
            Phone.Connect();
            Clock.Advance(TimeSpan.FromMilliseconds(100));
            Assert.True(Phone.IsEstablished);
        }

        public void ReconnectPhone()
        {
            Phone.Dispose();
            Phone = new FakePhoneHarness(Link, _phoneKp, _hostId.PublicKey, Clock);
            Phone.Connect();
            Clock.Advance(TimeSpan.FromMilliseconds(100));
            Assert.True(Phone.IsEstablished);
        }

        public void Dispose()
        {
            Phone.Dispose();
            Host.Dispose();
            _phoneKp.Dispose();
        }
    }

    private sealed class InProcessFaultLink
    {
        private readonly FakeClock _clock;
        private readonly FaultSim? _forwardSim;
        private readonly FaultSim? _reverseSim;
        private SecureLinkHost? _host;
        private FakePhoneHarness? _phone;

        public InProcessFaultLink(FakeClock clock, FaultSimOptions? options)
        {
            _clock = clock;
            if (options is not null)
            {
                _forwardSim = new FaultSim(options);
                _reverseSim = new FaultSim(options with { Seed = options.Seed + 1 });
            }
            HostTransport = new LinkTransport(this);
        }

        public bool Blackout { get; set; }
        public EndPoint PhoneEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, 55001);
        public ITransport HostTransport { get; }

        public void AttachHost(SecureLinkHost host) => _host = host;
        public void AttachPhone(FakePhoneHarness phone) => _phone = phone;

        public void SendToHost(byte[] frame)
        {
            if (Blackout || _host is null) return;
            if (_forwardSim is null)
            {
                _host.OnDatagramReceived(frame, PhoneEndPoint, 1);
                return;
            }
            foreach (var pkt in _forwardSim.Simulate([(0, frame)]))
                _clock.Schedule(TimeSpan.FromMilliseconds(pkt.DeliveryTimeMs), () => _host?.OnDatagramReceived(pkt.Payload, PhoneEndPoint, 1));
        }

        public void SendToPhone(byte[] frame)
        {
            if (Blackout || _phone is null) return;
            if (_reverseSim is null)
            {
                _phone.OnDatagramReceived(frame);
                return;
            }
            foreach (var pkt in _reverseSim.Simulate([(0, frame)]))
                _clock.Schedule(TimeSpan.FromMilliseconds(pkt.DeliveryTimeMs), () => _phone?.OnDatagramReceived(pkt.Payload));
        }

        private sealed class LinkTransport(InProcessFaultLink owner) : ITransport
        {
            public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, ProtocolConstants.DefaultUdpPort);
            public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
            {
                owner.SendToPhone(frame.ToArray());
                return frame.Length;
            }
            public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) => Task.CompletedTask;
            public void Dispose() { }
        }
    }

    private sealed class FakePhoneHarness : IDisposable
    {
        private readonly InProcessFaultLink _link;
        private readonly FakeClock _clock;
        private readonly SecureSession _session;
        private ulong _counter = 1;
        private ushort _msgId = 1;

        public FakePhoneHarness(InProcessFaultLink link, KeyPair phoneKp, byte[] hostPubKey, FakeClock clock)
        {
            _link = link;
            _clock = clock;
            _session = SecureSession.CreateReconnectInitiator(phoneKp, hostPubKey, versionRange: ProtocolVersionRange.Current);
            _link.AttachPhone(this);
        }

        public bool IsEstablished => _session.IsEstablished;

        public void Connect()
        {
            Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Assert.True(_session.TryWriteHandshakeFrame(new ReliablePrefix(_msgId++, 0), 1, buf, out int len, out _));
            _link.SendToHost(buf[..len].ToArray());
        }

        public void SendState(in PadState state)
        {
            Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
            var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, _session.SessionId, _counter++);
            var payload = StatePayload.FromPadState(state, PadButtons.None, (ulong)(_clock.UtcNow.UtcTicks / 10));
            Assert.True(FrameWriter.TryWriteState(plain, in hdr, in payload, out int pLen));
            Assert.True(_session.Encrypt(plain[..pLen], enc, out int eLen, out _));
            _link.SendToHost(enc[..eLen].ToArray());
        }

        public void SendBye(ByeReason reason)
        {
            Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
            var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, _session.SessionId, _counter++);
            Assert.True(FrameWriter.TryWriteBye(plain, in hdr, new ByePayload(reason, ProtocolErrorCode.None), new ReliablePrefix(_msgId++, 0), out int pLen));
            Assert.True(_session.Encrypt(plain[..pLen], enc, out int eLen, out _));
            _link.SendToHost(enc[..eLen].ToArray());
        }

        public void OnDatagramReceived(byte[] frame)
        {
            if (!_session.IsEstablished)
                _session.TryReadHandshakeFrame(frame, out _, out _);
        }

        public void Dispose() => _session.Dispose();
    }

    private sealed class InMemoryTrustedStore : ITrustedStore
    {
        private readonly List<TrustedDeviceRecord> _devices = new();
        private HostIdentityKeyPair? _identity;
        public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }
        public IReadOnlyList<TrustedDeviceRecord> GetDevices() => _devices.ToList();
        public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record)
        {
            record = _devices.FirstOrDefault(d => d.DeviceId == deviceId);
            return record is not null;
        }
        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
        {
            foreach (var d in _devices)
            {
                if (publicKey.SequenceEqual(d.PublicKey))
                {
                    record = d;
                    return true;
                }
            }
            record = null;
            return false;
        }
        public void SaveDevice(TrustedDeviceRecord record)
        {
            _devices.RemoveAll(d => d.DeviceId == record.DeviceId);
            _devices.Add(record);
        }
        public bool RevokeDevice(string deviceId) => false;
        public bool ForgetDevice(string deviceId) => false;
        public HostIdentityKeyPair? GetHostIdentity() => _identity;
        public void SaveHostIdentity(HostIdentityKeyPair identity) => _identity = identity;
        public HostIdentityKeyPair GetOrCreateHostIdentity()
        {
            if (_identity is null)
            {
                using KeyPair kp = SecureSession.GenerateStaticKeyPair();
                _identity = new HostIdentityKeyPair(kp.PublicKey.ToArray(), kp.PrivateKey.ToArray());
            }
            return _identity;
        }
        public bool DeleteHostIdentity() { _identity = null; return true; }
    }
}
