# Changelog

All notable changes to PhantomPad are documented in this file.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and headings match the section parser in `.github/workflows/release.yml` (`## [<version>]`).

## [Unreleased]

- No unreleased changes yet.

## [1.3.0-beta.1] - 2027-01-02

### Added
- Optional stick `deadzoneShape` (`RADIAL` / `AXIAL`) and `outerDeadzone` (`0.0`–`0.5`, validated `deadzone + outerDeadzone < 0.99`) in `schemaVersion = 1` with editor controls and v1.2-identical defaults.
- Optional trigger `hairTriggerThreshold` and zero-allocation `sticky` lock/unlock (`BUTTON` toggle latch and `SLIDER` hold-last-value with deadzone/start-edge unlock), `SLIDER` `Slide axis` selector (auto-defaulting `HORIZONTAL_RIGHT` when `w > h`), clipped directional fill bar, and instant lock-pip redraw.
- Conditional `TILT` button (`LayoutAction.TiltSwitch` + `visibleWhen.tiltEnabled` for `STICK` mode with tilt enabled), `TOGGLE`/`HOLD` gating, conditional `TILT` button on the `Racing` preset, and editor/canvas support with zero-allocation label auto-fit.
- In-session Quick Control Drawer (`Menu` pill, 150 ms flat fade, immediate input reset on open/layout switch, Back closes drawer first, `Recenter`, live layout and 3-mode motion switcher with portrait DSU guard, `Motion Companion`, `Dim screen`, and `Disconnect`).
- Manual and persisted `Auto-dim screen when idle` (`Off` / `30 s` / `60 s` / `2 min`, tap-to-wake, guaranteed `BRIGHTNESS_OVERRIDE_NONE` restore on pause/stop/exit/dispose) and Play-only zero-allocation `OledBurnInShift` (`±2 dp` every 60 s, default ON).
- Gyro-only **Motion Companion** mode (Connect tab entry and Quick Drawer live switch, pitch-black OLED HUD, 2D gravity tilt indicator matching the PC visualizer with local `Recenter`, `>=56 dp` `Recenter`/`Dim screen` buttons, 30 s default auto-dim fallback, neutral pad state with empty widget list, non-destructive ephemeral motion overrides, DSU zero-stick guard, and USB-right landscape lock).

### Changed
- Set fresh-install default layout and `byId` fallback to `xbox` instead of `switch`.
- Aligned the bottom-centre `Menu` pill and `Back` hint to `safeBounds.centerX` and padded `Motion Companion` for display cutouts.
- Updated `docs/LAYOUT_FORMAT.md` for additive `schemaVersion = 1` fields and removed the stale global volume-button toggle reference.

### Fixed
- Completed `REVIEW-V13` hardening: cleared pad-only toggle buttons in `resetAll()`, emitted neutral `PadState` and PC-input releases before nulling `outputSink` on background/`onStop()`, unified the `D-042` DSU orientation lock predicate, replaced per-call `StickSample` allocation with cached computation, added `@Volatile`/locked Companion HUD reads, and removed duplicate dim-controller dispose cleanup.
- Center-aligned `Auto-dim screen when idle` labels with equal-width `Box` buttons.
- Fixed `SLIDER` trigger rounded-rect fill clipping, live-only fill rendering, deadzone unlock, and immediate lock-pip redraw when lock state flips without a numeric trigger change.
- Fixed Motion Companion DSU 2D tilt dot Y-axis sign parity and immediate local `Recenter` zeroing.

## [1.2.0] - 2026-12-28

### Added
- Additive Protocol v1 `KEYBOARD` (`0x03`) and `MOUSE` (`0x04`) frames gated by authenticated `CONFIG` negotiation (`FEATURE_PC_INPUT` `0x0004`), keeping v1.0/v1.1 protocol compatibility.
- Default-OFF, unelevated Windows PC input sink (`WindowsPcInputSink`) with strict key allowlist/blocklist preserving `Alt+Tab` while blocking dangerous OS shortcuts.
- Tray quick-switch controls and tray-owned `NativeWindow` global hotkeys for toggling PC input and switching modes without requiring the main window to stay open.
- Xbox Guide button pill in the host `Live input & motion` visualizer.
- Non-DSU `PORTRAIT` layout support and redesigned portrait `Media & Mouse` preset featuring a dedicated scroll strip and deferred tap / double-tap-and-drag gestures.
- Schema v1 per-layout `hardwareBindings` capture and mapping for physical phone buttons (e.g. volume keys).

### Changed
- Upgraded Android's Motion settings card to a 3-mode selector (`Off`, `Sticks`, `Native (DSU/PS4)`) with updated preset ordering (5th preset: `Media & Mouse`) and per-preset motion defaults.
- Switched the layout editor toolbar to a 2-row layout in portrait orientation (keeping 1-row in landscape).

### Fixed
- Added `BackHandler` support on `PairingScreen` and auto-scroll to the selected layout pill on the `Connect` tab.
- Fixed `Connected` notification matching by `DeviceId`, tray menu ampersand rendering, and WPF `ScrollBar` thumb-drag handling.
- Completed `REVIEW-V12` hardening across PC input gating, stuck-key release, layout validation, and editor/session edge cases.

