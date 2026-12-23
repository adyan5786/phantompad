using System.ComponentModel;
using PhantomPad.App;
using PhantomPad.App.ViewModels;
using PhantomPad.Core.Transport;
using PhantomPad.Windows.Network;
using Xunit;

namespace PhantomPad.Windows.Tests.Network;

public sealed class NetworkRemediationTests
{
    private const string SampleExe = @"C:\Program Files\PhantomPad\PhantomPad.App.exe";

    [Theory]
    [InlineData("--task=set-private", ElevatedTask.SetPrivate)]
    [InlineData("--task=add-firewall", ElevatedTask.AddFirewall)]
    [InlineData("--task=remove-firewall", ElevatedTask.RemoveFirewall)]
    public void TryParseTaskArgs_AcceptsOnlyExactWhitelistedTasks(string arg, ElevatedTask expected)
    {
        bool ok = NetworkRemediation.TryParseTaskArgs([arg], out ElevatedTask actual);

        Assert.True(ok);
        Assert.Equal(expected, actual);
    }

    public static TheoryData<string[]> InvalidTaskArgs =>
    [
        [],
        ["--task=set-private", "--extra"],
        ["--task", "set-private"],
        ["--task=disable-firewall"],
        ["--task=set-private & calc.exe"],
        ["--TASK=set-private"],
        ["--listen"],
    ];

    [Theory]
    [MemberData(nameof(InvalidTaskArgs))]
    public void TryParseTaskArgs_AndRunCli_RejectNonWhitelistedOrExtraArgs(string[] args)
    {
        var executor = new RecordingExecutor();

        Assert.False(NetworkRemediation.TryParseTaskArgs(args, out _));
        int exitCode = ElevatedTaskRunner.RunCli(args, executor);

        Assert.Equal(ElevatedTaskRunner.ExitInvalidArgs, exitCode);
        Assert.Empty(executor.Commands);
    }

    [Theory]
    [InlineData(ElevatedTask.SetPrivate, "--task=set-private")]
    [InlineData(ElevatedTask.AddFirewall, "--task=add-firewall")]
    [InlineData(ElevatedTask.RemoveFirewall, "--task=remove-firewall")]
    public void TryBuildElevationCommand_UsesRunAsAndWhitelistedTaskOnly(ElevatedTask task, string expectedArg)
    {
        bool ok = NetworkRemediation.TryBuildElevationCommand(SampleExe, task, out ProcessCommandSpec spec);

        Assert.True(ok);
        Assert.Equal(SampleExe, spec.FileName);
        Assert.Equal(expectedArg, spec.Arguments);
        Assert.Equal("runas", spec.Verb);
        Assert.True(spec.UseShellExecute);
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("relative.exe")]
    [InlineData("C:\\bad\"path\\app.exe")]
    [InlineData("C:\\bad\npath\\app.exe")]
    [InlineData(@"\\server\share\PhantomPad.App.exe")]
    [InlineData("//server/share/PhantomPad.App.exe")]
    public void TryBuildElevationAndFirewallCommands_RejectUnsafeExecutablePaths(string? badExe)
    {
        Assert.False(NetworkRemediation.TryBuildElevationCommand(badExe, ElevatedTask.AddFirewall, out _));
        Assert.False(NetworkRemediation.TryBuildAddFirewallCommand(badExe, 55110, out _));
    }

    [Fact]
    public void TryBuildAddFirewallCommand_ProducesExactScopedNetshArguments()
    {
        bool ok = NetworkRemediation.TryBuildAddFirewallCommand(SampleExe, 55110, out ProcessCommandSpec spec);

        Assert.True(ok);
        Assert.Equal("netsh.exe", spec.FileName);
        Assert.Equal(
            $"advfirewall firewall add rule name=\"PhantomPad\" dir=in action=allow program=\"{SampleExe}\" protocol=UDP localport=55110 profile=Private remoteip=LocalSubnet",
            spec.Arguments);
        Assert.False(spec.UseShellExecute);
        Assert.Equal(string.Empty, spec.Verb);
    }

