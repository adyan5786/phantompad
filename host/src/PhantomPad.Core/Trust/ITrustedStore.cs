namespace PhantomPad.Core.Trust;

public interface ITrustedStore
{
    event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted;

    IReadOnlyList<TrustedDeviceRecord> GetDevices();

    bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record);

    bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record);

    void SaveDevice(TrustedDeviceRecord record);

    bool RevokeDevice(string deviceId);

    bool ForgetDevice(string deviceId);

    HostIdentityKeyPair? GetHostIdentity();

    void SaveHostIdentity(HostIdentityKeyPair identity);

    HostIdentityKeyPair GetOrCreateHostIdentity();

    bool DeleteHostIdentity();
}
