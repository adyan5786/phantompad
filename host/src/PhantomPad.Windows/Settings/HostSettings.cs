using System.Text.Json;
using System.Text.Json.Serialization;
using PhantomPad.Core;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;

namespace PhantomPad.Windows.Settings;

public sealed record HostSettings
{
    public const int MinPort = 1024;
    public const int MaxPort = 65535;
    public const int MinGraceSec = 0;
    public const int MaxGraceSec = 300;
    public const int MinTapHoldMs = 0;
    public const int MaxTapHoldMs = 500;

    public ushort Port { get; init; } = ProtocolConstants.DefaultUdpPort;
    public string? HostName { get; init; }
    public bool AllowPublic { get; init; }
    public bool StartWithWindows { get; init; }
    public bool StartListening { get; init; } = true;
    public int SuspendGraceSec { get; init; } = (int)PhantomPadDefaults.SuspendGrace.TotalSeconds;
    public int IdleGraceSec { get; init; } = (int)PhantomPadDefaults.IdleGrace.TotalSeconds;
    public int LinkLostGraceSec { get; init; } = (int)PhantomPadDefaults.LinkLostGrace.TotalSeconds;
    public int TapHoldMs { get; init; } = PhantomPadDefaults.TapHoldMs;
    public bool DsuEnabled { get; init; }
    public ushort DsuPort { get; init; } = DsuConstants.DefaultPort;
    public bool PcInputEnabled { get; init; }
    public VirtualControllerType ControllerType { get; init; } = VirtualControllerType.Xbox360;
    public bool GlobalHotkeysEnabled { get; init; }
}

public sealed class HostSettingsStore
{
    public const int MaxSettingsFileBytes = 64 * 1024;
    private const string SettingsFileName = "settings.json";

    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        WriteIndented = true,
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
        Converters = { new JsonStringEnumConverter(JsonNamingPolicy.CamelCase) },
    };

    private readonly string _settingsPath;

    public HostSettingsStore(string? settingsPath = null)
    {
        _settingsPath = string.IsNullOrWhiteSpace(settingsPath)
            ? GetDefaultSettingsPath()
            : settingsPath;
    }

    public string SettingsPath => _settingsPath;

    public static string GetDefaultSettingsPath()
    {
        string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (string.IsNullOrWhiteSpace(localAppData))
            localAppData = AppContext.BaseDirectory;

        return Path.Combine(localAppData, "PhantomPad", SettingsFileName);
    }

    public HostSettings Load()
    {
        try
        {
            var info = new FileInfo(_settingsPath);
            if (!info.Exists || info.Length <= 0 || info.Length > MaxSettingsFileBytes)
                return new HostSettings();

            string json = File.ReadAllText(_settingsPath);
            HostSettings? parsed = JsonSerializer.Deserialize<HostSettings>(json, JsonOptions);
            if (parsed is null)
                return new HostSettings();

            return Normalize(parsed);
        }
        catch (Exception)
        {
            return new HostSettings();
        }
    }

    public bool TrySave(HostSettings settings)
    {
        ArgumentNullException.ThrowIfNull(settings);

        try
        {
            HostSettings normalized = Normalize(settings);
            string? directory = Path.GetDirectoryName(_settingsPath);
            if (!string.IsNullOrEmpty(directory))
                Directory.CreateDirectory(directory);

            string json = JsonSerializer.Serialize(normalized, JsonOptions);
            string tempPath = _settingsPath + ".tmp";
            File.WriteAllText(tempPath, json);
            File.Move(tempPath, _settingsPath, overwrite: true);
            return true;
        }
        catch (Exception)
        {
            return false;
        }
    }

    private static HostSettings Normalize(HostSettings settings)
    {
        ushort port = settings.Port == 0 ? ProtocolConstants.DefaultUdpPort : settings.Port;
        string? hostName = string.IsNullOrWhiteSpace(settings.HostName) ? null : settings.HostName.Trim();
        int suspendGraceSec = Math.Clamp(settings.SuspendGraceSec, HostSettings.MinGraceSec, HostSettings.MaxGraceSec);
        int idleGraceSec = Math.Clamp(settings.IdleGraceSec, HostSettings.MinGraceSec, HostSettings.MaxGraceSec);
        int linkLostGraceSec = Math.Clamp(settings.LinkLostGraceSec, HostSettings.MinGraceSec, HostSettings.MaxGraceSec);
        int tapHoldMs = Math.Clamp(settings.TapHoldMs, HostSettings.MinTapHoldMs, HostSettings.MaxTapHoldMs);
        ushort dsuPort = settings.DsuPort == 0 ? DsuConstants.DefaultPort : settings.DsuPort;
        VirtualControllerType controllerType = Enum.IsDefined(settings.ControllerType)
            ? settings.ControllerType
            : VirtualControllerType.Xbox360;

        return settings with
        {
            Port = port,
            HostName = hostName,
            SuspendGraceSec = suspendGraceSec,
            IdleGraceSec = idleGraceSec,
            LinkLostGraceSec = linkLostGraceSec,
            TapHoldMs = tapHoldMs,
            DsuPort = dsuPort,
            ControllerType = controllerType,
        };
    }
}