    [Theory]
    [InlineData(0)]
    [InlineData(-1)]
    [InlineData(65536)]
    public void TryBuildAddFirewallCommand_RejectsInvalidPorts(int badPort)
    {
        Assert.False(NetworkRemediation.TryBuildAddFirewallCommand(SampleExe, badPort, out _));
    }

    [Fact]
    public void BuildRemoveFirewallCommand_ProducesExactNetshDeleteArguments()
    {
        ProcessCommandSpec spec = NetworkRemediation.BuildRemoveFirewallCommand();

        Assert.Equal("netsh.exe", spec.FileName);
        Assert.Equal("advfirewall firewall delete rule name=\"PhantomPad\" dir=in protocol=UDP", spec.Arguments);
    }

    [Fact]
    public void TryBuildSetPrivateCommand_ProducesExactPowerShellArguments_AndRejectsInvalidIndices()
    {
        bool ok = NetworkRemediation.TryBuildSetPrivateCommand([4, 9], out ProcessCommandSpec spec);

        Assert.True(ok);
        Assert.Equal("powershell.exe", spec.FileName);
        Assert.Equal(
            "-NoProfile -NonInteractive -ExecutionPolicy Bypass -Command \"$ErrorActionPreference = 'Stop'; Set-NetConnectionProfile -InterfaceIndex 4,9 -NetworkCategory Private -ErrorAction Stop\"",
            spec.Arguments);

        Assert.False(NetworkRemediation.TryBuildSetPrivateCommand(null, out _));
        Assert.False(NetworkRemediation.TryBuildSetPrivateCommand([], out _));
        Assert.False(NetworkRemediation.TryBuildSetPrivateCommand([0], out _));
        Assert.False(NetworkRemediation.TryBuildSetPrivateCommand([4, -1], out _));
    }

    [Fact]
    public void BuildShowWifiPowerSettingsCommand_ProducesExactControlPanelSpec()
    {
        ProcessCommandSpec spec = NetworkRemediation.BuildShowWifiPowerSettingsCommand();

        Assert.Equal("control.exe", spec.FileName);
        Assert.Equal("/name Microsoft.PowerOptions /page pagePlanSettings", spec.Arguments);
    }

    [Fact]
    public void CheckFirewallRuleExists_ReturnsTrueOnlyWhenRulePresentAndNoError()
    {
        var present = new RecordingExecutor(captureResults: [new CommandExecutionResult(0, "\r\nRule Name:                            PhantomPad\r\nEnabled:                              Yes\r\n")]);
        Assert.True(NetworkRemediation.CheckFirewallRuleExists(present));
        Assert.Equal("netsh.exe", present.Commands[0].Spec.FileName);
        Assert.Equal("advfirewall firewall show rule name=\"PhantomPad\"", present.Commands[0].Spec.Arguments);

        var missing = new RecordingExecutor(captureResults: [new CommandExecutionResult(1, "No rules match the specified criteria.\r\n")]);
        Assert.False(NetworkRemediation.CheckFirewallRuleExists(missing));
    }

    [Fact]
    public void ElevatedTaskRunner_AddFirewall_RemovesOldRuleThenAddsScopedRule()
    {
        var executor = new RecordingExecutor([1, 0]);

        int exitCode = ElevatedTaskRunner.RunCli(
            ["--task=add-firewall"],
            executor,
            getPort: () => 55110,
            executablePath: SampleExe,
            expectedProcessPath: SampleExe);

        Assert.Equal(ElevatedTaskRunner.ExitSuccess, exitCode);
        Assert.Equal(2, executor.Commands.Count);
        Assert.Equal("netsh.exe", executor.Commands[0].Spec.FileName);
        Assert.Contains("delete rule name=\"PhantomPad\"", executor.Commands[0].Spec.Arguments, StringComparison.Ordinal);
        Assert.Equal("netsh.exe", executor.Commands[1].Spec.FileName);
        Assert.Equal(
            $"advfirewall firewall add rule name=\"PhantomPad\" dir=in action=allow program=\"{SampleExe}\" protocol=UDP localport=55110 profile=Private remoteip=LocalSubnet",
            executor.Commands[1].Spec.Arguments);
    }

