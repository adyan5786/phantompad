using System.Drawing;
using System.Net;
using System.Net.Sockets;
using System.Windows.Forms;
using PhantomPad.App;
using PhantomPad.App.ViewModels;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Session;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Runtime;
using PhantomPad.Windows.Settings;
using Xunit;

namespace PhantomPad.Windows.Tests.Tray;

public sealed class TrayShellTests : IDisposable
{
    private readonly string _tempDir;

    public TrayShellTests()
    {
        _tempDir = Path.Combine(Path.GetTempPath(), "PhantomPadTrayTests_" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(_tempDir);
    }

    public void Dispose()
    {
        if (Directory.Exists(_tempDir))
            Directory.Delete(_tempDir, recursive: true);
    }

    [Fact]
    public void SingleInstanceGuard_SecondInstanceSignalsFirst()
    {
        string suffix = Guid.NewGuid().ToString("N");
        string mutexName = @"Local\PhantomPadTestMutex_" + suffix;
        string eventName = @"Local\PhantomPadTestEvent_" + suffix;

        using var signaled = new ManualResetEventSlim(false);
        using var first = new SingleInstanceGuard(mutexName, eventName);
        Assert.True(first.IsPrimaryInstance);
        first.FocusRequested += () => signaled.Set();

        using var second = new SingleInstanceGuard(mutexName, eventName);
        Assert.False(second.IsPrimaryInstance);
        Assert.True(signaled.Wait(TimeSpan.FromSeconds(2)));
    }

    [Fact]
    public void TrayIconFactory_CreatesAllStateIcons()
    {
        Dictionary<HostRuntimeState, Icon> icons = TrayIconFactory.CreateStateIcons();
        try
        {
            Assert.Equal(4, icons.Count);
            foreach (HostRuntimeState state in Enum.GetValues<HostRuntimeState>())
            {
                Assert.True(icons.TryGetValue(state, out Icon? icon));
                Assert.NotNull(icon);
                Assert.Equal(new Size(16, 16), icon.Size);
            }
        }
        finally
        {
            foreach (Icon icon in icons.Values)
                icon.Dispose();
        }
    }

    [Theory]
    [InlineData(16)]
    [InlineData(20)]
    [InlineData(24)]
    [InlineData(32)]
    public void TrayIconFactory_CreatesAllStatesAndSizesWithDistinctDesignTokens(int size)
    {
        Dictionary<HostRuntimeState, Icon> icons = TrayIconFactory.CreateStateIcons(size);
        try
        {
            Assert.Equal(4, icons.Count);
            var signatures = new HashSet<string>();

            foreach (HostRuntimeState state in Enum.GetValues<HostRuntimeState>())
            {
                Assert.True(icons.TryGetValue(state, out Icon? icon));
                Assert.NotNull(icon);
                Assert.Equal(new Size(size, size), icon.Size);

                using Bitmap bmp = icon.ToBitmap();
                int nonTransparent = 0;
                int accentPixels = 0;
                int errorPixels = 0;

                for (int y = 0; y < bmp.Height; y++)
                {
                    for (int x = 0; x < bmp.Width; x++)
                    {
                        Color px = bmp.GetPixel(x, y);
                        if (px.A > 16)
                            nonTransparent++;
                        if (px.A > 128 && px.R > 180 && px.G < 80 && px.B < 80)
                            accentPixels++;
                        if (px.A > 128 && px.R > 210 && px.G > 100 && px.B > 100)
                            errorPixels++;
                    }
                }

                Assert.True(nonTransparent > 0, $"Expected visible pixels for {state} at {size}px");
                if (state == HostRuntimeState.Listening || state == HostRuntimeState.Connected)
                    Assert.True(accentPixels > 0, $"Expected accent pixels for {state} at {size}px");
                if (state == HostRuntimeState.Error)
                    Assert.True(errorPixels > 0, $"Expected error pixels for {state} at {size}px");

                signatures.Add($"{state}:{nonTransparent}:{accentPixels}:{errorPixels}");
            }

            Assert.Equal(4, signatures.Count);
        }
        finally
        {
            foreach (Icon icon in icons.Values)
                icon.Dispose();
        }
    }

    [Fact]
    public void TrayIconFactory_CreatesAppIcon_AndDesignTokensMatchSpec()
    {
        using Icon appIcon = TrayIconFactory.CreateAppIcon(32);
        Assert.Equal(new Size(32, 32), appIcon.Size);

        Assert.Equal(ColorTranslator.FromHtml("#101112"), DesignTokens.Bg);
        Assert.Equal(ColorTranslator.FromHtml("#DC2626"), DesignTokens.Accent);
        Assert.Equal(ColorTranslator.FromHtml("#FF8A84"), DesignTokens.Error);
        Assert.Equal(6, DesignTokens.CornerRadiusPx);
        Assert.Equal(8, DesignTokens.Space1);
    }

    [Fact]
    public void AppIconFile_ContainsAllExpectedSizes()
    {
        DirectoryInfo? dir = new(AppContext.BaseDirectory);
        while (dir is not null && !File.Exists(Path.Combine(dir.FullName, "CODEMAP.md")))
            dir = dir.Parent;
        Assert.NotNull(dir);

        string icoPath = Path.Combine(dir!.FullName, "host", "src", "PhantomPad.App", "Assets", "phantompad.ico");
        Assert.True(File.Exists(icoPath), $"Missing {icoPath}");

        using var fs = File.OpenRead(icoPath);
        using var br = new BinaryReader(fs);
        Assert.Equal((ushort)0, br.ReadUInt16());
        Assert.Equal((ushort)1, br.ReadUInt16());
        int count = br.ReadUInt16();

        var sizes = new HashSet<int>();
        for (int i = 0; i < count; i++)
        {
            int w = br.ReadByte();
            int h = br.ReadByte();
            if (w == 0) w = 256;
            if (h == 0) h = 256;
            Assert.Equal(w, h);
            sizes.Add(w);
            br.ReadBytes(14);
        }

        Assert.Equal([16, 20, 24, 32, 48, 64, 256], sizes.OrderBy(static s => s).ToArray());
    }

    [Fact]
    public void TrayApplicationContext_StartsWithoutWindowAndTogglesListening()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        var startup = new FakeStartupRegistration();
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: false);

