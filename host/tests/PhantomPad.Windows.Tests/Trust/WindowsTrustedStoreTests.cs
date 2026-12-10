using System.Security.Cryptography;
using PhantomPad.Core.Session;
using PhantomPad.Core.Time;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Trust;
using Torann;
using Xunit;

namespace PhantomPad.Windows.Tests.Trust;

public sealed class WindowsTrustedStoreTests : IDisposable
{
    private readonly string _tempDir;
    private readonly FakeClock _clock;
    private readonly FakeDataProtector _protector;

    public WindowsTrustedStoreTests()
    {
        _tempDir = Path.Combine(Path.GetTempPath(), "PhantomPadTrustTests", Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(_tempDir);
        _clock = new FakeClock(new DateTimeOffset(2026, 12, 11, 3, 15, 0, TimeSpan.Zero));
        _protector = new FakeDataProtector();
    }

    public void Dispose()
    {
        if (Directory.Exists(_tempDir))
            Directory.Delete(_tempDir, recursive: true);
    }

    [Fact]
    public void SaveAndLoadDevices_RoundTripsAllFieldsAcrossStoreInstances()
    {
        using KeyPair phone1 = SecureSession.GenerateStaticKeyPair();
        using KeyPair phone2 = SecureSession.GenerateStaticKeyPair();
        DateTimeOffset t0 = _clock.UtcNow;
        DateTimeOffset t1 = t0.AddMinutes(5);

        var writer = CreateStore();
        writer.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel 9", phone1.PublicKey, t0, t0, revoked: false));
        writer.SaveDevice(new TrustedDeviceRecord("dev-2", "Galaxy S24", phone2.PublicKey, t0, t1, revoked: true));

        // Upsert dev-1 with updated lastSeen and name
        writer.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel 9 Pro", phone1.PublicKey, t0, t1, revoked: false));

        var reader = CreateStore();
        IReadOnlyList<TrustedDeviceRecord> all = reader.GetDevices();
        Assert.Equal(2, all.Count);

        Assert.True(reader.TryGetDevice("dev-1", out TrustedDeviceRecord? loaded1));
        Assert.NotNull(loaded1);
        Assert.Equal("Pixel 9 Pro", loaded1!.Name);
        Assert.Equal(phone1.PublicKey, loaded1.PublicKey);
        Assert.Equal(t0, loaded1.CreatedAt);
        Assert.Equal(t1, loaded1.LastSeen);
        Assert.False(loaded1.Revoked);

        Assert.True(reader.TryFindDeviceByPublicKey(phone2.PublicKey, out TrustedDeviceRecord? loaded2));
        Assert.NotNull(loaded2);
        Assert.Equal("dev-2", loaded2!.DeviceId);
        Assert.True(loaded2.Revoked);
    }

    [Fact]
    public void HostIdentity_GetOrCreateAndSave_PersistsValidX25519KeyPair()
    {
        var store1 = CreateStore();
        Assert.Null(store1.GetHostIdentity());

        HostIdentityKeyPair created = store1.GetOrCreateHostIdentity();
        Assert.Equal(SecureSession.StaticKeySize, created.PublicKey.Length);
        Assert.Equal(SecureSession.StaticKeySize, created.PrivateKey.Length);

        // Verify valid Torann X25519 keypair
        using KeyPair kp = SecureSession.CreateStaticKeyPair(created.PrivateKey);
        Assert.Equal(created.PublicKey, kp.PublicKey);

        var store2 = CreateStore();
        HostIdentityKeyPair? reloaded = store2.GetHostIdentity();
        Assert.NotNull(reloaded);
        Assert.Equal(created.PublicKey, reloaded!.PublicKey);
        Assert.Equal(created.PrivateKey, reloaded.PrivateKey);

        Assert.True(store2.DeleteHostIdentity());
        Assert.False(store2.DeleteHostIdentity());
        Assert.Null(store2.GetHostIdentity());
    }

    [Fact]
    public void RevokeAndForgetDevice_UpdateAndRemovePersistedRecords()
    {
        using KeyPair phone = SecureSession.GenerateStaticKeyPair();
        DateTimeOffset t0 = _clock.UtcNow;

        var store = CreateStore();
        store.SaveDevice(new TrustedDeviceRecord("dev-a", "Phone A", phone.PublicKey, t0, t0));

        Assert.False(store.RevokeDevice("missing"));
        Assert.True(store.RevokeDevice("dev-a"));

        var reloaded = CreateStore();
        Assert.True(reloaded.TryGetDevice("dev-a", out TrustedDeviceRecord? revokedRecord));
        Assert.True(revokedRecord!.Revoked);

        Assert.False(reloaded.ForgetDevice("missing"));
        Assert.True(reloaded.ForgetDevice("dev-a"));

        var afterForget = CreateStore();
        Assert.Empty(afterForget.GetDevices());
        Assert.False(afterForget.TryGetDevice("dev-a", out _));
    }

    [Fact]
    public void CorruptDevicesFile_IsBackedUp_RaisesWarning_AndRecoversEmpty()
    {
        using KeyPair phone = SecureSession.GenerateStaticKeyPair();
        var store = CreateStore();
        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Phone", phone.PublicKey, _clock.UtcNow, _clock.UtcNow));

        // Corrupt the protected bytes on disk
        byte[] raw = File.ReadAllBytes(store.DevicesFilePath);
        raw[^1] ^= 0xFF;
        File.WriteAllBytes(store.DevicesFilePath, raw);

        var warnings = new List<StoreCorruptedEventArgs>();
        store.StoreCorrupted += (_, e) => warnings.Add(e);

        IReadOnlyList<TrustedDeviceRecord> devices = store.GetDevices();
        Assert.Empty(devices);
        Assert.Single(warnings);
        Assert.Equal(store.DevicesFilePath, warnings[0].FilePath);
        Assert.NotNull(warnings[0].BackupPath);
        Assert.True(File.Exists(warnings[0].BackupPath));
        Assert.False(File.Exists(store.DevicesFilePath));

        // Store remains usable after recovery
        store.SaveDevice(new TrustedDeviceRecord("dev-2", "New Phone", phone.PublicKey, _clock.UtcNow, _clock.UtcNow));
        Assert.Single(store.GetDevices());
    }

    [Fact]
    public void CorruptPayloadInsideValidEnvelope_IsBackedUp_RaisesWarning_AndRecoversEmpty()
    {
        var store = CreateStore();
        File.WriteAllBytes(store.DevicesFilePath, _protector.Protect("not-valid-json"u8));

        var warnings = new List<StoreCorruptedEventArgs>();
        store.StoreCorrupted += (_, e) => warnings.Add(e);

        Assert.Empty(store.GetDevices());
        Assert.Single(warnings);
        Assert.True(File.Exists(warnings[0].BackupPath));
    }

    [Fact]
    public void CorruptIdentityFile_IsBackedUp_RaisesWarning_AndRecovers()
    {
        var store = CreateStore();
        HostIdentityKeyPair original = store.GetOrCreateHostIdentity();

        File.WriteAllBytes(store.IdentityFilePath, [0x01, 0x02, 0x03, 0x04]);

        var warnings = new List<StoreCorruptedEventArgs>();
        store.StoreCorrupted += (_, e) => warnings.Add(e);

        Assert.Null(store.GetHostIdentity());
        Assert.Single(warnings);
        Assert.Equal(store.IdentityFilePath, warnings[0].FilePath);
        Assert.True(File.Exists(warnings[0].BackupPath));

        HostIdentityKeyPair regenerated = store.GetOrCreateHostIdentity();
        Assert.False(regenerated.PublicKey.AsSpan().SequenceEqual(original.PublicKey));
    }

    [Fact]
    public async Task ConcurrentWrites_PreserveAllDevices_AndLeaveNoTempFiles()
    {
        var store = CreateStore();
        const int workerCount = 12;
        var keys = new KeyPair[workerCount];
        for (int i = 0; i < workerCount; i++)
            keys[i] = SecureSession.GenerateStaticKeyPair();

        try
        {
            Task[] tasks = Enumerable.Range(0, workerCount)
                .Select(i => Task.Run(() =>
                {
                    DateTimeOffset now = _clock.UtcNow.AddSeconds(i);
                    store.SaveDevice(new TrustedDeviceRecord($"dev-{i}", $"Phone {i}", keys[i].PublicKey, now, now));
                }))
                .ToArray();

            await Task.WhenAll(tasks);

            IReadOnlyList<TrustedDeviceRecord> loaded = CreateStore().GetDevices();
            Assert.Equal(workerCount, loaded.Count);
            for (int i = 0; i < workerCount; i++)
                Assert.True(loaded.Any(d => d.DeviceId == $"dev-{i}"));

            string[] tempFiles = Directory.GetFiles(_tempDir, "*.tmp");
            Assert.Empty(tempFiles);
        }
        finally
        {
            foreach (KeyPair kp in keys)
                kp.Dispose();
        }
    }

    [Fact]
    public async Task ConcurrentGetOrCreateHostIdentity_ReturnsSingleConsistentKeyPair()
    {
        var store = CreateStore();
        Task<HostIdentityKeyPair>[] tasks = Enumerable.Range(0, 8)
            .Select(_ => Task.Run(() => store.GetOrCreateHostIdentity()))
            .ToArray();

        HostIdentityKeyPair[] results = await Task.WhenAll(tasks);
        byte[] expectedPub = results[0].PublicKey;
        byte[] expectedPriv = results[0].PrivateKey;
        foreach (HostIdentityKeyPair r in results)
        {
            Assert.Equal(expectedPub, r.PublicKey);
            Assert.Equal(expectedPriv, r.PrivateKey);
        }
    }

    private WindowsTrustedStore CreateStore() => new(_tempDir, _protector, _clock);

    private sealed class FakeClock(DateTimeOffset initial) : IClock
    {
        public DateTimeOffset UtcNow { get; set; } = initial;

        public IDisposable Schedule(TimeSpan delay, Action callback) => NoopDisposable.Instance;

        private sealed class NoopDisposable : IDisposable
        {
            public static readonly NoopDisposable Instance = new();
            public void Dispose() { }
        }
    }

    private sealed class FakeDataProtector : IDataProtector
    {
        private static readonly byte[] Magic = "FAKE"u8.ToArray();

        public byte[] Protect(ReadOnlySpan<byte> plaintext)
        {
            byte[] payload = plaintext.ToArray();
            for (int i = 0; i < payload.Length; i++)
                payload[i] ^= 0x5A;

            byte[] tag = SHA256.HashData(plaintext);
            byte[] result = new byte[Magic.Length + tag.Length + payload.Length];
            Magic.CopyTo(result, 0);
            tag.CopyTo(result, Magic.Length);
            payload.CopyTo(result, Magic.Length + tag.Length);
            return result;
        }

        public bool TryUnprotect(ReadOnlySpan<byte> protectedBytes, out byte[] plaintext)
        {
            plaintext = [];
            int headerLen = Magic.Length + 32;
            if (protectedBytes.Length < headerLen || !protectedBytes[..Magic.Length].SequenceEqual(Magic))
                return false;

            ReadOnlySpan<byte> expectedTag = protectedBytes.Slice(Magic.Length, 32);
            byte[] candidate = protectedBytes[headerLen..].ToArray();
            for (int i = 0; i < candidate.Length; i++)
                candidate[i] ^= 0x5A;

            byte[] actualTag = SHA256.HashData(candidate);
            if (!CryptographicOperations.FixedTimeEquals(expectedTag, actualTag))
                return false;

            plaintext = candidate;
            return true;
        }
    }
}