    [Fact]
    public void ElevatedTaskRunner_AddFirewall_RejectsMismatchedProcessPath()
    {
        var executor = new RecordingExecutor([1, 0]);

        int exitCode = ElevatedTaskRunner.RunCli(
            ["--task=add-firewall"],
            executor,
            getPort: () => 55110,
            executablePath: SampleExe,
            expectedProcessPath: @"C:\Other\Different.exe");

        Assert.Equal(ElevatedTaskRunner.ExitFailure, exitCode);
        Assert.Empty(executor.Commands);
    }

    [Fact]
    public void ElevatedTaskRunner_SetPrivate_SkipsExecutionWhenNoPublicAdapters()
    {
        var executor = new RecordingExecutor();

        int exitCode = ElevatedTaskRunner.RunCli(
            ["--task=set-private"],
            executor,
            getPublicInterfaceIndices: () => []);

        Assert.Equal(ElevatedTaskRunner.ExitNoOp, exitCode);
        Assert.Empty(executor.Commands);
    }

    [Fact]
    public void ElevatedTaskRunner_RemoveFirewall_TreatsNoMatchingRuleAsSuccess_AndRealErrorsAsFailure()
    {
        var noMatchExecutor = new RecordingExecutor(captureResults: [new CommandExecutionResult(1, "No rules match the specified criteria.\r\n")]);
        int noMatchExit = ElevatedTaskRunner.RunCli(["--task=remove-firewall"], noMatchExecutor);
        Assert.Equal(ElevatedTaskRunner.ExitSuccess, noMatchExit);

        var errorExecutor = new RecordingExecutor(captureResults: [new CommandExecutionResult(1, StandardError: "Access is denied.")]);
        int errorExit = ElevatedTaskRunner.RunCli(["--task=remove-firewall"], errorExecutor);
        Assert.Equal(ElevatedTaskRunner.ExitFailure, errorExit);
    }

    [Fact]
    public void ElevatedTaskRunner_RunCli_ReturnsExitFailureWhenTaskThrows()
    {
        int portThrowExit = ElevatedTaskRunner.RunCli(
            ["--task=add-firewall"],
            new RecordingExecutor(),
            getPort: () => throw new InvalidOperationException("settings load failed"),
            executablePath: SampleExe);

        int executorThrowExit = ElevatedTaskRunner.RunCli(
            ["--task=set-private"],
            new ThrowingUacCancelExecutor(),
            getPublicInterfaceIndices: () => [7]);

        Assert.Equal(ElevatedTaskRunner.ExitFailure, portThrowExit);
        Assert.Equal(ElevatedTaskRunner.ExitFailure, executorThrowExit);
    }

    [Fact]
    public void ElevatedTaskRunner_SetPrivate_RunsPowerShellForActivePublicAdapters()
    {
        var executor = new RecordingExecutor([0]);

        int exitCode = ElevatedTaskRunner.RunCli(
            ["--task=set-private"],
            executor,
            getPublicInterfaceIndices: () => [7, 12]);

        Assert.Equal(ElevatedTaskRunner.ExitSuccess, exitCode);
        Assert.Single(executor.Commands);
        Assert.Equal("powershell.exe", executor.Commands[0].Spec.FileName);
        Assert.Contains("-InterfaceIndex 7,12 -NetworkCategory Private", executor.Commands[0].Spec.Arguments, StringComparison.Ordinal);
    }