        Assert.False(context.IsMainWindowCreated);
        Assert.Equal(HostRuntimeState.Listening, context.CurrentState);

        context.ToggleListening();
        Assert.Equal(HostRuntimeState.Idle, context.CurrentState);
        Assert.False(store.Load().StartListening);

        context.ToggleListening();
        Assert.Equal(HostRuntimeState.Listening, context.CurrentState);
        Assert.True(store.Load().StartListening);

        context.Quit();
        Assert.Equal(HostRuntimeState.Idle, context.CurrentState);
    }

    [Fact]
    public void TrayApplicationContext_QuitAndDispose_BeforeOpeningStatusForm_StopsRuntimeAndIsIdempotent()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        var startup = new FakeStartupRegistration();
        FakeTransport? createdTransport = null;
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            (ep, _, _) => createdTransport = new FakeTransport(ep));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: true);

        Assert.False(context.IsMainWindowCreated);
        Assert.Equal(HostRuntimeState.Listening, context.CurrentState);
        Assert.NotNull(createdTransport);
        Assert.False(createdTransport!.Disposed);

        context.Quit();
        context.Quit();
        context.Dispose();

        Assert.False(context.IsMainWindowCreated);
        Assert.Equal(HostRuntimeState.Idle, context.CurrentState);
        Assert.True(createdTransport.Disposed);
    }

    [Fact]
    public void TrayApplicationContext_TrayMenu_HasOpenPairPauseQuit()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        var startup = new FakeStartupRegistration();
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: true,
            isDriverInstalled: static () => true);

        ContextMenuStrip menu = Assert.IsType<ContextMenuStrip>(context.TrayMenu);
        string[] itemTexts = menu.Items
            .OfType<ToolStripMenuItem>()
            .Select(static item => item.Text ?? string.Empty)
            .ToArray();

        Assert.Equal(["Open", "Start pairing", "Pause listening", "Virtual controller", "PC keyboard && mouse input", "Quit"], itemTexts);

        ToolStripMenuItem controllerMenu = Assert.Single(
            menu.Items.OfType<ToolStripMenuItem>(),
            static item => item.Text == "Virtual controller");
        ToolStripMenuItem[] controllerItems = controllerMenu.DropDownItems.OfType<ToolStripMenuItem>().ToArray();
        Assert.Equal(["Xbox 360", "DualShock 4"], controllerItems.Select(static i => i.Text ?? string.Empty).ToArray());
        Assert.True(controllerItems[0].Checked);
        Assert.False(controllerItems[1].Checked);

        ToolStripMenuItem pcInputItem = Assert.Single(
            menu.Items.OfType<ToolStripMenuItem>(),
            static item => item.Text == "PC keyboard && mouse input");
        Assert.False(pcInputItem.Checked);
    }

    [Fact]
    public void TrayApplicationContext_QuickSwitchMenuAndHotkeys_KeepRuntimeSettingsAndVmInSync()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        var startup = new FakeStartupRegistration();
        var hotkeyBackend = new FakeHotkeyBackend();
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: true,
            isDriverInstalled: static () => true,
            globalHotkeyBackend: hotkeyBackend);

        // Disabled by default: nothing registered.
        Assert.Empty(hotkeyBackend.RegisteredIds);

        ContextMenuStrip menu = Assert.IsType<ContextMenuStrip>(context.TrayMenu);
        ToolStripMenuItem controllerMenu = Assert.Single(
            menu.Items.OfType<ToolStripMenuItem>(),
            static item => item.Text == "Virtual controller");
        ToolStripMenuItem xboxItem = Assert.Single(
            controllerMenu.DropDownItems.OfType<ToolStripMenuItem>(),
            static item => item.Text == "Xbox 360");
        ToolStripMenuItem ds4Item = Assert.Single(
            controllerMenu.DropDownItems.OfType<ToolStripMenuItem>(),
            static item => item.Text == "DualShock 4");
        ToolStripMenuItem pcInputItem = Assert.Single(
            menu.Items.OfType<ToolStripMenuItem>(),
            static item => item.Text == "PC keyboard && mouse input");

        // Switch to DS4 via tray menu while MainWindow is closed.
        ds4Item.PerformClick();
        Assert.Equal(VirtualControllerType.DualShock4, runtime.ControllerType);
        Assert.Equal(VirtualControllerType.DualShock4, store.Load().ControllerType);
        Assert.Equal(VirtualControllerType.DualShock4, context.SettingsViewModel.ControllerType);
        Assert.False(xboxItem.Checked);
        Assert.True(ds4Item.Checked);

        // Toggle PC input via tray menu.
        pcInputItem.PerformClick();
        Assert.True(runtime.PcInputEnabled);
        Assert.True(store.Load().PcInputEnabled);
        Assert.True(context.SettingsViewModel.PcInputEnabled);
        Assert.True(pcInputItem.Checked);

        // Enable global hotkeys and trigger all 3 actions via fake backend.
        context.SetGlobalHotkeysEnabled(true);
        Assert.True(store.Load().GlobalHotkeysEnabled);
        Assert.Equal(3, hotkeyBackend.RegisteredIds.Count);

        hotkeyBackend.Press(GlobalHotkeyManager.SwitchControllerTypeId);
        Assert.Equal(VirtualControllerType.Xbox360, runtime.ControllerType);
        Assert.Equal(VirtualControllerType.Xbox360, store.Load().ControllerType);
        Assert.Equal(VirtualControllerType.Xbox360, context.SettingsViewModel.ControllerType);
        Assert.True(xboxItem.Checked);
        Assert.False(ds4Item.Checked);

        hotkeyBackend.Press(GlobalHotkeyManager.TogglePcInputId);
        Assert.False(runtime.PcInputEnabled);
        Assert.False(store.Load().PcInputEnabled);
        Assert.False(context.SettingsViewModel.PcInputEnabled);
        Assert.False(pcInputItem.Checked);

        hotkeyBackend.Press(GlobalHotkeyManager.PauseResumeId);
        Assert.Equal(HostRuntimeState.Idle, runtime.State);

        // Dispose unregisters everything cleanly.
        context.Dispose();
        Assert.Empty(hotkeyBackend.RegisteredIds);
        Assert.True(hotkeyBackend.Disposed);
    }

    [Fact]
    public void TrayApplicationContext_QuitMenuItem_DisposesRuntimeReleasesUdpPortAndSingleInstanceGuard()
    {
        string suffix = Guid.NewGuid().ToString("N");
        string mutexName = @"Local\PhantomPadQuitTestMutex_" + suffix;
        string eventName = @"Local\PhantomPadQuitTestEvent_" + suffix;

        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        store.TrySave(new HostSettings { Port = 0, StartListening = true });
        var startup = new FakeStartupRegistration();
        using var singleInstance = new SingleInstanceGuard(mutexName, eventName);
        Assert.True(singleInstance.IsPrimaryInstance);

        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, policy, _) => new UdpTransport(new IPEndPoint(IPAddress.Loopback, ep.Port), policy));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            singleInstanceGuard: singleInstance,
            showTrayIcon: true,
            isDriverInstalled: static () => true);

        Assert.Equal(HostRuntimeState.Listening, runtime.State);
        int boundPort = Assert.IsType<IPEndPoint>(runtime.LocalEndPoint).Port;
        Assert.True(boundPort > 0);

        ContextMenuStrip menu = Assert.IsType<ContextMenuStrip>(context.TrayMenu);
        ToolStripMenuItem quitItem = Assert.Single(
            menu.Items.OfType<ToolStripMenuItem>(),
            static item => item.Text == "Quit");

        quitItem.PerformClick();

        Assert.Equal(HostRuntimeState.Idle, runtime.State);

        using var rebindSocket = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
        rebindSocket.Bind(new IPEndPoint(IPAddress.Loopback, boundPort));

        using var secondInstance = new SingleInstanceGuard(mutexName, eventName);
        Assert.True(secondInstance.IsPrimaryInstance);
    }

    [Fact]
    public void TrayApplicationContext_NetworkProfileChange_ResumesListeningAutomatically()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        store.TrySave(new HostSettings { StartListening = false });
        var startup = new FakeStartupRegistration();
        int transportCreations = 0;
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            (ep, _, _) =>
            {
                transportCreations++;
                return new FakeTransport(ep);
            });

        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);
        var netVm = new NetworkCheckViewModel(
            () => check,
            new StubCommandExecutor(ElevatedTaskRunner.ExitSuccess),
            @"C:\Program Files\PhantomPad\PhantomPad.App.exe");

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: false,
            networkCheckViewModel: netVm);

        Assert.Equal(HostRuntimeState.Idle, context.CurrentState);
        Assert.Equal(0, transportCreations);

        netVm.MarkNetworkPrivate();

        Assert.Equal(HostRuntimeState.Listening, context.CurrentState);
        Assert.True(store.Load().StartListening);
        Assert.Equal(1, transportCreations);

        netVm.MarkNetworkPrivate();
        Assert.Equal(HostRuntimeState.Listening, context.CurrentState);
        Assert.Equal(2, transportCreations);
    }

    [Fact]
    public void TrayApplicationContext_PauseStartPairingPauseResume_KeepsStateInSync()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        var startup = new FakeStartupRegistration();
        var trustedStore = new InMemoryTrustedStore();
        using var runtime = new HostRuntime(
            trustedStore,
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: true,
            isDriverInstalled: static () => true);

        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);
        using var connectVm = new ConnectViewModel(context.StatusViewModel, context.PairViewModel, trustedStore, runNetworkCheck: () => check);
        ContextMenuStrip menu = Assert.IsType<ContextMenuStrip>(context.TrayMenu);
        ToolStripMenuItem pauseItem = Assert.Single(
            menu.Items.OfType<ToolStripMenuItem>(),
            static item => item.Text == "Pause listening");

        // 1. Pause listening from tray
        context.ToggleListening();
        Assert.Equal(HostRuntimeState.Idle, context.CurrentState);
        Assert.False(context.IsPairingActive);
        Assert.False(store.Load().StartListening);
        Assert.Equal("Paused (Idle)", context.StatusViewModel.StateText);
        Assert.Equal("Paused", connectVm.StatusLineText);
        Assert.Equal("Resume listening", connectVm.ToggleListeningButtonText);
        Assert.Equal("Resume listening", pauseItem.Text);

        // 2. Start pairing while paused
        context.StartPairingForTest();
        Assert.True(context.IsPairingActive);
        Assert.True(context.PairViewModel.IsWindowOpen);
        Assert.True(store.Load().StartListening);
        Assert.False(connectVm.CanStartPairing);
        Assert.Equal("Pairing...", context.StatusViewModel.StateText);
        Assert.Equal("Pairing — waiting for phone", connectVm.StatusLineText);
        Assert.Equal("Pause listening", connectVm.ToggleListeningButtonText);
        Assert.Equal("Pause listening", pauseItem.Text);

        // 3. Pause listening while pairing window is open
        context.ToggleListening();
        Assert.False(context.IsPairingActive);
        Assert.False(context.PairViewModel.IsWindowOpen);
        Assert.Equal(string.Empty, connectVm.PairingRemainingText);
        Assert.True(connectVm.CanStartPairing);
        Assert.Equal(HostRuntimeState.Idle, context.CurrentState);
        Assert.False(store.Load().StartListening);
        Assert.Equal("Paused (Idle)", context.StatusViewModel.StateText);
        Assert.Equal("Paused", connectVm.StatusLineText);
        Assert.Equal("Resume listening", connectVm.ToggleListeningButtonText);
        Assert.Equal("Resume listening", pauseItem.Text);

        // 4. Resume listening afterwards
        context.ToggleListening();
        Assert.False(context.IsPairingActive);
        Assert.False(context.PairViewModel.IsWindowOpen);
        Assert.Equal(HostRuntimeState.Listening, context.CurrentState);
        Assert.True(store.Load().StartListening);
        Assert.Equal("Listening", context.StatusViewModel.StateText);
        Assert.Equal("Waiting for a phone", connectVm.StatusLineText);
        Assert.Equal("Pause listening", connectVm.ToggleListeningButtonText);
        Assert.Equal("Pause listening", pauseItem.Text);
    }

    [Fact]
    public void TrayApplicationContext_NetworkProfileChangeFromBackgroundThread_PostsToSyncContext()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        store.TrySave(new HostSettings { StartListening = false });
        var startup = new FakeStartupRegistration();
        var captureCtx = new RecordingSyncContext();
        SynchronizationContext? previousCtx = SynchronizationContext.Current;
        SynchronizationContext.SetSynchronizationContext(captureCtx);

        try
        {
            using var runtime = new HostRuntime(
                new InMemoryTrustedStore(),
                SystemClock.Instance,
                static () => new FakePad(),
                static (ep, _, _) => new FakeTransport(ep));

            var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);
            var netVm = new NetworkCheckViewModel(
                () => check,
                new StubCommandExecutor(ElevatedTaskRunner.ExitSuccess),
                @"C:\Program Files\PhantomPad\PhantomPad.App.exe");

            using var context = new TrayApplicationContext(
                runtime,
                store,
                startup,
                showTrayIcon: false,
                networkCheckViewModel: netVm);

            var bg = new Thread(() => netVm.MarkNetworkPrivate()) { IsBackground = true };
            bg.Start();
            Assert.True(bg.Join(TimeSpan.FromSeconds(5)));

            Assert.True(captureCtx.PostCount > 0);
            Assert.Equal(HostRuntimeState.Idle, context.CurrentState);

            captureCtx.Drain();
            Assert.Equal(HostRuntimeState.Listening, context.CurrentState);
        }
        finally
        {
            SynchronizationContext.SetSynchronizationContext(previousCtx);
        }
    }

    [Fact]
    public void TrayApplicationContext_CancelOrPauseActivePairing_StopsTimerAndIgnoresLateExpired()
    {
        var clock = new ManualClock(new DateTimeOffset(2026, 1, 1, 12, 0, 0, TimeSpan.Zero));
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        var startup = new FakeStartupRegistration();
        var trustedStore = new InMemoryTrustedStore();
        using var runtime = new HostRuntime(
            trustedStore,
            clock,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: false,
            isDriverInstalled: static () => true);

        // 1. Start pairing and cancel -> advancing clock past 120s must not emit Expired.
        context.StartPairingForTest();
        Assert.True(context.IsPairingActive);
        Assert.True(context.PairViewModel.IsWindowOpen);

        context.CancelPairingForTest();
        Assert.False(context.IsPairingActive);
        Assert.False(context.PairViewModel.IsWindowOpen);
        Assert.Equal(PairFlowState.Idle, context.PairViewModel.FlowState);
        Assert.Equal(0, context.PairViewModel.RemainingSeconds);

        clock.Advance(TimeSpan.FromSeconds(130));
        Assert.Equal(PairFlowState.Idle, context.PairViewModel.FlowState);
        Assert.DoesNotContain("Expired", context.PairViewModel.StatusMessage, StringComparison.Ordinal);

        // 2. Start pairing and pause listening -> advancing clock past 120s must not emit Expired.
        context.StartPairingForTest();
        Assert.True(context.IsPairingActive);
        context.ToggleListening();
        Assert.False(context.IsPairingActive);
        Assert.Equal(HostRuntimeState.Idle, context.CurrentState);
        Assert.Equal(PairFlowState.Idle, context.PairViewModel.FlowState);

        clock.Advance(TimeSpan.FromSeconds(130));
        Assert.Equal(PairFlowState.Idle, context.PairViewModel.FlowState);
        Assert.DoesNotContain("Expired", context.PairViewModel.StatusMessage, StringComparison.Ordinal);
    }

    [Fact]
    public void TrayApplicationContext_DuplicateRehandshakeWhileConnected_LogsControllerConnectedOnce()
    {
        var store = new HostSettingsStore(Path.Combine(_tempDir, "settings.json"));
        var logDir = Path.Combine(_tempDir, "logs");
        var fileLogger = new PhantomPad.Windows.Logging.RollingFileLogger(logDir);
        var startup = new FakeStartupRegistration();
        var trustedStore = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = trustedStore.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKeyPair = SecureSession.GenerateStaticKeyPair();
        trustedStore.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKeyPair.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        FakeTransport? transport = null;
        using var runtime = new HostRuntime(
            trustedStore,
            SystemClock.Instance,
            static () => new FakePad(),
            (ep, _, _) => transport = new FakeTransport(ep));

        using var context = new TrayApplicationContext(
            runtime,
            store,
            startup,
            showTrayIcon: false,
            fileLogger: fileLogger,
            isDriverInstalled: static () => true);

        var peerEndPoint = new IPEndPoint(IPAddress.Parse("10.70.86.12"), 51234);
        using (SecureSession phone1 = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: PhantomPad.Core.Protocol.ProtocolVersionRange.Current))
        {
            byte[] msg0 = new byte[PhantomPad.Core.Protocol.ProtocolConstants.MaxFrameSize];
            Assert.True(phone1.TryWriteHandshakeFrame(
                new PhantomPad.Core.Protocol.ReliablePrefix(1, 0),
                frameCounter: 1,
                msg0,
                out int msg0Len,
                out _));
            transport!.Deliver(msg0.AsSpan(0, msg0Len), peerEndPoint);
        }

        Assert.Equal(HostRuntimeState.Connected, context.CurrentState);

        using (SecureSession phone2 = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: PhantomPad.Core.Protocol.ProtocolVersionRange.Current))
        {
            byte[] msg0 = new byte[PhantomPad.Core.Protocol.ProtocolConstants.MaxFrameSize];
            Assert.True(phone2.TryWriteHandshakeFrame(
                new PhantomPad.Core.Protocol.ReliablePrefix(1, 0),
                frameCounter: 1,
                msg0,
                out int msg0Len,
                out _));
            transport!.Deliver(msg0.AsSpan(0, msg0Len), peerEndPoint);
        }

        context.Dispose();

        string logFile = Assert.Single(Directory.GetFiles(logDir, "*.log"));
        string logText = File.ReadAllText(logFile);
        int connectedCount = logText.Split("Controller connected (Pixel 8)", StringSplitOptions.None).Length - 1;
        Assert.Equal(1, connectedCount);
    }

    private sealed class FakeHotkeyBackend : IGlobalHotkeyBackend
    {
        public event Action<int>? HotkeyPressed;
        public HashSet<int> RegisteredIds { get; } = [];
        public bool Disposed { get; private set; }

        public bool TryRegister(int id, GlobalHotkeyModifiers modifiers, uint virtualKey) => RegisteredIds.Add(id);
        public void Unregister(int id) => RegisteredIds.Remove(id);
        public void Press(int id) => HotkeyPressed?.Invoke(id);
        public void Dispose() => Disposed = true;
    }

    private sealed class ManualClock(DateTimeOffset startUtc) : IClock
    {
        private readonly object _gate = new();
        private readonly List<(DateTimeOffset DueUtc, Action Callback, bool Cancelled)> _scheduled = [];
        private DateTimeOffset _now = startUtc;

        public DateTimeOffset UtcNow
        {
            get { lock (_gate) return _now; }
        }

        public IDisposable Schedule(TimeSpan delay, Action callback)
        {
            lock (_gate)
            {
                int index = _scheduled.Count;
                _scheduled.Add((_now + delay, callback, false));
                return new TimerHandle(this, index);
            }
        }

        public void Advance(TimeSpan delta)
        {
            List<Action> toFire = [];
            lock (_gate)
            {
                _now += delta;
                for (int i = 0; i < _scheduled.Count; i++)
                {
                    var item = _scheduled[i];
                    if (!item.Cancelled && item.DueUtc <= _now)
                    {
                        _scheduled[i] = (item.DueUtc, item.Callback, true);
                        toFire.Add(item.Callback);
                    }
                }
            }

            foreach (Action cb in toFire)
                cb();
        }

        private sealed class TimerHandle(ManualClock owner, int index) : IDisposable
        {
            public void Dispose()
            {
                lock (owner._gate)
                {
                    if (index < owner._scheduled.Count)
                    {
                        var item = owner._scheduled[index];
                        owner._scheduled[index] = (item.DueUtc, item.Callback, true);
                    }
                }
            }
        }
    }

    private sealed class RecordingSyncContext : SynchronizationContext
    {
        private readonly Queue<(SendOrPostCallback Callback, object? State)> _queue = new();
        public int PostCount { get; private set; }

        public override void Post(SendOrPostCallback d, object? state)
        {
            lock (_queue)
            {
                PostCount++;
                _queue.Enqueue((d, state));
            }
        }

        public void Drain()
        {
            while (true)
            {
                (SendOrPostCallback Callback, object? State) item;
                lock (_queue)
                {
                    if (_queue.Count == 0)
                        return;
                    item = _queue.Dequeue();
                }
                item.Callback(item.State);
            }
        }
    }

    private sealed class StubCommandExecutor(int exitCode) : PhantomPad.Windows.Network.ICommandExecutor
    {
        public int Run(ProcessCommandSpec command, bool waitForExit = true) => exitCode;
        public CommandExecutionResult RunCapture(ProcessCommandSpec command) => new(exitCode);
    }

    private sealed class FakeStartupRegistration : IStartupRegistration
    {
        public bool Enabled { get; private set; }
        public bool IsEnabled() => Enabled;
        public void SetEnabled(bool enabled, string executablePath) => Enabled = enabled;
    }

    private sealed class FakePad : IVirtualPad
    {
        public bool IsPlugged { get; private set; }
        public event Action<byte, byte>? Rumble { add { } remove { } }
        public PadResult Plug() { IsPlugged = true; return PadResult.Ok(); }
        public PadResult Submit(in PadState state) => PadResult.Ok();
        public void Unplug() => IsPlugged = false;
        public void Dispose() => IsPlugged = false;
    }

    private sealed class FakeTransport(EndPoint localEndPoint) : ITransport, IDisposable
    {
        private DatagramReceiveHandler? _onReceive;

        public EndPoint LocalEndPoint { get; } = localEndPoint;
        public bool Disposed { get; private set; }
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint) => frame.Length;

        public void Deliver(ReadOnlySpan<byte> datagram, EndPoint remoteEndPoint) =>
            _onReceive?.Invoke(datagram, remoteEndPoint, interfaceIndex: 0);

        public async Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken ct)
        {
            _onReceive = onReceive;
            try { await Task.Delay(Timeout.Infinite, ct).ConfigureAwait(false); }
            catch (OperationCanceledException) { }
        }

        public void Dispose() => Disposed = true;
    }

    private sealed class InMemoryTrustedStore : ITrustedStore
    {
        private readonly HostIdentityKeyPair _identity = CreateIdentity();
        private readonly List<TrustedDeviceRecord> _devices = [];

        private static HostIdentityKeyPair CreateIdentity()
        {
            using Torann.KeyPair kp = SecureSession.GenerateStaticKeyPair();
            return new HostIdentityKeyPair(kp.PublicKey.ToArray(), kp.PrivateKey.ToArray());
        }

        public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }
        public IReadOnlyList<TrustedDeviceRecord> GetDevices() => _devices;
        public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record) { record = null; return false; }
        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
        {
            foreach (TrustedDeviceRecord candidate in _devices)
            {
                if (candidate.PublicKey.AsSpan().SequenceEqual(publicKey))
                {
                    record = candidate;
                    return true;
                }
            }

            record = null;
            return false;
        }
        public void SaveDevice(TrustedDeviceRecord record) => _devices.Add(record);
        public bool RevokeDevice(string deviceId) => false;
        public bool ForgetDevice(string deviceId) => false;
        public HostIdentityKeyPair? GetHostIdentity() => _identity;
        public void SaveHostIdentity(HostIdentityKeyPair identity) { }
        public HostIdentityKeyPair GetOrCreateHostIdentity() => _identity;
        public bool DeleteHostIdentity() => false;
    }
}

