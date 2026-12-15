using System.Diagnostics;
using System.Reflection;
using System.Windows;
using PhantomPad.Core.Protocol;

namespace PhantomPad.App.Pages;

public partial class AboutPage : System.Windows.Controls.UserControl
{
    private const string ProjectUrl = "https://github.com/Adyan5786/phantompad";

    public AboutPage()
    {
        InitializeComponent();
        VersionText.Text = ResolveVersion();
        ProtocolVersionText.Text = $"v{ProtocolConstants.Version1}";
        ProjectUrlText.Text = ProjectUrl;
    }

    private static string ResolveVersion()
    {
        Assembly asm = typeof(AboutPage).Assembly;
        string? info = asm.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
        if (!string.IsNullOrWhiteSpace(info))
        {
            int plus = info.IndexOf('+');
            return plus > 0 ? info[..plus] : info;
        }

        Version? ver = asm.GetName().Version;
        return ver is not null ? $"{ver.Major}.{ver.Minor}.{ver.Build}" : "1.0.0";
    }

    private void OnOpenProjectClick(object sender, RoutedEventArgs e)
    {
        try
        {
            Process.Start(new ProcessStartInfo
            {
                FileName = ProjectUrl,
                UseShellExecute = true,
            });
        }
        catch
        {
        }
    }
}
