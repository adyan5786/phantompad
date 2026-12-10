using System.Globalization;
using System.Security.Cryptography;
using PhantomPad.Core.Session;
using PhantomPad.Core.Time;
using PhantomPad.Core.Trust;
using Torann;

namespace PhantomPad.Windows.Trust;

public sealed class WindowsTrustedStore : ITrustedStore
{
    public const int MaxDevicesFileBytes = 4 * 1024 * 1024;
    public const int MaxIdentityFileBytes = 16 * 1024;
    private const string DevicesFileName = "trusted-devices.dat";
    private const string IdentityFileName = "host-identity.dat";

    private readonly string _devicesPath;
    private readonly string _identityPath;
    private readonly IDataProtector _protector;
    private readonly IClock _clock;
    private readonly object _devicesGate = new();
    private readonly object _identityGate = new();

    public WindowsTrustedStore(
        string? storeDirectory = null,
        IDataProtector? protector = null,
        IClock? clock = null)
    {
        string dir = string.IsNullOrWhiteSpace(storeDirectory)
            ? GetDefaultStoreDirectory()
            : storeDirectory;

        _devicesPath = Path.Combine(dir, DevicesFileName);
        _identityPath = Path.Combine(dir, IdentityFileName);
        _protector = protector ?? DpapiDataProtector.Instance;
        _clock = clock ?? SystemClock.Instance;
    }

    public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted;

    public string DevicesFilePath => _devicesPath;
    public string IdentityFilePath => _identityPath;

    public static string GetDefaultStoreDirectory()
    {
        string appData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        return Path.Combine(appData, "PhantomPad", "trust");
    }

    public IReadOnlyList<TrustedDeviceRecord> GetDevices()
    {
        StoreCorruptedEventArgs? warning;
        List<TrustedDeviceRecord> devices;
        lock (_devicesGate)
        {
            devices = LoadDevicesLocked(out warning);
        }

        RaiseCorruptionWarning(warning);
        return devices;
    }

    public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
        {
            record = null;
            return false;
        }

        IReadOnlyList<TrustedDeviceRecord> devices = GetDevices();
        for (int i = 0; i < devices.Count; i++)
        {
            if (string.Equals(devices[i].DeviceId, deviceId, StringComparison.Ordinal))
            {
                record = devices[i];
                return true;
            }
        }

