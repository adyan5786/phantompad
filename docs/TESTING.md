# Test Environment Baseline

| Component | Value |
| :--- | :--- |
| **Phone Model** | Samsung Galaxy S21 FE (`SM-G990B2/DS`) |
| **Android Version** | Android 16 |
| **One UI Version** | One UI 8.0 |
| **Windows 11 Build** | `26300` |
| **Wi-Fi Dongle Model** | Realtek RTL8723B Wireless LAN 802.11n USB 2.0 Network Adapter |
| **Dongle 5 GHz Support** | No (2.4 GHz only — `802.11n`, `802.11g`, `802.11b`) |
| **Hotspot Band Setting** | 2.4 GHz |
| **adb OK** | Yes |

## Bluetooth Hardware

- **Adapter Setup:** Integrated in the Realtek RTL8723B Wi-Fi/Bluetooth combo dongle (no separate Bluetooth adapter).

## USB Tether Testing

- **Subnet parity:** USB-tether interfaces (e.g. `192.168.42.0/24` on RNDIS / `rndis0`) are treated the same as hotspot and LAN subnets:
  - **Host (`InterfacePolicy` / `NetworkInfo`):** `NetworkAdapterType.Tether` is allowed by default even when Windows classifies the RNDIS profile as `Public` or `Unknown` (and emits no Public-network warning), matching a `Private` LAN/hotspot adapter.
  - **Phone (`DiscoveryClient` / `NetworkSelector`):** Unicast to last-known host IP and directed broadcast (`192.168.42.255`) bound to the tether interface address (`192.168.42.129`) run identically to Wi-Fi/hotspot subnets.
- **Phone as PC default gateway:** When USB tethering is active and the phone (`192.168.42.129`) is the PC's default gateway (for example alongside a `Public` Wi-Fi adapter), host receive policy still accepts packets on the tether interface and discovery resolves the host on `192.168.42.x` without special-case routing.
- **Automated coverage:** `InterfacePolicyTests`, `NetworkInfoTests`, `DiscoveryClientTests`, and `NetworkSelectorTests`.

## Final QA Record — `v1.0.0`

- **Date:** `2026-12-23`
- **QA-Tested Commit:** `094e599` (immediately before the `v1.0.0` version/docs bump)
- **Environment:** Dev Windows PC (not a clean VM) + Android phone (`SM-G990B2`), signed R8 release APK (`app-release.apk`, `CN=PhantomPad`, RSA 4096, APK Signature Scheme v2).

### Passed

- **Android signed R8 APK:** Installed/updated via `adb install -r` and smoke-tested (launch, Noise XX pairing, Noise IK reconnect, controls, rumble, motion/DSU, `.phantomlayout` export/import without `.json` suffix, layout edit/save).
- **Windows installer (install & upgrade):** Verified clean install and in-place upgrade, scoped inbound firewall rule (`UDP 45821`, `C:\Program Files\PhantomPad\PhantomPad.App.exe`), and `%LOCALAPPDATA%\PhantomPad` data preserved.
- **Windows uninstall:** Verified ViGEmBus removal prompt defaults to No, Start Menu shortcut removed, `PhantomPad` firewall rule removed, and `%LOCALAPPDATA%\PhantomPad` preserved.
- **Transports:**
  - `USB tethering`: Worked cleanly.
  - `Bluetooth tethering`: Connected; higher latency (~104.5 ms observed), suitable for slow-paced input only.
  - Phone Wi-Fi hotspot & multi-transport discovery/ranking: Verified `USB tethering` > `Wi-Fi hotspot` > `Bluetooth tethering`.
