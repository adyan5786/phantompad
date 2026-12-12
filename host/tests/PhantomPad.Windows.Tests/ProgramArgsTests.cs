using PhantomPad.Cli;
using Xunit;

namespace PhantomPad.Windows.Tests;

public sealed class ProgramArgsTests
{
    [Fact]
    public void TryParseArgs_RecognizesListenModeAndPort()
    {
        Assert.True(Program.TryParseArgs(
            ["--listen", "--port", "45822", "--name", "DeskPC", "--allow-public"],
            out bool devLink,
            out bool pairMode,
            out bool listenMode,
            out bool networkCheck,
            out bool allowPublic,
            out int port,
            out string? hostName,
            out string? error));

        Assert.False(devLink);
        Assert.False(pairMode);
        Assert.True(listenMode);
        Assert.False(networkCheck);
        Assert.True(allowPublic);
        Assert.Equal(45822, port);
        Assert.Equal("DeskPC", hostName);
        Assert.Null(error);
    }

    [Fact]
    public void TryParseArgs_RecognizesNetworkCheck()
    {
        Assert.True(Program.TryParseArgs(
            ["--network-check"],
            out _,
            out _,
            out _,
            out bool networkCheck,
            out _,
            out _,
            out _,
            out string? error));

        Assert.True(networkCheck);
        Assert.Null(error);
    }

#if !DEV_INSECURE_LINK
    [Fact]
    public void ReleaseBuild_RefusesDevLinkFlag()
    {
        int exitCode = Program.Execute(["--dev-link"]);
        Assert.Equal(1, exitCode);
    }
#endif
}
