using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.Versioning;
using System.Text;
using PhantomPad.Core.Transport;
using PhantomPad.Windows.Settings;

namespace PhantomPad.Windows.Network;

public enum ElevatedTask
{
    SetPrivate = 1,
    AddFirewall = 2,
    RemoveFirewall = 3,
}

public sealed record ProcessCommandSpec(
    string FileName,
    string Arguments,
    string Verb = "",
    bool UseShellExecute = false);

public sealed record CommandExecutionResult(
    int ExitCode,
    string StandardOutput = "",
    string StandardError = "");

public interface ICommandExecutor
{
    int Run(ProcessCommandSpec command, bool waitForExit = true);

    CommandExecutionResult RunCapture(ProcessCommandSpec command) =>
        new(Run(command, waitForExit: true));
}

public sealed class SystemCommandExecutor : ICommandExecutor
{
    public static SystemCommandExecutor Instance { get; } = new();

    public int Run(ProcessCommandSpec command, bool waitForExit = true)
    {
        ArgumentNullException.ThrowIfNull(command);

        var psi = new ProcessStartInfo
        {
            FileName = command.FileName,
            Arguments = command.Arguments,
            UseShellExecute = command.UseShellExecute,
            CreateNoWindow = !command.UseShellExecute,
        };

        if (!string.IsNullOrEmpty(command.Verb))
            psi.Verb = command.Verb;

        using Process? process = Process.Start(psi);
        if (process is null)
            return -1;

        if (!waitForExit)
            return 0;

        process.WaitForExit();
        return process.ExitCode;
    }

    public CommandExecutionResult RunCapture(ProcessCommandSpec command)
    {
        ArgumentNullException.ThrowIfNull(command);

        if (command.UseShellExecute)
            return new CommandExecutionResult(Run(command, waitForExit: true));

        var psi = new ProcessStartInfo
        {
            FileName = command.FileName,
            Arguments = command.Arguments,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };

        if (!string.IsNullOrEmpty(command.Verb))
            psi.Verb = command.Verb;

        using Process? process = Process.Start(psi);
        if (process is null)
            return new CommandExecutionResult(-1);

        Task<string> stdoutTask = process.StandardOutput.ReadToEndAsync();
        Task<string> stderrTask = process.StandardError.ReadToEndAsync();
        process.WaitForExit();
        return new CommandExecutionResult(
            process.ExitCode,
            stdoutTask.GetAwaiter().GetResult(),
            stderrTask.GetAwaiter().GetResult());
    }
}

public static class NetworkRemediation
{
    public const string FirewallRuleName = "PhantomPad";
    public const string TaskArgSetPrivate = "--task=set-private";
    public const string TaskArgAddFirewall = "--task=add-firewall";
    public const string TaskArgRemoveFirewall = "--task=remove-firewall";

    public static bool TryParseTaskArgs(string[]? args, out ElevatedTask task)
    {
        task = default;
        if (args is null || args.Length != 1)
            return false;

        switch (args[0])
        {
            case TaskArgSetPrivate:
                task = ElevatedTask.SetPrivate;
                return true;
            case TaskArgAddFirewall:
                task = ElevatedTask.AddFirewall;
                return true;
            case TaskArgRemoveFirewall:
                task = ElevatedTask.RemoveFirewall;
                return true;
            default:
                return false;
        }
    }

    public static bool TryGetTaskArgument(ElevatedTask task, out string argument)
    {
        switch (task)
        {
            case ElevatedTask.SetPrivate:
                argument = TaskArgSetPrivate;
                return true;
            case ElevatedTask.AddFirewall:
                argument = TaskArgAddFirewall;
                return true;
            case ElevatedTask.RemoveFirewall:
                argument = TaskArgRemoveFirewall;
                return true;
            default:
                argument = string.Empty;
                return false;
        }
    }

    public static bool IsValidExecutablePath(string? executablePath)
    {
        if (string.IsNullOrWhiteSpace(executablePath))
            return false;

        if (!Path.IsPathRooted(executablePath))
            return false;

        if (executablePath.StartsWith(@"\\", StringComparison.Ordinal) ||
            executablePath.StartsWith("//", StringComparison.Ordinal))
            return false;

        for (int i = 0; i < executablePath.Length; i++)
        {
            char c = executablePath[i];
            if (c == '"' || char.IsControl(c))
                return false;
        }

        return true;
    }

    public static bool TryBuildElevationCommand(string? executablePath, ElevatedTask task, out ProcessCommandSpec spec)
    {
        spec = null!;
        if (!IsValidExecutablePath(executablePath) || !TryGetTaskArgument(task, out string taskArg))
            return false;

        spec = new ProcessCommandSpec(
            FileName: executablePath!,
            Arguments: taskArg,
            Verb: "runas",
            UseShellExecute: true);
        return true;
    }

    public static bool TryBuildAddFirewallCommand(string? executablePath, int port, out ProcessCommandSpec spec)
    {
        spec = null!;
        if (!IsValidExecutablePath(executablePath) || port is < 1 or > 65535)
            return false;

        string args = $"advfirewall firewall add rule name=\"{FirewallRuleName}\" dir=in action=allow program=\"{executablePath}\" protocol=UDP localport={port} profile=Private remoteip=LocalSubnet";
        spec = new ProcessCommandSpec("netsh.exe", args);
        return true;
    }

    public static ProcessCommandSpec BuildRemoveFirewallCommand()
    {
        string args = $"advfirewall firewall delete rule name=\"{FirewallRuleName}\" dir=in protocol=UDP";
        return new ProcessCommandSpec("netsh.exe", args);
    }

