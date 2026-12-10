using PhantomPad.Core.Session;

namespace PhantomPad.Core.Trust;

public sealed class TrustedDeviceRecord
{
    public TrustedDeviceRecord(
        string deviceId,
        string name,
        byte[] publicKey,
        DateTimeOffset createdAt,
        DateTimeOffset lastSeen,
        bool revoked = false)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
            throw new ArgumentException("DeviceId must not be empty.", nameof(deviceId));
        if (publicKey is null || publicKey.Length != SecureSession.StaticKeySize)
            throw new ArgumentException($"PublicKey must be {SecureSession.StaticKeySize} bytes.", nameof(publicKey));

        DeviceId = deviceId;
        Name = name ?? string.Empty;
        PublicKey = (byte[])publicKey.Clone();
        CreatedAt = createdAt;
        LastSeen = lastSeen;
        Revoked = revoked;
    }

    public string DeviceId { get; }
    public string Name { get; }
    public byte[] PublicKey { get; }
    public DateTimeOffset CreatedAt { get; }
    public DateTimeOffset LastSeen { get; }
    public bool Revoked { get; }

    public TrustedDeviceRecord WithRevoked(bool revoked) =>
        new(DeviceId, Name, PublicKey, CreatedAt, LastSeen, revoked);

    public TrustedDeviceRecord WithLastSeen(DateTimeOffset lastSeen) =>
        new(DeviceId, Name, PublicKey, CreatedAt, lastSeen, Revoked);
}

public sealed class HostIdentityKeyPair
{
    public HostIdentityKeyPair(byte[] publicKey, byte[] privateKey)
    {
        if (publicKey is null || publicKey.Length != SecureSession.StaticKeySize)
            throw new ArgumentException($"PublicKey must be {SecureSession.StaticKeySize} bytes.", nameof(publicKey));
        if (privateKey is null || privateKey.Length != SecureSession.StaticKeySize)
            throw new ArgumentException($"PrivateKey must be {SecureSession.StaticKeySize} bytes.", nameof(privateKey));

        PublicKey = (byte[])publicKey.Clone();
        PrivateKey = (byte[])privateKey.Clone();
    }

    public byte[] PublicKey { get; }
    public byte[] PrivateKey { get; }
}

public sealed class StoreCorruptedEventArgs : EventArgs
{
    public StoreCorruptedEventArgs(string filePath, string? backupPath, string reason)
    {
        FilePath = filePath;
        BackupPath = backupPath;
        Reason = reason;
    }

    public string FilePath { get; }
    public string? BackupPath { get; }
    public string Reason { get; }
}
