using System.Windows.Forms;

namespace PhantomPad.App;

internal sealed partial class TrayApplicationContext
{
    private MainWindow? _mainWindow;

    public event Action? QuitRequested;

    internal bool IsMainWindowCreated => _mainWindow is not null;

    public void ShowMainWindow()
    {
        if (_disposed)
            return;

        if (_mainWindow is null)
        {
            _mainWindow = new MainWindow(_statusViewModel, () => _runtime.State);
            _mainWindow.Closed += OnMainWindowClosed;
            _mainWindow.Show();
        }

        if (_mainWindow.WindowState == System.Windows.WindowState.Minimized)
            _mainWindow.WindowState = System.Windows.WindowState.Normal;
        _mainWindow.Activate();
    }

    public void PairNewPhone()
    {
        if (_disposed)
            return;

        OpenPairingWindowOnDemand();
        ShowMainWindow();
    }

    private void OnMainWindowClosed(object? sender, EventArgs e)
    {
        if (sender is MainWindow window)
            window.Closed -= OnMainWindowClosed;
        _mainWindow = null;
        ReleaseWindowMemory();
    }

    private void CloseMainWindow()
    {
        MainWindow? window = _mainWindow;
        _mainWindow = null;
        if (window is null)
            return;
        window.Closed -= OnMainWindowClosed;
        window.Close();
    }

    // The window is gone; collect its visual tree and give the pages back to the OS.
    private static void ReleaseWindowMemory()
    {
        System.Windows.Application.Current?.Dispatcher.BeginInvoke(
            System.Windows.Threading.DispatcherPriority.ApplicationIdle,
            static () =>
            {
                GC.Collect(2, GCCollectionMode.Forced, blocking: true, compacting: true);
                GC.WaitForPendingFinalizers();
                GC.Collect(2, GCCollectionMode.Forced, blocking: true, compacting: true);
                EmptyWorkingSet(System.Diagnostics.Process.GetCurrentProcess().Handle);
            });
    }

    [System.Runtime.InteropServices.DllImport("psapi.dll")]
    private static extern int EmptyWorkingSet(IntPtr process);

    private void OnNotifyIconMouseClick(object? sender, MouseEventArgs e)
    {
        if (e.Button == MouseButtons.Left)
            ShowMainWindow();
    }
}