- **Final QA fixes (`P12.4-2` through `P12.4-4`):** Verified shared Android tab header alignment, `Xbox` -> `Switch` -> `DualSense` preset order, `Switch` default `Emulators (DSU)` + `Always`, Motion layout pill + single active description + hidden gyro slider when Off, `Refresh rate` note & `Display` above `Paired PCs`, soft keyboard IME scrolling, Pause/Resume vs. active pairing state sync & leaked countdown timer fix, 6-slot code placeholder, `Connect`/`Network` badge parity, cross-thread Network remediation `Dispatcher` fix, rounded status alert boxes, standardized tethering labels, `Find PC` ranking/retry guard, and no IP in `Found` banner.
- **Windows SmartScreen:** Expected "Don't run" prompt appeared on the downloaded unsigned `PhantomPad-Setup-1.0.0.exe` installer only (not on the installed `PhantomPad.App.exe`); installed cleanly via **More info → Run anyway**.
- **Published release verification:** Downloaded `PhantomPad-Setup-1.0.0.exe` (`ee953654f7e164687376c0c752a6b926cd78cfcf6279fd8175388601fbdd45a5`) and `app-release.apk` (`0877f2c929f4149665622d3abe146658dfe2c6c85a5b3a7ac12dbbbf2e270dfd`) matched `SHA256SUMS.txt`; `app-release.apk` verified via `apksigner` with signer `CN=PhantomPad` (SHA-256: `36b4f8cd0ff43413cf9919255a76100900dd52440ae1c91082d001c4aeba5eec`).
- **Memory Integrity (HVCI) on real hardware (confirmed `2026-12-24`):** Verified on the dev Windows 11 Pro PC (`Build 26300`) with **Memory integrity: On**, **Microsoft Vulnerable Driver Blocklist: On**, and **Local Security Authority protection: On** (**Kernel-mode Hardware-enforced Stack Protection: Off**); virtual controller creation, gameplay, and DSU motion all worked normally.

### Not Tested

- Clean Windows VM / machine without the .NET SDK installed (verified on `2026-12-24` in **Clean VM Verification — `v1.0.0`** below).
- Fresh ViGEmBus driver install (already present on the dev machine; verified on `2026-12-24` below).
- 5 GHz Wi-Fi hotspot gameplay session.

## Clean VM Verification — `v1.0.0`

- **Date:** `2026-12-24`
- **Release Artifact:** `PhantomPad-Setup-1.0.0.exe` (SHA-256: `ee953654f7e164687376c0c752a6b926cd78cfcf6279fd8175388601fbdd45a5`, matched `SHA256SUMS.txt`)
- **Environment:** Clean Hyper-V Generation 2 VM (Secure Boot + TPM 2.0, local account), Windows 11 Pro Version `26H2` (OS Build `26300.9457`, x64).
- **Pre-install Baseline:** No `.NET` runtime (`dotnet --info` unrecognized), no ViGEm device, no `PhantomPad` firewall rule; Memory Integrity (HVCI) initially `Off`.

### Passed

- **Download & Windows SmartScreen:** Microsoft Edge showed an unknown/uncommon download prompt (expected for unsigned binaries); no desktop SmartScreen prompt appeared when launching `PhantomPad-Setup-1.0.0.exe` or `PhantomPad.App.exe`.
- **Clean install & fresh ViGEmBus install:** Single UAC prompt with no installer errors; `ViGEmBus` `1.22.0` installed cleanly (`Nefarius Virtual Gamepad Emulation Bus` status `OK`); app auto-launched unelevated (`Elevated: No`).
- **Post-reboot state:** App did not auto-launch after restart (`Start with Windows` off by default); Memory Integrity remained `Off` with no driver warnings.
- **Windows Firewall rule:** Scoped inbound `Allow` rule named `PhantomPad` (`Enabled: True`, `Profile: Private`, `UDP 45821`, `RemoteAddress: LocalSubnet`, `C:\Program Files\PhantomPad\PhantomPad.App.exe`).
- **First-run UI & defaults:**
  - `Connect` page loaded cleanly with no missing-driver banner (`Get started in 3 steps`, `Waiting for a phone`, `Start pairing`, `Listening` indicator, `Last connected: None yet`).
  - `Network` page reported `No problems found` and `Allowed on private networks`, with `Allow public networks` off (virtual Hyper-V NIC excluded from primary `Adapters`).
  - `Settings` defaults verified (`Start with Windows` off, `Motion for emulators (DSU)` off, DSU port `26760`, Port `45821`, Sleep grace `15`).
