using Microsoft.Win32;

namespace PhantomPad.Windows.Settings;

public interface IStartupRegistration
{
    bool IsEnabled();
    void SetEnabled(bool enabled, string executablePath);
}

public sealed class WindowsStartupRegistration : IStartupRegistration
{
    private const string RunKeyPath = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string ValueName = "PhantomPad";

    public bool IsEnabled()
    {
        try
        {
            using RegistryKey? key = Registry.CurrentUser.OpenSubKey(RunKeyPath, writable: false);
            return key?.GetValue(ValueName) is string value && !string.IsNullOrWhiteSpace(value);
        }
        catch (Exception)
        {
            return false;
        }
    }

    public void SetEnabled(bool enabled, string executablePath)
    {
        if (enabled)
            ArgumentException.ThrowIfNullOrWhiteSpace(executablePath);

        using RegistryKey? key = Registry.CurrentUser.OpenSubKey(RunKeyPath, writable: true)
            ?? Registry.CurrentUser.CreateSubKey(RunKeyPath, writable: true);

        if (key is null)
            return;

        if (enabled)
        {
            string trimmed = executablePath.Trim();
            string quoted = trimmed.StartsWith('"') ? trimmed : $"\"{trimmed}\"";
            key.SetValue(ValueName, quoted, RegistryValueKind.String);
        }
        else
        {
            key.DeleteValue(ValueName, throwOnMissingValue: false);
        }
    }
}
