# PhantomPad Roadmap

PhantomPad follows [Semantic Versioning](https://semver.org/):
- **Patch (`v1.0.x`)**: bug fixes, diagnostics polish, and `.NET 10` security rebuilds.
- **Minor (`v1.x.0`)**: backwards-compatible feature releases grouped by theme.
- **Major (`v2.0.0+`)**: breaking protocol, layout, or default driver-backend changes.

Releases are shipped when tested and ready on real hardware—there are no fixed calendar dates.
Supported means verified on real hardware (`docs/TESTING.md`); other platforms are tracked via
the compatibility tracker issue.

## Shipped

### `v1.1.0` — Native PlayStation Gyro & Live Tester (shipped 2026-12-27)
- Diagnostics polish: report `N/A` for Wi-Fi fields when no wireless adapter is present (#1) and add start/stop markers to daily logs (#2).
- DualShock 4 emulation (`ViGEmBus` extended report) with native gyro, accelerometer, and touchpad for PC games and Steam Input — zero new drivers.
- Internal virtual-pad backend interface to keep future backends cleanly decoupled.
- Built-in PC Live Input & Motion Visualizer (sticks, triggers, buttons, rumble test, DS4 touchpad, DSU tilt).
- DS4 lightbar colour swatch in the PC Visualizer (keeps Protocol v1 100% compatible).

### `v1.2.0` — PC Input: Keyboard, Media & Mouse (shipped 2026-12-28)
- Additive Protocol v1 `KEYBOARD` (`0x03`) and `MOUSE` (`0x04`) frames gated by authenticated `CONFIG` negotiation (`FEATURE_PC_INPUT`).
- Default-OFF, unelevated Windows `SendInput` sink with strict allowlist/blocklist, tray quick-switch controls, and optional global hotkeys.
- Xbox `Guide` button pill in the PC Live Input & Motion Visualizer.
- Non-DSU portrait `Media & Mouse` layout preset with dedicated scroll strip and deferred tap / double-tap-and-drag gestures.
- Per-layout physical phone button mapping (`hardwareBindings`), 3-mode Motion card (`Off`, `Sticks`, `Native (DSU / PS4)`), and Xbox-first preset order.

### `v1.3.0` — In-Game Feel & Companion Mode (shipped 2027-01-02)
- 100% Android-only release (`Protocol v1` and `host/` untouched; `schemaVersion = 1` strictly additive).
- In-session Quick Control Drawer (`Menu` pill replacing standalone `Exit`) to recenter gyro, swap layout, toggle motion mode, adjust brightness, toggle Motion Companion, and disconnect.
- Stick deadzone shape (`Radial` / `Axial`) and outer deadzone, sticky/locking triggers with hair-trigger thresholds and directional horizontal/vertical slider axis, and conditional `TILT` button (Racing preset).
- Play-only OLED burn-in protection, manual/auto screen-on dim, and Xbox as the fresh-install default layout.
- Gyro-only **Motion Companion** mode for pairing phone motion with a physical controller.

## Next

### `v1.4.0` — Layout Studio & Personalization
- Per-layout control scale slider.
- One-tap left-handed / mirror layout flip.
- Editor multi-select, align, and distribute controls.
- Full layout pack export/import (`.phantompack`).
- Optional per-layout wallpaper and custom icons (stored outside the 256 KiB layout JSON).
- Duplicate phone display-name UX cleanup after Android reinstall/re-pair (keeping `DeviceId`-keyed trust: show short `DeviceId`/key suffix or pairing date + optional confirm-to-remove prompt when pairing a matching display name; never auto-evict silently).

## Planned (Single-Phone & Desktop Testable)

### `v1.5.0` — Portrait DSU Motion & Wii Remote
- Builds on non-DSU portrait layout support shipped in `v1.2.0` with an original Wii Remote preset.
- Verified portrait DSU axis mapping (pose table + tests) and Dolphin setup guide.

### `v1.6.0` — Protocol v2, Link Diagnostics & Distribution
- Negotiated Protocol v2 additions: hardware sensor timestamp in `STATE` and phone battery % / charging status on PC.
- Live 60-second latency sparkline and plain-language link advisor.
- Optional DS4 lightbar edge glow on phone.
- Smart USB upgrade prompt when plugging in USB tethering mid-session (never switches silently).
- QR pairing (on-demand camera permission, retaining security verification).
- Package-manager distribution (`WinGet`, `Scoop`, portable Windows `.zip`, `Obtainium` / `IzzyOnDroid`).

### `v1.7.0` — Automation & Per-Game Profiles
- Per-game automatic layout switching (reads foreground executable name only).
- Macros: turbo, hold-lock, timed sequences, and input recorder (strict cancel/rate limits; single-player/co-op caveat).

### `v1.8.0` — Linux Host Support (`uinput`)
- Desktop Linux host reusing `PhantomPad.Core` with the built-in kernel `/dev/uinput` interface (no third-party kernel driver).
- Verified target: Ubuntu 24.04 LTS-based desktop Linux (Zorin OS). Docked Steam Deck / SteamOS remains unverified until tested.

## Planned (Multi-Phone Hardware Required)

### `v1.9.0` — Multi-Phone Local Co-op
- Up to 4 simultaneous phones with sticky device-ID slots and per-slot DSU motion.
- PC player list with **Identify** (short rumble), Player badge on each phone, and a clear 4-player cap message.

### `v1.10.0` — Split Two-Phone Wii Remote + Nunchuk
- Wii Nunchuk portrait preset and Dolphin controller profile template pairing two separate DSU slots (`DSUClient/0/` and `DSUClient/1/`).

## Ongoing Maintenance
- **Code signing**: SignPath Foundation application (unsigned releases documented until approved).
- **`.NET 10` servicing**: Patch releases on security advisories or at least quarterly.
- **Android 17 (`targetSdk 37`)**: Deferred until an Android 17 test device or tester is available (`ACCESS_LOCAL_NETWORK` is already declared).

## Exploring / Monitoring
- **Optional `VIIPER` backend (USB/IP)**: Monitored for API stability and `usbip-win2` maturity before adoption (or if a future Windows update breaks `ViGEmBus`).
- **Native DualSense / Edge & Switch 2 Pro**: Depends on `VIIPER`.

## Not Planned
- `.mlo` third-party layout importer (undocumented format).
- BLE transport (2.4 GHz hotspot without mobile data already meets target; Bluetooth PAN tethering remains documented for slow games).
- Remote/internet play, accounts, telemetry, or anti-cheat bypasses.