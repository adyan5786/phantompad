using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Windows.Settings;
using Xunit;

namespace PhantomPad.Windows.Tests.Settings;

public sealed class HostSettingsStoreTests : IDisposable
{
    private readonly string _tempDir;

    public HostSettingsStoreTests()
    {
        _tempDir = Path.Combine(Path.GetTempPath(), "PhantomPadSettingsTests_" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(_tempDir);
    }

    public void Dispose()
    {
        if (Directory.Exists(_tempDir))
            Directory.Delete(_tempDir, recursive: true);
    }

    [Fact]
    public void Load_WhenFileMissing_ReturnsDefaults()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "missing.json"));
        HostSettings settings = store.Load();

        Assert.Equal(ProtocolConstants.DefaultUdpPort, settings.Port);
        Assert.Null(settings.HostName);
        Assert.False(settings.AllowPublic);
        Assert.False(settings.StartWithWindows);
        Assert.True(settings.StartListening);
        Assert.False(settings.DsuEnabled);
        Assert.Equal(DsuConstants.DefaultPort, settings.DsuPort);
        Assert.False(settings.PcInputEnabled);
        Assert.Equal(VirtualControllerType.Xbox360, settings.ControllerType);
        Assert.False(settings.GlobalHotkeysEnabled);
    }

    [Fact]
    public void TrySaveAndLoad_RoundTripsNormalizedSettings()
    {
        string path = Path.Combine(_tempDir, "settings.json");
        var store = new HostSettingsStore(path);

        var input = new HostSettings
        {
            Port = 46000,
            HostName = "  LivingRoomPC  ",
            AllowPublic = true,
            StartWithWindows = true,
            StartListening = false,
            DsuEnabled = true,
            DsuPort = 26761,
            PcInputEnabled = true,
            ControllerType = VirtualControllerType.DualShock4,
            GlobalHotkeysEnabled = true,
        };

        Assert.True(store.TrySave(input));
        HostSettings loaded = store.Load();

        Assert.Equal((ushort)46000, loaded.Port);
        Assert.Equal("LivingRoomPC", loaded.HostName);
        Assert.True(loaded.AllowPublic);
        Assert.True(loaded.StartWithWindows);
        Assert.False(loaded.StartListening);
        Assert.True(loaded.DsuEnabled);
        Assert.Equal((ushort)26761, loaded.DsuPort);
        Assert.True(loaded.PcInputEnabled);
        Assert.Equal(VirtualControllerType.DualShock4, loaded.ControllerType);
        Assert.True(loaded.GlobalHotkeysEnabled);
    }

    [Fact]
    public void Load_WhenCorruptOrOversized_ReturnsDefaultsWithoutThrowing()
    {
        string corruptPath = Path.Combine(_tempDir, "corrupt.json");
        File.WriteAllText(corruptPath, "{not valid json");
        Assert.Equal(ProtocolConstants.DefaultUdpPort, new HostSettingsStore(corruptPath).Load().Port);

        string hugePath = Path.Combine(_tempDir, "huge.json");
        File.WriteAllText(hugePath, new string(' ', HostSettingsStore.MaxSettingsFileBytes + 16));
        Assert.Equal(ProtocolConstants.DefaultUdpPort, new HostSettingsStore(hugePath).Load().Port);
    }

    [Fact]
    public void Load_WhenPortIsZero_NormalizesToDefaultPort()
    {
        string path = Path.Combine(_tempDir, "zero-port.json");
        File.WriteAllText(path, """{"port": 0, "dsuPort": 0, "startListening": false}""");

        HostSettings loaded = new HostSettingsStore(path).Load();
        Assert.Equal(ProtocolConstants.DefaultUdpPort, loaded.Port);
        Assert.Equal(DsuConstants.DefaultPort, loaded.DsuPort);
        Assert.False(loaded.StartListening);
    }

    [Fact]
    public void Load_WhenV1JsonMissingControllerType_DefaultsToXbox360()
    {
        string path = Path.Combine(_tempDir, "v1.json");
        File.WriteAllText(path, """{"port": 45821, "allowPublic": false, "startListening": true, "dsuEnabled": true, "dsuPort": 26760}""");

        HostSettings loaded = new HostSettingsStore(path).Load();
        Assert.Equal(VirtualControllerType.Xbox360, loaded.ControllerType);
        Assert.True(loaded.DsuEnabled);
        Assert.False(loaded.GlobalHotkeysEnabled);
    }
}