- **Diagnostics export:** Exported cleanly to `%LOCALAPPDATA%\PhantomPad\diagnostics\phantompad-diagnostics-20261224-133606.zip` (5 files, generated `2026-12-24T13:36:06.439Z`):
  - `versions.txt`: Assemblies `1.0.0.0` (`X64`), bundled runtime `.NET 10.0.16`, OS `Microsoft Windows 10.0.26300 (X64)` (standard .NET reporting for Windows 11 Build `26300`).
  - `driver-status.txt`: `ViGEmBus: Installed and accessible`.
  - `network-check.txt`: 1 adapter (`Microsoft Hyper-V Network Adapter`, `type=Other`, `category=Public`, `up=True`, `ip=172.26.196.196`), `Warnings (0)`.
  - `settings-summary.txt`: `Port: 45821`, `AllowPublic: False`, `StartWithWindows: False`, `StartListening: True`, `SuspendGraceSec: 15`, `IdleGraceSec: 15`, `LinkLostGraceSec: 20`, `TapHoldMs: 30`.
  - `logs/phantompad-20261224.log`: Three `[INFO] [Runtime] State changed: Listening` entries; no warnings or errors.
  - Privacy check: No Windows username, hostname, MAC address, or public IP included.
- **Windows uninstall (remove ViGEmBus — `Yes`):** Prompt defaulted to `No`; selecting `Yes` removed Start Menu shortcut, `C:\Program Files\PhantomPad`, `PhantomPad` firewall rule, `ViGEmBus` entry in Installed apps, and ViGEm PnP device; `%LOCALAPPDATA%\PhantomPad` preserved.
- **Memory Integrity (HVCI) `On` + keep ViGEmBus (`No`):** Enabled Memory Integrity and rebooted VM; reinstalled and uninstalled with no driver or compatibility warnings; Memory Integrity remained `On`, `PhantomPad` was removed from Start Menu and Installed apps, and `ViGEmBus` remained listed in Installed apps (reported expected directory, firewall, and driver checks passed).

### Not Tested

- Physical network / phone pairing in VM (`Microsoft Hyper-V Network Adapter` only; Wi-Fi, hotspot, USB tethering, and Bluetooth require bare-metal hardware and an Android phone).
- Clean Windows 10 VM / machine (reports welcome via GitHub Issues).
- Non-Edge browser download warnings (only Microsoft Edge was tested in the VM).

## Pre-Release QA Record — `v1.1.0-beta.1`

- **Date:** `2026-12-27`
- **QA-Tested Commit:** `cec5c7e` (immediately before the `v1.1.0-beta.1` version/docs bump)
- **Environment:** Dev Windows 11 Pro PC (`26H2`, Build `26300`, x64) + Android phone (`SM-G990B2/DS`, Android 16 / One UI 8.0), Realtek RTL8723B 2.4 GHz hotspot and USB tethering, `ViGEmBus` `1.22.0`.

### Passed

