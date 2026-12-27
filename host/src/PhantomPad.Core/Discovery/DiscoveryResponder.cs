using System.Net;
using System.Security.Cryptography;
using System.Text;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;

namespace PhantomPad.Core.Discovery;

public sealed class DiscoveryResponder
{
    private readonly ITransport _transport;
    private readonly ITrustedStore _trustedStore;
    private readonly HandshakeRateLimiter _rateLimiter;
    private readonly ProtocolVersionRange _versionRange;
    private readonly string _hostName;
    private readonly ushort _udpPort;
    private readonly ProtocolCapabilities _capabilities;
    private readonly Bytes16 _fallbackHostId;

    private volatile bool _armed;

    public DiscoveryResponder(
        ITransport transport,
        ITrustedStore trustedStore,
        HandshakeRateLimiter rateLimiter,
        string? hostName = null,
        ushort udpPort = ProtocolConstants.DefaultUdpPort,
        ProtocolVersionRange? versionRange = null,
        ProtocolCapabilities capabilities = ProtocolCapabilities.Encrypt | ProtocolCapabilities.Rumble | ProtocolCapabilities.TransportUdp | ProtocolCapabilities.PcInput,
        bool armed = false)
    {
        ArgumentNullException.ThrowIfNull(transport);
        ArgumentNullException.ThrowIfNull(trustedStore);
        ArgumentNullException.ThrowIfNull(rateLimiter);

        ProtocolVersionRange effectiveVersion = versionRange ?? ProtocolVersionRange.Current;
        if (!effectiveVersion.IsValid)
            throw new ArgumentException("Invalid protocol version range.", nameof(versionRange));

        _transport = transport;
        _trustedStore = trustedStore;
        _rateLimiter = rateLimiter;
        _versionRange = effectiveVersion;
        _hostName = ClampHostName(hostName);
        _udpPort = udpPort;
        _capabilities = capabilities;
        _armed = armed;

        Span<byte> fallbackBytes = stackalloc byte[Bytes16.Size];
        RandomNumberGenerator.Fill(fallbackBytes);
        Bytes16.TryFrom(fallbackBytes, out _fallbackHostId);
    }

    public bool IsArmed
    {
        get => _armed;
        set => _armed = value;
    }

    public string HostName => _hostName;
    public ushort UdpPort => _udpPort;
    public ProtocolCapabilities Capabilities => _capabilities;

    public static Bytes16 ComputeHostIdHash(ReadOnlySpan<byte> hostPublicKey)
    {
        Span<byte> digest = stackalloc byte[32];
        SHA256.HashData(hostPublicKey, digest);
        Bytes16.TryFrom(digest[..Bytes16.Size], out Bytes16 hostId);
        return hostId;
    }

    public bool HandleDiscoverReq(
        in FrameHeader header,
        ReadOnlySpan<byte> payload,
        EndPoint remoteEndPoint,
        bool isBusy,
        Action<byte>? onVersionMismatch = null)
    {
        if (!_armed)
            return false;

        int requestFrameBytes = ProtocolConstants.HeaderSize + payload.Length;
        if (header.Type != MessageType.DiscoverReq ||
            header.SessionId != 0 ||
            (header.Flags & FrameFlags.Reliable) != 0 ||
            requestFrameBytes < ProtocolConstants.DiscoverReqMinFrameSize ||
            !FrameReader.TryReadDiscoverReq(payload, out DiscoverReqPayload req, out _))
        {
            return false;
        }

        var peerRange = new ProtocolVersionRange(req.MinVersion, req.MaxVersion);
        if (!_versionRange.TryNegotiate(peerRange, out _))
        {
            onVersionMismatch?.Invoke(req.MaxVersion);
            return false;
        }

        if (!_rateLimiter.AllowDiscovery(remoteEndPoint))
            return false;

        Span<byte> tx = stackalloc byte[ProtocolConstants.DiscoverRespMaxFrameSize];
        var respHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.DiscoverResp, FrameFlags.None, 0, 0);
        var respPayload = new DiscoverRespPayload(
            _versionRange.MinVersion,
            _versionRange.MaxVersion,
            _udpPort,
            req.ProbeTag,
            ResolveHostId(),
            _capabilities,
            isBusy,
            _hostName);

        if (!FrameWriter.TryWriteDiscoverResp(tx, in respHeader, in respPayload, out int written) ||
            written > requestFrameBytes)
        {
            return false;
        }

        _transport.Send(tx[..written], remoteEndPoint);
        return true;
    }

    private Bytes16 ResolveHostId()
    {
        HostIdentityKeyPair? id = _trustedStore.GetHostIdentity();
        return id is not null ? ComputeHostIdHash(id.PublicKey) : _fallbackHostId;
    }

    private static string ClampHostName(string? name)
    {
        string raw = string.IsNullOrWhiteSpace(name) ? Environment.MachineName : name.Trim();
        if (Encoding.UTF8.GetByteCount(raw) <= ProtocolConstants.MaxHostNameBytes)
            return raw;

        int len = raw.Length;
        while (len > 0 && Encoding.UTF8.GetByteCount(raw.AsSpan(0, len)) > ProtocolConstants.MaxHostNameBytes)
            len--;
        return raw[..len];
    }
}
