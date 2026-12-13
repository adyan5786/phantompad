using System.Globalization;
using System.Resources;

namespace PhantomPad.App.Resources;

internal static class AppStrings
{
    private static readonly ResourceManager s_resourceManager =
        new("PhantomPad.App.Resources.Strings", typeof(AppStrings).Assembly);

    public static string AppTitle => Get("AppTitle");
    public static string ControllerDisconnected => Get("ControllerDisconnected");
    public static string DriverMissingWindowTitle => Get("DriverMissingWindowTitle");
    public static string DriverMissingBadge => Get("DriverMissingBadge");
    public static string DriverMissingHeading => Get("DriverMissingHeading");
    public static string DriverMissingBody => Get("DriverMissingBody");
    public static string DriverMissingDownloadUrl => Get("DriverMissingDownloadUrl");
    public static string DriverMissingOpenDownloadButton => Get("DriverMissingOpenDownloadButton");
    public static string DriverMissingCloseButton => Get("DriverMissingCloseButton");
    public static string DriverMissingLogMessage => Get("DriverMissingLogMessage");

    public static string FormatControllerConnected(string? deviceName)
    {
        string name = string.IsNullOrWhiteSpace(deviceName) ? "Phone" : deviceName;
        return string.Format(CultureInfo.CurrentCulture, Get("ControllerConnectedFormat"), name);
    }

    private static string Get(string name) =>
        s_resourceManager.GetString(name, CultureInfo.CurrentUICulture) ?? name;
}
