using System.Windows.Forms;
using PhantomPad.Windows.Logging;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Runtime;
using PhantomPad.Windows.Settings;

namespace PhantomPad.App;

internal static class Program
{
    private const string HiddenStartVariable = "PHANTOMPAD_HIDDEN_START";

    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Length > 0)
            return ElevatedTaskRunner.RunCli(args);

        ApplicationConfiguration.Initialize();
#pragma warning disable WFO5001
        System.Windows.Forms.Application.SetColorMode(SystemColorMode.Dark);
#pragma warning restore WFO5001

        using var singleInstance = new SingleInstanceGuard();
        if (!singleInstance.IsPrimaryInstance)
            return 0;

        using var fileLogger = new RollingFileLogger();
        using var runtime = new HostRuntime(fileLogger: fileLogger);
        var settingsStore = new HostSettingsStore();
        var startupRegistration = new WindowsStartupRegistration();
        bool hidden = Environment.GetEnvironmentVariable(HiddenStartVariable) == "1";

        var app = new System.Windows.Application { ShutdownMode = System.Windows.ShutdownMode.OnExplicitShutdown };
        app.Resources.MergedDictionaries.Add(LoadTheme("Controls.xaml"));

        TrayApplicationContext? context = null;
        app.Startup += (_, _) =>
        {
            context = new TrayApplicationContext(runtime, settingsStore, startupRegistration, singleInstance, fileLogger: fileLogger);
            context.QuitRequested += app.Shutdown;
            if (!hidden)
                context.ShowMainWindow();
        };

        app.Run();
        context?.Dispose();
        return 0;
    }

    private static System.Windows.ResourceDictionary LoadTheme(string name) => new()
    {
        Source = new Uri($"pack://application:,,,/Themes/{name}", UriKind.Absolute),
    };
}