## [1.1.0] - 2026-12-27

### Added
- DualShock 4 (Native gyro) virtual controller mode using the existing ViGEmBus 1.22.0 driver (`IVirtualPadBackend` seam, zero-allocation 63-byte `Ds4ReportExBuilder`, and `ViGemDs4Pad` with Protocol v1 unchanged).
- Unified Virtual controller settings card nesting the optional Emulator motion server (DSU) toggle and port under Xbox 360; DSU auto-pauses in DualShock 4 mode while preserving your saved preference.
- Collapsible Live input & motion visualizer in PC Settings (sticks, triggers, buttons, D-pad, 2D tilt/gyro indicator, live DS4 lightbar RGB swatch, and 200 ms Test rumble button) with a 4-way gated 30 Hz timer to keep idle overhead near zero.
- Start and stop markers with version and PID in daily host log files (closes #2).

### Changed
- Renamed Android's motion output label from `Emulators (DSU)` to `Native motion (DSU / PS4)` with updated helper copy (underlying `MotionOutput.DSU` / `"dsu"` JSON value unchanged for v1.0.0 layout compatibility).
- Updated `README.md` and `docs/DSU.md` with DualShock 4 native gyro setup, Steam Input on/off guidance, and single-motion-source emulator notes.
- Added a flat dark-themed WPF ScrollBar style using `DesignTokens`.

### Fixed
- Report `N/A (no Wi-Fi adapter)` for Wi-Fi power-saving state, band, and radio type on PCs without a Wi-Fi adapter (closes #1).
- Fixed mobile-data toggle reconnect churn: skip UDP socket rebind when the local IPv4 interface/subnet signature is unchanged, close/dispose before rebinding to prevent `WSAEADDRINUSE`, ignore cellular-only Android callbacks while the active LAN is valid, and deduplicate same-session `Connected` notifications.
- Hardened rebind serialization, controller-switching rollback/lifecycle locking, DSU stop/resume race handling, ViGEm handle disposal order, and Android network-signature tracking.
- Replaced deprecated DS4 `FeedbackReceived` with an `AwaitRawOutputReport` background loop and flag-gated output report parsing to eliminate lightbar swatch stalling.

## [1.0.0] - 2026-12-23

### Added
- Graphite/red design token system across PC and Android with bundled Geist and Geist Mono fonts and updated app/launcher icons (P12.0).
- Inno Setup 6 Windows installer (`PhantomPad-Setup-1.0.0.exe`) with scoped inbound UDP `45821` firewall rule (`Private`, `LocalSubnet`, `PhantomPad.App.exe` only), optional `HKCU` startup entry, and conditional SHA-256-verified ViGEmBus `1.22.0` driver install (P12.1).
- Android release build script with R8 shrinking/minification, keystore signing support, and `apksigner` verification (P12.2).
- Tag-triggered GitHub Actions release workflow (`.github/workflows/release.yml`) staging the Windows installer, signed APK, `SHA256SUMS.txt`, and changelog notes (P12.3).
- Project documentation, security policy, contributing guide, expanded third-party notices, and GitHub issue templates (P12.4).

### Changed
- Standardized `USB tethering` and `Bluetooth tethering` labels across the PC host and Android apps.
- Reordered built-in presets to `Xbox` -> `Switch` -> `DualSense`; updated `Switch` preset defaults to `Emulators (DSU)` + `Always`.
- Updated Android Settings and tab chrome with shared tab header alignment, Motion layout pill with a single active description (hiding the gyro slider when Off), `Refresh rate` note, and `Display` placed above `Paired PCs`.
- Updated host pairing and connection status presentation with rounded status alert boxes, 6-slot code placeholder, `Connect`/`Network` badge parity, and no IP address shown in the `Found` banner.

### Fixed
- Resolved REVIEW-12 backup, CI secrets, pinning, and helper findings (`e76522c`).
- Fixed Pause/Resume vs. active pairing state sync and stopped a leaked pairing countdown timer on the PC host.
- Fixed cross-thread `Network` remediation UI updates via the WPF `Dispatcher`.
- Fixed soft keyboard (IME) inset scrolling on Android forms.
- Added phone Wi-Fi hotspot detection, multi-transport discovery ranking (`USB tethering` > `Wi-Fi hotspot` > `Bluetooth tethering`), and `Find PC` retry stability guards.

## [0.11.0-beta.1] - 2026-12-22

*(Gate 11 tag `v0.11.0-beta.1` recorded in `PROGRESS.md`)*

### Added
- On-device landscape layout editor, property sheet, draft autosave/recovery, and undo/redo history (Phase 11).
- 7 read-only built-in JSON layout presets with "Duplicate to edit" workflow and rename/management UI (Phase 11).
- Layout import/export (`.phantomlayout`, 256 KiB cap) with validation and fuzz tests (Phase 11).

## [0.10.0-beta.1] - 2026-12-20

*(Gate 10 tag `v0.10.0-beta.1` recorded in `PROGRESS.md`)*

### Added
- WPF single-window PC host app with left navigation rail (`Connect`, `Phones`, `Network`, `Settings`, `About`) while keeping the WinForms tray icon (Phase 10).
- Unified host views for driver banner, pairing card, trusted device management, network diagnostics, and DSU status (Phase 10).

## [0.9.1-beta.1] - 2026-12-19

*(Gate F5 tag `v0.9.1-beta.1` recorded in `PROGRESS.md`)*

### Added
- Loopback-only (`127.0.0.1:26760`) Cemuhook DSU (`v1001`) motion server for PC emulators (Phase F5).
- USB-right landscape axis conversion verified in the Eden emulator and documented in `docs/DSU.md` (Phase F5).
- Per-layout motion overrides stored by layout ID (Phase F5).

## [0.9.0-beta.1] - 2026-12-16

*(Gate 9 tag `v0.9.0-beta.1` recorded in `PROGRESS.md`)*

### Added
- Gyro-to-right-stick aiming with 1-Euro filter, tilt steering, 3-second gyro bias calibration, and 60-second drift self-check (Phase 9).
- Verified continuous 125 Hz (8 ms) motion sensor streaming within power/thermal budgets (see `docs/PERF.md`).

## [0.8.0-beta.1] - 2026-12-15

*(Gate 8 tag `v0.8.0-beta.1` recorded in `PROGRESS.md`)*

### Added
- Android Compose controller canvas, 3-tab shell (`Connect`, `Layouts`, `Settings`), dark theme, and `FIXED` default stick origin (Phase 8).
- Press haptics and PC-to-phone rumble forwarding (Phase 8).
- Removed hand-written cipher from P8.4 in P8.4-1 (see D-040).

## [0.7.0-beta.1] - 2026-12-13

*(Gate 7 tag `v0.7.0-beta.1` recorded in `PROGRESS.md`)*

### Added
- Windows tray app, single-instance guard, DPAPI-protected trusted store, settings persistence, rolling logs, and secret-free diagnostics zip bundle (Phase 7).
- `NetworkCheck` diagnostics and whitelisted elevated remediation tasks (`SetPrivate`, `AddFirewall`, `RemoveFirewall`) (Phase 7).

## [0.6.0-beta.1] - 2026-12-13

*(Gate 6 tag `v0.6.0-beta.1` recorded in `PROGRESS.md`)*

### Changed
- Evaluated Bluetooth RFCOMM (`docs/spikes/bluetooth.md`); cancelled P6.2–P6.5 RFCOMM transport due to ~100 ms input batching and ~198 ms median RTT on the reference dongle (D-028, D-035).
- Documented Bluetooth PAN tethering as a fallback for slow-paced games only (median RTT ~30 ms, spikes 100–350 ms).

## [0.5.0-beta.1] - 2026-12-12

*(Gate 5 tag `v0.5.0-beta.1` recorded in `PROGRESS.md`)*

### Added
- Subnet-based LAN discovery, multi-host resolution, USB tethering parity, and socket supervision/rebind after network changes (Phase 5).
- Enabled DSCP EF (`0xB8`) traffic class by default on Android controller UDP sockets after Run B cut hotspot download RTT p99 by >60% (D-036).
- StabilityLab fault matrix and 30-minute soak runner (Phase 5).

## [0.4.0-alpha.1] - 2026-12-11

*(Gate 4 tag `v0.4.0-alpha.1` recorded in `PROGRESS.md`)*

### Added
- `Noise_XX_25519_ChaChaPoly_SHA256` pairing (6-digit code comparison, 120 s window, 3-attempt limit) and `Noise_IK_25519_ChaChaPoly_SHA256` reconnect using Torann `0.3.2` on both Windows and Android (Phase 4).
- ChaCha20-Poly1305 AEAD transport with 17-byte header AAD, 64-entry anti-replay window, rate limiting, and DPAPI / Android Keystore key protection (Phase 4).

## [0.3.0-alpha.1] - 2026-12-04

*(Gate 3 tag `v0.3.0-alpha.1` recorded in `PROGRESS.md`)*

### Added
- First playable Android-to-Windows controller baseline over local UDP (`--dev-link`, later excluded from Release builds) with touch input and stats CSV logging (Phase 3).

## [0.2.0-alpha.1] - 2026-12-04

*(Gate 2 tag `v0.2.0-alpha.1` recorded in `PROGRESS.md`)*

### Added
- ViGEmBus Xbox 360 virtual pad integration behind `IVirtualPad`, `PadLifecycle`, `StateReceiver`, `FakePhone`, and `FaultProxy` tools (Phase 2).

## [0.1.0-alpha.1] - 2026-12-04

*(Gate 1 tag `v0.1.0-alpha.1` recorded in `PROGRESS.md`)*

### Added
- Normative v1 binary wire protocol (`docs/PROTOCOL.md`), golden hex vectors, Kotlin/C# zero-alloc codecs, `StateSender`, and reliable control mini-channel (Phase 1).
