using System.Windows.Forms;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Runtime;
using PhantomPad.Windows.Settings;

namespace PhantomPad.App;

internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Length > 0)
            return ElevatedTaskRunner.RunCli(args);

        ApplicationConfiguration.Initialize();
#pragma warning disable WFO5001
        Application.SetColorMode(SystemColorMode.Dark);
#pragma warning restore WFO5001

        using var singleInstance = new SingleInstanceGuard();
        if (!singleInstance.IsPrimaryInstance)
            return 0;

        using var runtime = new HostRuntime();
        var settingsStore = new HostSettingsStore();
        var startupRegistration = new WindowsStartupRegistration();
        using var context = new TrayApplicationContext(
            runtime,
            settingsStore,
            startupRegistration,
            singleInstance);

        Application.Run(context);
        return 0;
    }
}
