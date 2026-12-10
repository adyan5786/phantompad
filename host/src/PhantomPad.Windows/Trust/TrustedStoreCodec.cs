using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Serialization;
using PhantomPad.Core.Session;
using PhantomPad.Core.Trust;
using Torann;

namespace PhantomPad.Windows.Trust;

internal static class TrustedStoreCodec
{
    private const int StoreFormatVersion = 1;

    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        WriteIndented = false,
    };

    public static byte[] SerializeDevices(IReadOnlyList<TrustedDeviceRecord> devices)
    {
        var dto = new DevicesEnvelopeDto
        {
            Version = StoreFormatVersion,
            Devices = devices.Select(d => new TrustedDeviceDto
            {
                DeviceId = d.DeviceId,
                Name = d.Name,
                PublicKeyBase64 = Convert.ToBase64String(d.PublicKey),
                CreatedAtUnixMs = d.CreatedAt.ToUnixTimeMilliseconds(),
                LastSeenUnixMs = d.LastSeen.ToUnixTimeMilliseconds(),
                Revoked = d.Revoked,
            }).ToList(),
        };

        return JsonSerializer.SerializeToUtf8Bytes(dto, JsonOptions);
    }

    public static bool TryDeserializeDevices(
        byte[] plaintext,
        out List<TrustedDeviceRecord> devices,
        out string errorReason)
    {
        devices = [];
        errorReason = string.Empty;

        DevicesEnvelopeDto? envelope;
        try
        {
            envelope = JsonSerializer.Deserialize<DevicesEnvelopeDto>(plaintext, JsonOptions);
        }
        catch (JsonException)
        {
            errorReason = "Corrupt trusted devices payload JSON.";
            return false;
        }

        if (envelope is null || envelope.Version != StoreFormatVersion || envelope.Devices is null)
        {
            errorReason = "Unsupported or missing trusted devices envelope.";
            return false;
        }

        var seenIds = new HashSet<string>(StringComparer.Ordinal);
        foreach (TrustedDeviceDto item in envelope.Devices)
        {
            if (item is null ||
                string.IsNullOrWhiteSpace(item.DeviceId) ||
                !seenIds.Add(item.DeviceId) ||
                !TryDecodeKey(item.PublicKeyBase64, out byte[] pubKey))
            {
                errorReason = "Invalid device record inside trusted devices store.";
                return false;
            }

            devices.Add(new TrustedDeviceRecord(
                item.DeviceId,
                item.Name ?? string.Empty,
                pubKey,
                DateTimeOffset.FromUnixTimeMilliseconds(item.CreatedAtUnixMs),
                DateTimeOffset.FromUnixTimeMilliseconds(item.LastSeenUnixMs),
                item.Revoked));
        }

        return true;
    }

    public static byte[] SerializeIdentity(HostIdentityKeyPair identity)
    {
        var dto = new IdentityEnvelopeDto
        {
            Version = StoreFormatVersion,
            PublicKeyBase64 = Convert.ToBase64String(identity.PublicKey),
            PrivateKeyBase64 = Convert.ToBase64String(identity.PrivateKey),
        };

        return JsonSerializer.SerializeToUtf8Bytes(dto, JsonOptions);
    }

    public static bool TryDeserializeIdentity(
        byte[] plaintext,
        out HostIdentityKeyPair? identity,
        out string errorReason)
    {
        identity = null;
        errorReason = string.Empty;

        IdentityEnvelopeDto? envelope;
        try
        {
            envelope = JsonSerializer.Deserialize<IdentityEnvelopeDto>(plaintext, JsonOptions);
        }
        catch (JsonException)
        {
            errorReason = "Corrupt host identity payload JSON.";
            return false;
        }

        if (envelope is null ||
            envelope.Version != StoreFormatVersion ||
            !TryDecodeKey(envelope.PublicKeyBase64, out byte[] pubKey) ||
            !TryDecodeKey(envelope.PrivateKeyBase64, out byte[] privKey))
        {
            errorReason = "Invalid host identity envelope.";
            return false;
        }

        try
        {
            using KeyPair kp = SecureSession.CreateStaticKeyPair(privKey);
            if (!kp.PublicKey.AsSpan().SequenceEqual(pubKey))
            {
                errorReason = "Host identity public key does not match private key.";
                return false;
            }

            identity = new HostIdentityKeyPair(pubKey, privKey);
            return true;
        }
        catch (Exception)
        {
            errorReason = "Invalid host identity X25519 key material.";
            return false;
        }
        finally
        {
            CryptographicOperations.ZeroMemory(privKey);
        }
    }

    private static bool TryDecodeKey(string? base64, out byte[] key)
    {
        key = [];
        if (string.IsNullOrWhiteSpace(base64))
            return false;

        Span<byte> buf = stackalloc byte[SecureSession.StaticKeySize];
        if (!Convert.TryFromBase64String(base64, buf, out int written) || written != SecureSession.StaticKeySize)
            return false;

        key = buf.ToArray();
        buf.Clear();
        return true;
    }

    private sealed class DevicesEnvelopeDto
    {
        [JsonPropertyName("version")]
        public int Version { get; set; }

        [JsonPropertyName("devices")]
        public List<TrustedDeviceDto>? Devices { get; set; }
    }

    private sealed class TrustedDeviceDto
    {
        [JsonPropertyName("deviceId")]
        public string DeviceId { get; set; } = string.Empty;

        [JsonPropertyName("name")]
        public string Name { get; set; } = string.Empty;

        [JsonPropertyName("publicKey")]
        public string PublicKeyBase64 { get; set; } = string.Empty;

        [JsonPropertyName("createdAtUnixMs")]
        public long CreatedAtUnixMs { get; set; }

        [JsonPropertyName("lastSeenUnixMs")]
        public long LastSeenUnixMs { get; set; }

        [JsonPropertyName("revoked")]
        public bool Revoked { get; set; }
    }

    private sealed class IdentityEnvelopeDto
    {
        [JsonPropertyName("version")]
        public int Version { get; set; }

        [JsonPropertyName("publicKey")]
        public string PublicKeyBase64 { get; set; } = string.Empty;

        [JsonPropertyName("privateKey")]
        public string PrivateKeyBase64 { get; set; } = string.Empty;
    }
}
