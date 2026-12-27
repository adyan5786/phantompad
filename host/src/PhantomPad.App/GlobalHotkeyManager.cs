using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace PhantomPad.App;

internal enum GlobalHotkeyAction
{
    PauseResume = 1,
    SwitchControllerType = 2,
    TogglePcInput = 3,
}

[Flags]
internal enum GlobalHotkeyModifiers : uint
{
    None = 0,
    Alt = 0x0001,
    Control = 0x0002,
    Shift = 0x0004,
    Win = 0x0008,
    NoRepeat = 0x4000,
}

internal sealed record GlobalHotkeyBinding(
    GlobalHotkeyAction Action,
    int Id,
    GlobalHotkeyModifiers Modifiers,
    uint VirtualKey,
    string GestureText,
    string Description);

internal interface IGlobalHotkeyBackend : IDisposable
{
    event Action<int>? HotkeyPressed;
    bool TryRegister(int id, GlobalHotkeyModifiers modifiers, uint virtualKey);
    void Unregister(int id);
}

internal sealed class GlobalHotkeyManager : IDisposable
{
    public const int PauseResumeId = 0x5041;
    public const int SwitchControllerTypeId = 0x5042;
    public const int TogglePcInputId = 0x5043;

    public static IReadOnlyList<GlobalHotkeyBinding> DefaultBindings { get; } =
    [
        new(
            GlobalHotkeyAction.PauseResume,
            PauseResumeId,
            GlobalHotkeyModifiers.Control | GlobalHotkeyModifiers.Alt | GlobalHotkeyModifiers.Shift | GlobalHotkeyModifiers.NoRepeat,
            (uint)Keys.P,
            "Ctrl+Alt+Shift+P",
            "Pause or resume listening"),
        new(
            GlobalHotkeyAction.SwitchControllerType,
            SwitchControllerTypeId,
            GlobalHotkeyModifiers.Control | GlobalHotkeyModifiers.Alt | GlobalHotkeyModifiers.Shift | GlobalHotkeyModifiers.NoRepeat,
            (uint)Keys.C,
            "Ctrl+Alt+Shift+C",
            "Switch Xbox 360 / DualShock 4"),
        new(
            GlobalHotkeyAction.TogglePcInput,
            TogglePcInputId,
            GlobalHotkeyModifiers.Control | GlobalHotkeyModifiers.Alt | GlobalHotkeyModifiers.Shift | GlobalHotkeyModifiers.NoRepeat,
            (uint)Keys.K,
            "Ctrl+Alt+Shift+K",
            "Toggle PC keyboard & mouse input"),
    ];

    private readonly IGlobalHotkeyBackend _backend;
    private readonly IReadOnlyList<GlobalHotkeyBinding> _bindings;
    private readonly Dictionary<int, GlobalHotkeyBinding> _registered = new();
    private readonly List<GlobalHotkeyBinding> _conflicts = [];
    private bool _enabled;
    private bool _disposed;

    public GlobalHotkeyManager(
        IGlobalHotkeyBackend? backend = null,
        IReadOnlyList<GlobalHotkeyBinding>? bindings = null)
    {
        _backend = backend ?? new Win32GlobalHotkeyBackend();
        _bindings = bindings ?? DefaultBindings;
        _backend.HotkeyPressed += OnBackendHotkeyPressed;
    }

    public event Action<GlobalHotkeyAction>? ActionTriggered;

    public bool IsEnabled => _enabled;
    public IReadOnlyList<GlobalHotkeyBinding> Bindings => _bindings;
    public IReadOnlyList<GlobalHotkeyBinding> Conflicts => _conflicts;

    public string? ConflictWarning
    {
        get
        {
            if (!_enabled || _conflicts.Count == 0)
                return null;

            string list = string.Join(", ", _conflicts.Select(static c => c.GestureText));
            return _conflicts.Count == 1
                ? $"Could not register {list} because another app is using it."
                : $"Could not register {list} because another app is using them.";
        }
    }

    public void SetEnabled(bool enabled)
    {
        if (_disposed)
            return;

        if (!enabled)
        {
            UnregisterAll();
            _enabled = false;
            return;
        }

        if (_enabled)
            return;

        _enabled = true;
        _conflicts.Clear();

        foreach (GlobalHotkeyBinding binding in _bindings)
        {
            bool ok;
            try
            {
                ok = _backend.TryRegister(binding.Id, binding.Modifiers, binding.VirtualKey);
            }
            catch (Exception)
            {
                ok = false;
            }

            if (ok)
                _registered[binding.Id] = binding;
            else
                _conflicts.Add(binding);
        }
    }

    public void Dispose()
    {
        if (_disposed)
            return;
        _disposed = true;

        _backend.HotkeyPressed -= OnBackendHotkeyPressed;
        UnregisterAll();
        _enabled = false;
        _backend.Dispose();
    }

    private void UnregisterAll()
    {
        foreach (int id in _registered.Keys)
        {
            try
            {
                _backend.Unregister(id);
            }
            catch (Exception)
            {
            }
        }

        _registered.Clear();
        _conflicts.Clear();
    }

    private void OnBackendHotkeyPressed(int id)
    {
        if (_disposed || !_enabled)
            return;

        if (_registered.TryGetValue(id, out GlobalHotkeyBinding? binding))
        {
            try
            {
                ActionTriggered?.Invoke(binding.Action);
            }
            catch (Exception)
            {
            }
        }
    }
}

internal sealed class Win32GlobalHotkeyBackend : NativeWindow, IGlobalHotkeyBackend
{
    private const int WmHotkey = 0x0312;
    private bool _disposed;

    public Win32GlobalHotkeyBackend()
    {
        var cp = new CreateParams
        {
            Caption = "PhantomPadHotkeyWindow",
        };
        CreateHandle(cp);
    }

    public event Action<int>? HotkeyPressed;

    public bool TryRegister(int id, GlobalHotkeyModifiers modifiers, uint virtualKey)
    {
        if (_disposed || Handle == IntPtr.Zero)
            return false;

        try
        {
            return RegisterHotKey(Handle, id, (uint)modifiers, virtualKey);
        }
        catch (Exception)
        {
            return false;
        }
    }

    public void Unregister(int id)
    {
        if (Handle == IntPtr.Zero)
            return;

        try
        {
            UnregisterHotKey(Handle, id);
        }
        catch (Exception)
        {
        }
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == WmHotkey)
        {
            try
            {
                HotkeyPressed?.Invoke(m.WParam.ToInt32());
            }
            catch (Exception)
            {
            }
            return;
        }

        base.WndProc(ref m);
    }

    public void Dispose()
    {
        if (_disposed)
            return;
        _disposed = true;

        try
        {
            if (Handle != IntPtr.Zero)
                DestroyHandle();
        }
        catch (Exception)
        {
        }
    }

    [DllImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);

    [DllImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool UnregisterHotKey(IntPtr hWnd, int id);
}