- **CI & device tests:** Host & Android PR CI green; `Category=Device` tests passed (`7/7`).
- **Diagnostics & logging (Issues #1 & #2):** `Network` page reports the normal Wi-Fi adapter; daily log start/stop markers verified with version and PID.
- **Unified `Virtual controller` card:** DSU port `26760` listens under `Xbox 360`, stops under `DualShock 4`, and resumes with saved state on switch back; rapid `Xbox 360` ↔ `DualShock 4` switching leaves only one active device in `joy.cpl`.
- **`Live input & motion` visualizer:** Starts collapsed in `Settings`; sticks, triggers, buttons, D-pad, 2D tilt/gyro indicator, 200 ms test rumble, and live Steam LED lightbar slider updates work with zero stalling; closed/idle CPU stays `<1%`.
- **UI & copy:** Dark-themed WPF `ScrollBar` verified across all host pages; Android `Native motion (DSU / PS4)` copy verified with no clipping on `SM-G990B2`.
- **Emulator & gyro:** *Skyward Sword HD* (Eden) verified with both `Xbox 360` + DSU and native `DualShock 4` SDL gyro.
- **Network stability:** Mobile-data toggles produce zero `WSAEADDRINUSE` lines and zero duplicate `Connected` toasts; real disconnect/reconnect still emits the `Connected` toast.
- **Packaged `v1.1.0-beta.1` artifacts:** `PhantomPad-Setup-1.1.0-beta.1.exe` and `app-release.apk` matched `SHA256SUMS.txt`; expected Windows SmartScreen warning appeared on the unsigned installer; both apps report `v1.1.0-beta.1`.

### Not Tested

- Non-Wi-Fi PC hardware for Issue #1 (unit-tested only).
- Native-gyro PC games with Steam Input off.
- Clean Windows 10/11 VM install/upgrade and non-`SM-G990B2` Android phones.

## Pre-Release QA Record — `v1.2.0-beta.1`

- **Date:** `2026-12-28`
- **QA-Tested Commit:** `73a5b33` (immediately before the `v1.2.0-beta.1` version/docs bump)
- **Environment:** Dev Windows 11 Pro PC (`26H2`, Build `26300`, x64) + Samsung Galaxy S21 FE (`SM-G990B2/DS`, Android 16 / One UI 8.0), Realtek RTL8723B 2.4 GHz hotspot and USB tethering, `ViGEmBus` `1.22.0`.

### Passed

- **CI & review:** Host & Android PR CI green; `REVIEW-V12` narrow cross-model audit completed (10 findings addressed across host and Android).
- **Transports:** USB tethering and 2.4 GHz Wi-Fi hotspot both connected and operated cleanly; continuous 1-finger drag produced zero disconnect/reconnect flashes and host logs stayed clean (start/stop markers, zero warnings/errors).
- **PC input gating & controls:** PC input ON/OFF toggle (default off in fresh config/unit tests), tray quick-switch, and tray-owned `NativeWindow` global hotkeys (`Ctrl+Alt+Shift+P/C/K`, including closed to tray) verified.
- **Portrait `Media & Mouse` preset:** Non-DSU portrait orientation, 15% right-edge vertical scroll strip, 1-finger drag, 2-finger scroll/tap, vector media/volume icons, and deferred tap / double-tap-and-drag (text selection and window title-bar drag) verified; `Native (DSU / PS4)` is disabled on portrait layouts pending `v1.5.0`.
- **Hardware bindings:** Physical button capture (system keys ignored), per-layout Volume Up/Down mapping (`GamepadButton` and PC `Key`/`MouseButton`), undo/redo, persistence across restart, pass-through when inactive, and precedence over the global volume toggle verified on `SM-G990B2` (global volume toggle subsequently removed).
- **UI & UX polish:** `Xbox` → `DualSense` → `Switch` preset order (`Media & Mouse` below `GameCube`), 3-mode `Motion` card (`Off` | `Sticks` | `Native (DSU / PS4)`), `New layout` listing Blank + all 8 presets, `Connect` layout chip auto-scroll, select edited layout on save, 2-row portrait editor toolbar, `HardwareBindingsDialog` padding cleanup, `PairingScreen` back navigation, strict `DeviceId` `Connected` badge matching, escaped tray `&` label, and `ScrollBar` thumb-drag fix (no custom middle-click auto-scroll).
- **Visualizer & safety:** Xbox Guide pill in the host visualizer, stuck-key/button release on disable/layout-switch/background/disconnect, and a 5-minute gamepad regression check passed.
- **Packaged `v1.2.0-beta.1` artifacts:** Verified before promotion to `v1.2.0` (`PhantomPad-Setup-1.2.0-beta.1.exe` and signed `app-release.apk`).

### Not Tested

- Elevated/admin windows on Windows (blocked by `UIPI` when running unelevated).
- Cross-version compatibility against `v1.0` / `v1.1` hosts.
- Gaming phone physical L/R shoulder triggers (Volume Up/Down verified only on `SM-G990B2`).
- Clean Windows 10/11 VM install/upgrade and non-`SM-G990B2` Android phones.
- Host OS-suspend hook without phone `Bye`.

## Pre-Release QA Record — `v1.3.0-beta.1`

- **Date:** `2027-01-02`
- **QA-Tested Commit:** `0c5350c` (immediately before the `v1.3.0-beta.1` version/docs bump)
- **Environment:** Dev Windows 11 Pro PC (`26H2`, Build `26300`, x64, `v1.2.0` host unchanged) + Samsung Galaxy S21 FE (`SM-G990B2/DS`, Android 16 / One UI 8.0), Realtek RTL8723B 2.4 GHz hotspot and USB tethering, `ViGEmBus` `1.22.0`.

### Passed

- **CI & review:** Host & Android PR CI green; `REVIEW-V13` narrow 9-file cross-model audit completed (0 High, 4 Medium, 4 Low; findings resolved in `V13.6`, Companion `Sticks` opt-in recorded in `D-058`).
- **Sticks & triggers (`V13.1`, `V13.3`, `V13.7`, `V13.8`):** `Axial` vs `Radial` stick feel and `30%` `outerDeadzone` early saturation verified; `LT` `BUTTON` sticky toggle latch verified; `RT` `SLIDER` `HORIZONTAL_RIGHT` auto-default (no Quick Settings shade conflict), rounded-rect clipped live-only fill, immediate white lock pip on lift, `60%` hair-trigger saturation, and deadzone/start-edge unlock verified.
- **Conditional `TILT` & labels (`V13.2`, `V13.3`, `V13.7`):** `Racing` `TILT` visibility/gating in `Sticks` + tilt mode verified (hidden in `Off` and `DSU`); editor `Tilt switch` assignment/undo verified; round-button label auto-fit (`TILT OFF` / `TILT ON`) verified on `SM-G990B2`.
- **Quick Control Drawer, Display & alignment (`V13.4`, `V13.6`, `V13.7`, `V13.8`):** `Menu` pill centered to `safeBounds.centerX` across `Xbox`, `Switch`, and `Motion Companion`; Back closes drawer before disconnect; live landscape/portrait layout switch and portrait DSU block verified; pad-only toggle reset on drawer open and immediate neutral emit on background verified; centered `Auto-dim` buttons, manual/auto dim, tap-to-wake, and `BRIGHTNESS_OVERRIDE_NONE` restore on Home/background verified.
- **Motion Companion (`V13.5`–`V13.8`):** Connect-tab and drawer entry, pitch-black OLED HUD, zero pad output in `Native (DSU / PS4)`, `Sticks` mode opt-in without overwriting normal layout overrides, immunity to underlying layout `HOLD` switches, `D-042` USB-right lock, 30 s default auto-dim fallback, 2D gravity tilt dot Y-axis parity with PC visualizer, and immediate local `Recenter` zeroing verified.
- **Regression:** `D-042` rotation lock stability and 2.4 GHz hotspot smoke check passed.
- **Packaged `v1.3.0-beta.1` artifacts:** Release workflow green; `PhantomPad-Setup-1.3.0-beta.1.exe`, `app-release.apk`, and `SHA256SUMS.txt` published with matching SHA-256 hashes (not downloaded/installed locally; verify packaged build on final `v1.3.0`).

### Not Tested

- Local install/upgrade check of packaged `v1.3.0-beta.1` binaries (hashes verified only; run on final `v1.3.0`).
- Clean-install `Xbox` default verified visually after uninstall/reinstall (unit-tested in `LayoutPresetsTests`; verify during signed `v1.3.0` APK install).
- Continuous 60 s `OledBurnInShift` visual pixel displacement (unit-tested in `TiltSwitchAndOledShiftTests`; Editor visually static).
- DSU emulators other than Eden, non-`SM-G990B2` Android phones, and Windows 10 hosts.