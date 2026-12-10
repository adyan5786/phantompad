using PhantomPad.App;
using Xunit;

namespace PhantomPad.Windows.Tests;

public sealed class ProgramArgsTests
{
    [Fact]
    public void TryParseArgs_RecognizesListenModeAndPort()
    {
        Assert.True(Program.TryParseArgs(
            ["--listen", "--port", "45822", "--name", "DeskPC"],
            out bool devLink,
            out bool pairMode,
            out bool listenMode,
            out int port,
            out string? hostName,
            out string? error));

        Assert.False(devLink);
        Assert.False(pairMode);
        Assert.True(listenMode);
        Assert.Equal(45822, port);
        Assert.Equal("DeskPC", hostName);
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