        record = null;
        return false;
    }

    public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
    {
        if (publicKey.Length != SecureSession.StaticKeySize)
        {
            record = null;
            return false;
        }

        IReadOnlyList<TrustedDeviceRecord> devices = GetDevices();
        for (int i = 0; i < devices.Count; i++)
        {
            if (publicKey.SequenceEqual(devices[i].PublicKey))
            {
                record = devices[i];
                return true;
            }
        }

        record = null;
        return false;
    }

    public void SaveDevice(TrustedDeviceRecord record)
    {
        ArgumentNullException.ThrowIfNull(record);

        StoreCorruptedEventArgs? warning;
        lock (_devicesGate)
        {
            List<TrustedDeviceRecord> devices = LoadDevicesLocked(out warning);
            int existingIndex = devices.FindIndex(d => string.Equals(d.DeviceId, record.DeviceId, StringComparison.Ordinal));
            if (existingIndex >= 0)
                devices[existingIndex] = record;
            else
                devices.Add(record);

            SaveDevicesLocked(devices);
        }

        RaiseCorruptionWarning(warning);
    }

    public bool RevokeDevice(string deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
            return false;

        StoreCorruptedEventArgs? warning;
        bool found = false;
        lock (_devicesGate)
        {
            List<TrustedDeviceRecord> devices = LoadDevicesLocked(out warning);
            int index = devices.FindIndex(d => string.Equals(d.DeviceId, deviceId, StringComparison.Ordinal));
            if (index >= 0)
            {
                if (!devices[index].Revoked)
                {
                    devices[index] = devices[index].WithRevoked(true);
                    SaveDevicesLocked(devices);
                }

                found = true;
            }
        }

        RaiseCorruptionWarning(warning);
        return found;
    }

    public bool ForgetDevice(string deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
            return false;

        StoreCorruptedEventArgs? warning;
        bool removed = false;
        lock (_devicesGate)
        {
            List<TrustedDeviceRecord> devices = LoadDevicesLocked(out warning);
            int index = devices.FindIndex(d => string.Equals(d.DeviceId, deviceId, StringComparison.Ordinal));
            if (index >= 0)
            {
                devices.RemoveAt(index);
                SaveDevicesLocked(devices);
                removed = true;
            }
        }

        RaiseCorruptionWarning(warning);
        return removed;
    }

    public HostIdentityKeyPair? GetHostIdentity()
    {
        StoreCorruptedEventArgs? warning;
        HostIdentityKeyPair? identity;
        lock (_identityGate)
        {
            identity = LoadIdentityLocked(out warning);
        }

        RaiseCorruptionWarning(warning);
        return identity;
    }

    public void SaveHostIdentity(HostIdentityKeyPair identity)
    {
        ArgumentNullException.ThrowIfNull(identity);

        lock (_identityGate)
        {
            SaveIdentityLocked(identity);
        }
    }

    public HostIdentityKeyPair GetOrCreateHostIdentity()
    {
        StoreCorruptedEventArgs? warning;
        HostIdentityKeyPair? identity;
        lock (_identityGate)
        {
            identity = LoadIdentityLocked(out warning);
            if (identity is null)
            {
                using KeyPair generated = SecureSession.GenerateStaticKeyPair();
                byte[] priv = generated.PrivateKey.ToArray();
                try
                {
                    identity = new HostIdentityKeyPair(generated.PublicKey.ToArray(), priv);
                    SaveIdentityLocked(identity);
                }
                finally
                {
                    CryptographicOperations.ZeroMemory(priv);
                }
            }
        }

        RaiseCorruptionWarning(warning);
        return identity;
    }

    public bool DeleteHostIdentity()
    {
        lock (_identityGate)
        {
            if (!File.Exists(_identityPath))
                return false;

            File.Delete(_identityPath);
            return true;
        }
    }

    private List<TrustedDeviceRecord> LoadDevicesLocked(out StoreCorruptedEventArgs? warning)
    {
        warning = null;
        if (!TryReadProtectedPayload(_devicesPath, MaxDevicesFileBytes, out byte[] plaintext, out string? readError))
        {
            if (readError is not null)
                warning = QuarantineCorruptFile(_devicesPath, readError);
            return [];
        }

        try
        {
            if (!TrustedStoreCodec.TryDeserializeDevices(plaintext, out List<TrustedDeviceRecord> devices, out string parseError))
            {
                warning = QuarantineCorruptFile(_devicesPath, parseError);
                return [];
            }

            return devices;
        }
        finally
        {
            CryptographicOperations.ZeroMemory(plaintext);
        }
    }

    private void SaveDevicesLocked(List<TrustedDeviceRecord> devices)
    {
        byte[] plaintext = TrustedStoreCodec.SerializeDevices(devices);
        try
        {
            byte[] protectedBytes = _protector.Protect(plaintext);
            WriteFileAtomically(_devicesPath, protectedBytes);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(plaintext);
        }
    }

    private HostIdentityKeyPair? LoadIdentityLocked(out StoreCorruptedEventArgs? warning)
    {
        warning = null;
        if (!TryReadProtectedPayload(_identityPath, MaxIdentityFileBytes, out byte[] plaintext, out string? readError))
        {
            if (readError is not null)
                warning = QuarantineCorruptFile(_identityPath, readError);
            return null;
        }

        try
        {
            if (!TrustedStoreCodec.TryDeserializeIdentity(plaintext, out HostIdentityKeyPair? identity, out string parseError))
            {
                warning = QuarantineCorruptFile(_identityPath, parseError);
                return null;
            }

            return identity;
        }
        finally
        {
            CryptographicOperations.ZeroMemory(plaintext);
        }
    }

    private void SaveIdentityLocked(HostIdentityKeyPair identity)
    {
        byte[] plaintext = TrustedStoreCodec.SerializeIdentity(identity);
        try
        {
            byte[] protectedBytes = _protector.Protect(plaintext);
            WriteFileAtomically(_identityPath, protectedBytes);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(plaintext);
        }
    }

    private bool TryReadProtectedPayload(string path, int maxBytes, out byte[] plaintext, out string? errorReason)
    {
        plaintext = [];
        errorReason = null;

        if (!File.Exists(path))
            return false;

        byte[] encrypted;
        try
        {
            var info = new FileInfo(path);
            if (info.Length <= 0 || info.Length > maxBytes)
            {
                errorReason = $"Invalid store file size ({info.Length} bytes).";
                return false;
            }

            encrypted = File.ReadAllBytes(path);
        }
        catch (IOException ex)
        {
            errorReason = $"Failed to read store file: {ex.GetType().Name}";
            return false;
        }

        if (!_protector.TryUnprotect(encrypted, out plaintext))
        {
            errorReason = "DPAPI unprotect failed or ciphertext was corrupted.";
            return false;
        }

        return true;
    }

    private StoreCorruptedEventArgs QuarantineCorruptFile(string path, string reason)
    {
        string stamp = _clock.UtcNow.ToString("yyyyMMddHHmmssfff", CultureInfo.InvariantCulture);
        string backupPath = $"{path}.corrupt-{stamp}-{Guid.NewGuid():N}.bak";
        string? movedTo = null;

        try
        {
            if (File.Exists(path))
            {
                File.Move(path, backupPath, overwrite: false);
                movedTo = backupPath;
            }
        }
        catch (IOException)
        {
            movedTo = null;
        }

        return new StoreCorruptedEventArgs(path, movedTo, reason);
    }

    private static void WriteFileAtomically(string targetPath, byte[] data)
    {
        string? dir = Path.GetDirectoryName(targetPath);
        if (!string.IsNullOrEmpty(dir))
            Directory.CreateDirectory(dir);

        string tempPath = $"{targetPath}.{Guid.NewGuid():N}.tmp";
        try
        {
            using (var fs = new FileStream(
                       tempPath,
                       FileMode.CreateNew,
                       FileAccess.Write,
                       FileShare.None,
                       bufferSize: 4096,
                       FileOptions.WriteThrough))
            {
                fs.Write(data, 0, data.Length);
                fs.Flush(flushToDisk: true);
            }

            File.Move(tempPath, targetPath, overwrite: true);
        }
        catch
        {
            try
            {
                if (File.Exists(tempPath))
                    File.Delete(tempPath);
            }
            catch (IOException)
            {
            }

            throw;
        }
    }

    private void RaiseCorruptionWarning(StoreCorruptedEventArgs? warning)
    {
        if (warning is not null)
            StoreCorrupted?.Invoke(this, warning);
    }
}
