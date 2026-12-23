# PhantomPad Windows Installer

Build the self-contained `win-x64` single-file app and Inno Setup 6 installer from the repository root:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\publish-windows.ps1
```

Optional switches: `-SkipViGEmDownload`, `-SkipCompile`. Output is written to `installer/out/PhantomPad-Setup-<VERSION>.exe` (gitignored).

- **AppId:** `{8E6F4B2C-3D9A-4E71-9B5C-2F8A1D4E7C09}` (stable across upgrades)
- **ViGEmBus 1.22.0 (BSD-3-Clause):** downloaded at build time to `installer/deps/` (gitignored) from `https://github.com/nefarius/ViGEmBus/releases/download/v1.22.0/ViGEmBus_1.22.0_x64_x86_arm64.exe`
- **ViGEmBus SHA-256:** `89220A7865076B342892F98865F3499FB7C4CFD673159E89D352C360FD014C6A` (verified both at build time and before running in Setup)
- **Installs:** `PhantomPad.App.exe`, `LICENSE`, and `THIRD_PARTY_NOTICES.md` to `{autopf}\PhantomPad`; Start Menu shortcut; optional Desktop shortcut; optional `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` entry (explicit `HKCU` to match Settings toggle); scoped inbound UDP `45821` firewall rule (`Private`, `LocalSubnet`, named `PhantomPad`); conditional ViGEmBus 1.22.0 install (`/qn /norestart`).
- **Uninstalls:** removes app files, shortcuts, matching `HKCU` Run entry, and the `PhantomPad` firewall rule. Leaves `%LOCALAPPDATA%\PhantomPad` (pairing keys, settings, logs) intact. Keeps ViGEmBus by default and prompts (default **No**) only during interactive uninstall.