    public static ProcessCommandSpec BuildShowFirewallCommand()
    {
        string args = $"advfirewall firewall show rule name=\"{FirewallRuleName}\"";
        return new ProcessCommandSpec("netsh.exe", args);
    }

    public static bool CheckFirewallRuleExists(ICommandExecutor? executor = null)
    {
        try
        {
            ICommandExecutor runner = executor ?? SystemCommandExecutor.Instance;
            CommandExecutionResult result = runner.RunCapture(BuildShowFirewallCommand());
            if (result.ExitCode != 0)
                return false;

            return result.StandardOutput.Contains(FirewallRuleName, StringComparison.OrdinalIgnoreCase) &&
                   !result.StandardOutput.Contains("No rules match", StringComparison.OrdinalIgnoreCase);
        }
        catch
        {
            return false;
        }
    }

    public static bool TryBuildSetPrivateCommand(IReadOnlyList<int>? interfaceIndices, out ProcessCommandSpec spec)
    {
        spec = null!;
        if (interfaceIndices is null || interfaceIndices.Count == 0)
            return false;

        var sb = new StringBuilder();
        for (int i = 0; i < interfaceIndices.Count; i++)
        {
            int idx = interfaceIndices[i];
            if (idx <= 0)
                return false;

            if (i > 0)
                sb.Append(',');
            sb.Append(idx);
        }

        string psCommand = $"$ErrorActionPreference = 'Stop'; Set-NetConnectionProfile -InterfaceIndex {sb} -NetworkCategory Private -ErrorAction Stop";
        string args = $"-NoProfile -NonInteractive -ExecutionPolicy Bypass -Command \"{psCommand}\"";
        spec = new ProcessCommandSpec("powershell.exe", args);
        return true;
    }

    public static ProcessCommandSpec BuildShowWifiPowerSettingsCommand() =>
        new("control.exe", "/name Microsoft.PowerOptions /page pagePlanSettings");
}

[SupportedOSPlatform("windows")]
public static class ElevatedTaskRunner
{
    public const int ExitSuccess = 0;
    public const int ExitFailure = 1;
    public const int ExitInvalidArgs = 2;
    public const int ExitNoOp = 3;

    public static int RunCli(
        string[]? args,
        ICommandExecutor? executor = null,
        Func<ushort>? getPort = null,
        Func<IReadOnlyList<int>>? getPublicInterfaceIndices = null,
        string? executablePath = null,
        string? expectedProcessPath = null)
    {
        if (!NetworkRemediation.TryParseTaskArgs(args, out ElevatedTask task))
            return ExitInvalidArgs;

        try
        {
            ICommandExecutor runner = executor ?? SystemCommandExecutor.Instance;

            switch (task)
            {
                case ElevatedTask.SetPrivate:
                {
                    IReadOnlyList<int> indices = (getPublicInterfaceIndices ?? GetActivePublicInterfaceIndices)();
                    if (indices.Count == 0)
                        return ExitNoOp;

                    if (!NetworkRemediation.TryBuildSetPrivateCommand(indices, out ProcessCommandSpec cmd))
                        return ExitFailure;

                    return runner.Run(cmd, waitForExit: true) == 0 ? ExitSuccess : ExitFailure;
                }
                case ElevatedTask.AddFirewall:
                {
                    string processPath = expectedProcessPath ?? Environment.ProcessPath ?? string.Empty;
                    string exe = executablePath ?? processPath;
                    if (!NetworkRemediation.IsValidExecutablePath(exe) ||
                        !NetworkRemediation.IsValidExecutablePath(processPath) ||
                        !string.Equals(Path.GetFullPath(exe), Path.GetFullPath(processPath), StringComparison.OrdinalIgnoreCase))
                    {
                        return ExitFailure;
                    }

                    ushort port = (getPort ?? (() => new HostSettingsStore().Load().Port))();
                    if (!NetworkRemediation.TryBuildAddFirewallCommand(exe, port, out ProcessCommandSpec addCmd))
                        return ExitFailure;

                    ProcessCommandSpec removeCmd = NetworkRemediation.BuildRemoveFirewallCommand();
                    _ = runner.Run(removeCmd, waitForExit: true);
                    return runner.Run(addCmd, waitForExit: true) == 0 ? ExitSuccess : ExitFailure;
                }
                case ElevatedTask.RemoveFirewall:
                {
                    ProcessCommandSpec removeCmd = NetworkRemediation.BuildRemoveFirewallCommand();
                    CommandExecutionResult result = runner.RunCapture(removeCmd);
                    if (result.ExitCode == 0 || IsNoMatchingFirewallRule(result))
                        return ExitSuccess;

                    return ExitFailure;
                }
                default:
                    return ExitInvalidArgs;
            }
        }
        catch
        {
            return ExitFailure;
        }
    }

    private static bool IsNoMatchingFirewallRule(CommandExecutionResult result) =>
        result.StandardOutput.Contains("No rules match", StringComparison.OrdinalIgnoreCase) ||
        result.StandardError.Contains("No rules match", StringComparison.OrdinalIgnoreCase);

    public static IReadOnlyList<int> GetActivePublicInterfaceIndices()
    {
        IReadOnlyList<NetworkAdapterInfo> adapters = NetworkInfo.GetAdapters();
        var indices = new List<int>();
        for (int i = 0; i < adapters.Count; i++)
        {
            NetworkAdapterInfo a = adapters[i];
            if (a.IsUp && a.InterfaceIndex > 0 && a.Category == NetworkCategory.Public)
                indices.Add(a.InterfaceIndex);
        }

        return indices;
    }

    public static bool IsUacCancelled(Win32Exception ex) => ex.NativeErrorCode == 1223;
}