    [Fact]
    public void NetworkCheckViewModel_FormatsPlainLanguageAndRunsRemediationActions()
    {
        var check = new NetworkCheckResult(
            [
                new NetworkAdapterInfo(7, "{id}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.50", NetworkAdapterType.Wifi, NetworkCategory.Public, true),
            ],
            WifiPowerSaveState.PowerSavingEnabled,
            WifiBand.Band24GHz,
            [
                "Active network profile is Public. Switch Windows network profile to Private (or enable Allow Public Networks) so packets are not blocked.",
                "Wi-Fi adapter power saving is enabled. Disable power saving for lower input latency jitter.",
                "Wi-Fi is connected on 2.4 GHz. Switch to 5 GHz, Ethernet, or USB tether if you experience interference.",
            ]);

        var executor = new RecordingExecutor([0, 0, 0]);
        var vm = new NetworkCheckViewModel(() => check, executor, SampleExe, checkFirewallRule: () => false);

        vm.Refresh();
        Assert.True(vm.HasWarnings);
        Assert.Equal(1, vm.IssueCount);
        Assert.Equal("1 adapter needs a fix.", vm.HeadlineText);
        Assert.Contains("Public (blocks local discovery/packets)", vm.SummaryText, StringComparison.Ordinal);
        Assert.Contains("Power saving enabled", vm.SummaryText, StringComparison.Ordinal);
        Assert.Contains("2.4 GHz", vm.SummaryText, StringComparison.Ordinal);

        vm.MarkNetworkPrivate();
        vm.CreateFirewallRule();
        vm.ShowWifiPowerSettings();

        Assert.Equal(3, executor.Commands.Count);
        Assert.Equal("--task=set-private", executor.Commands[0].Spec.Arguments);
        Assert.Equal("runas", executor.Commands[0].Spec.Verb);
        Assert.Equal("--task=add-firewall", executor.Commands[1].Spec.Arguments);
        Assert.Equal("runas", executor.Commands[1].Spec.Verb);
        Assert.Equal("control.exe", executor.Commands[2].Spec.FileName);
        Assert.False(executor.Commands[2].WaitForExit);
    }

    [Fact]
    public void NetworkCheckViewModel_HandlesUacCancellationGracefully()
    {
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);
        var executor = new ThrowingUacCancelExecutor();
        var vm = new NetworkCheckViewModel(() => check, executor, SampleExe, checkFirewallRule: () => false);

        vm.MarkNetworkPrivate();

        Assert.True(vm.FeedbackIsError);
        Assert.Contains("cancelled", vm.FeedbackMessage, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public void NetworkCheckViewModel_DisplaysNoOpMessageWhenNoPublicNetworkFound()
    {
        var check = new NetworkCheckResult([], WifiPowerSaveState.MaximumPerformance, WifiBand.Band5GHz, []);
        var executor = new RecordingExecutor([ElevatedTaskRunner.ExitNoOp]);
        var vm = new NetworkCheckViewModel(() => check, executor, SampleExe, checkFirewallRule: () => false);

        vm.MarkNetworkPrivate();

        Assert.False(vm.FeedbackIsError);
        Assert.Equal("No active Public network found.", vm.FeedbackMessage);
    }

    [Fact]
    public void NetworkCheckViewModel_CatchesRefreshExceptionAfterAction()
    {
        var executor = new RecordingExecutor([ElevatedTaskRunner.ExitSuccess]);
        var vm = new NetworkCheckViewModel(
            () => throw new InvalidOperationException("network probe failed"),
            executor,
            SampleExe);

        vm.MarkNetworkPrivate();

        Assert.True(vm.FeedbackIsError);
        Assert.Contains("network probe failed", vm.FeedbackMessage, StringComparison.Ordinal);
    }

    private sealed class RecordingExecutor : ICommandExecutor
    {
        private readonly Queue<int> _exitCodes;
        private readonly Queue<CommandExecutionResult> _captureResults;

        public RecordingExecutor(
            IEnumerable<int>? exitCodes = null,
            IEnumerable<CommandExecutionResult>? captureResults = null)
        {
            _exitCodes = exitCodes is null ? new Queue<int>() : new Queue<int>(exitCodes);
            _captureResults = captureResults is null ? new Queue<CommandExecutionResult>() : new Queue<CommandExecutionResult>(captureResults);
        }

        public List<(ProcessCommandSpec Spec, bool WaitForExit)> Commands { get; } = [];

        public int Run(ProcessCommandSpec command, bool waitForExit = true)
        {
            Commands.Add((command, waitForExit));
            return _exitCodes.Count > 0 ? _exitCodes.Dequeue() : 0;
        }

        public CommandExecutionResult RunCapture(ProcessCommandSpec command)
        {
            Commands.Add((command, true));
            return _captureResults.Count > 0 ? _captureResults.Dequeue() : new CommandExecutionResult(0);
        }
    }

    private sealed class ThrowingUacCancelExecutor : ICommandExecutor
    {
        public int Run(ProcessCommandSpec command, bool waitForExit = true) =>
            throw new Win32Exception(1223, "The operation was canceled by the user.");
    }
}
