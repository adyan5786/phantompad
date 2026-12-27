using PhantomPad.App;
using Xunit;

namespace PhantomPad.Windows.Tests.Tray;

public sealed class GlobalHotkeyManagerTests
{
    [Fact]
    public void SetEnabled_RegistersAndUnregistersAllDefaults()
    {
        var backend = new FakeHotkeyBackend();
        using var manager = new GlobalHotkeyManager(backend);

        Assert.False(manager.IsEnabled);
        Assert.Empty(backend.Registered);
        Assert.Null(manager.ConflictWarning);

        manager.SetEnabled(true);
        Assert.True(manager.IsEnabled);
        Assert.Equal(3, backend.Registered.Count);
        Assert.Empty(manager.Conflicts);
        Assert.Null(manager.ConflictWarning);

        var actions = new List<GlobalHotkeyAction>();
        manager.ActionTriggered += actions.Add;

        backend.Press(GlobalHotkeyManager.PauseResumeId);
        backend.Press(GlobalHotkeyManager.SwitchControllerTypeId);
        backend.Press(GlobalHotkeyManager.TogglePcInputId);
        Assert.Equal(
            [
                GlobalHotkeyAction.PauseResume,
                GlobalHotkeyAction.SwitchControllerType,
                GlobalHotkeyAction.TogglePcInput,
            ],
            actions);

        manager.SetEnabled(false);
        Assert.False(manager.IsEnabled);
        Assert.Empty(backend.Registered);
        Assert.Equal(3, backend.UnregisterCalls);

        // Stale presses after unregister must not fire.
        backend.Press(GlobalHotkeyManager.PauseResumeId);
        Assert.Equal(3, actions.Count);
    }

    [Fact]
    public void SetEnabled_ReportsConflictsWithoutThrowingAndKeepsWorkingBindings()
    {
        var backend = new FakeHotkeyBackend();
        backend.FailIds.Add(GlobalHotkeyManager.SwitchControllerTypeId);
        backend.ThrowIds.Add(GlobalHotkeyManager.TogglePcInputId);

        using var manager = new GlobalHotkeyManager(backend);
        manager.SetEnabled(true);

        Assert.True(manager.IsEnabled);
        Assert.Single(backend.Registered);
        Assert.Contains(GlobalHotkeyManager.PauseResumeId, backend.Registered);
        Assert.Equal(2, manager.Conflicts.Count);
        Assert.NotNull(manager.ConflictWarning);
        Assert.Contains("Ctrl+Alt+Shift+C", manager.ConflictWarning);
        Assert.Contains("Ctrl+Alt+Shift+K", manager.ConflictWarning);

        var triggered = new List<GlobalHotkeyAction>();
        manager.ActionTriggered += triggered.Add;
        backend.Press(GlobalHotkeyManager.PauseResumeId);
        backend.Press(GlobalHotkeyManager.SwitchControllerTypeId);
        Assert.Equal([GlobalHotkeyAction.PauseResume], triggered);

        manager.SetEnabled(false);
        Assert.Null(manager.ConflictWarning);
        Assert.Empty(backend.Registered);
    }

    [Fact]
    public void Dispose_UnregistersAndDisposesBackend()
    {
        var backend = new FakeHotkeyBackend();
        var manager = new GlobalHotkeyManager(backend);
        manager.SetEnabled(true);
        Assert.Equal(3, backend.Registered.Count);

        manager.Dispose();
        manager.Dispose();

        Assert.Empty(backend.Registered);
        Assert.True(backend.Disposed);
    }

    [Fact]
    public void HotkeyPressed_HandlerExceptionDoesNotCrashOrEscape()
    {
        var backend = new FakeHotkeyBackend();
        using var manager = new GlobalHotkeyManager(backend);
        manager.SetEnabled(true);

        manager.ActionTriggered += _ => throw new InvalidOperationException("Boom");
        backend.Press(GlobalHotkeyManager.PauseResumeId);
    }

    private sealed class FakeHotkeyBackend : IGlobalHotkeyBackend
    {
        public event Action<int>? HotkeyPressed;
        public HashSet<int> Registered { get; } = [];
        public HashSet<int> FailIds { get; } = [];
        public HashSet<int> ThrowIds { get; } = [];
        public int UnregisterCalls { get; private set; }
        public bool Disposed { get; private set; }

        public bool TryRegister(int id, GlobalHotkeyModifiers modifiers, uint virtualKey)
        {
            if (ThrowIds.Contains(id))
                throw new InvalidOperationException("Simulated Win32 failure");
            if (FailIds.Contains(id))
                return false;
            return Registered.Add(id);
        }

        public void Unregister(int id)
        {
            UnregisterCalls++;
            Registered.Remove(id);
        }

        public void Press(int id) => HotkeyPressed?.Invoke(id);
        public void Dispose() => Disposed = true;
    }
}
