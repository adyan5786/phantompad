<div align="center">

<h1>PhantomPad</h1>

<p>Android phone → local Xbox 360 / DualShock 4 controller and optional PC keyboard, media &amp; mouse input for Windows 10/11 over shared Wi-Fi, hotspot, USB tethering, or Bluetooth tethering — no internet, no accounts, no telemetry.</p>

<p>
  <a href="https://github.com/Adyan5786/phantompad/releases/latest"><img src="https://img.shields.io/github/v/release/Adyan5786/phantompad?style=flat-square&amp;label=release&amp;color=dc2626" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-24292f?style=flat-square" alt="License: GPL-3.0-or-later"></a>
  <img src="https://img.shields.io/badge/Windows-10%2F11%20x64-24292f?style=flat-square" alt="Windows 10/11 x64">
  <img src="https://img.shields.io/badge/Android-12%2B-24292f?style=flat-square" alt="Android 12+">
</p>

<p>
  <a href="#key-features">Features</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#installation">Install</a> ·
  <a href="#setup-guides">Setup</a> ·
  <a href="#measured-performance-reference">Performance</a> ·
  <a href="#security-summary">Security</a> ·
  <a href="#documentation">Docs</a> ·
  <a href="ROADMAP.md">Roadmap</a>
</p>

</div>

## Key Features

- **Virtual Xbox 360 or DualShock 4 controller** on Windows via ViGEmBus (1.22.0, bundled in the installer).
- **Encrypted local link** using Noise XX pairing (6-digit code comparison) and Noise IK reconnect over a single UDP port (`45821`).
- **Multiple local transports**: shared Wi-Fi, 5 GHz or 2.4 GHz phone Wi-Fi hotspot, USB tethering, and Bluetooth tethering.
- **Custom touch layouts**: 8 built-in read-only presets — Xbox (**fresh-install default**), DualSense (Native + Always), Switch (Native + Toggle), GameCube, portrait Media & Mouse, FPS, Racing, and Minimal — plus non-DSU portrait layout support, per-layout physical phone button mapping (`hardwareBindings`), stick deadzone shape (`Radial` / `Axial`) and outer deadzone, sticky/locking triggers with hair-trigger threshold and directional horizontal/vertical slider axis, a conditional `TILT` button (Racing preset), and an on-device layout editor with import/export (`.phantomlayout`, `schemaVersion = 1` strictly additive, max 256 KiB; importer also accepts `.phantomlayout.json`).
- **In-session feel & Motion Companion (`v1.3.0`, released 2027-01-02)**: Android-only update (Protocol v1 and Windows host unchanged) adding the in-session Quick Control Drawer (`Menu` pill replacing standalone `Exit`), Play-only OLED burn-in protection, manual/auto screen-on dim, and a gyro-only **Motion Companion** mode.
- **Optional PC keyboard, media & mouse input**: Default OFF, unelevated Windows `SendInput` with a strict allowlist/blocklist, tray quick-switch controls, and optional global hotkeys.
- **Motion controls**: Phone gyro-to-right-stick aiming, tilt steering, 3-second gyro bias calibration, native **DualShock 4 (Native gyro)** mode, and an optional loopback-only Cemuhook DSU (`v1001`) motion server (`127.0.0.1:26760`) for PC emulators.
- **Haptics & rumble**: Phone press haptics and PC-to-phone rumble forwarding (rate-limited up to 30 Hz).
- **Diagnostics without secrets**: Daily rolling logs and a diagnostics zip bundle (keys, pairing codes, and full packets are never logged).

## Screenshots

### Windows PC

<div align="center">
<table>
  <tr>
    <td align="center" width="420">
      <img src="docs/screenshots/pc-connect.png" width="400" alt="PC Connect page showing USB tethering status and pairing"><br>
      <sub><i>Connect — USB tethering status &amp; pairing</i></sub>
    </td>
    <td align="center" width="420">
      <img src="docs/screenshots/pc-phones.png" width="400" alt="PC Phones page showing trusted device management"><br>
      <sub><i>Phones — trusted device management</i></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="420">
      <img src="docs/screenshots/pc-network.png" width="400" alt="PC Network page showing adapters and firewall status"><br>
      <sub><i>Network — adapters &amp; firewall status</i></sub>
    </td>
    <td align="center" width="420">
      <img src="docs/screenshots/pc-settings.png" width="400" alt="PC Settings page showing startup, DSU, and advanced options"><br>
      <sub><i>Settings — startup, DSU &amp; advanced</i></sub>
    </td>
  </tr>
</table>
</div>

### Android Phone — Landscape

<div align="center">
<table>
  <tr>
    <td align="center" width="420">
      <img src="docs/screenshots/phone-controller.png" width="400" alt="Android Controller screen during live play with motion toggle"><br>
      <sub><i>Controller — live play with motion toggle</i></sub>
    </td>
    <td align="center" width="420">
      <img src="docs/screenshots/phone-editor.png" width="400" alt="Android Layout Editor with grid and selected widget"><br>
      <sub><i>Layout Editor — grid &amp; selected widget</i></sub>
    </td>
  </tr>
</table>
</div>

### Android Phone — Portrait

<div align="center">
<table>
  <tr>
    <td align="center" width="210">
      <img src="docs/screenshots/phone-connect.png" width="195" alt="Android Connect tab"><br>
      <sub><i>Connect</i></sub>
    </td>
    <td align="center" width="210">
      <img src="docs/screenshots/phone-layouts.png" width="195" alt="Android Layouts tab"><br>
      <sub><i>Layouts</i></sub>
    </td>
    <td align="center" width="210">
      <img src="docs/screenshots/phone-motion.png" width="195" alt="Android Haptics and Motion settings"><br>
      <sub><i>Haptics &amp; Motion</i></sub>
    </td>
    <td align="center" width="210">
      <img src="docs/screenshots/phone-settings.png" width="195" alt="Android Calibration, Display, and Paired PCs settings"><br>
      <sub><i>Calibration, Display &amp; Paired PCs</i></sub>
    </td>
  </tr>
</table>
</div>

<sub>See <a href="docs/screenshots/README.md">docs/screenshots/README.md</a> for capture guidelines.</sub>

## System Requirements

- **PC Host**: Windows 10 or Windows 11 (x64). ViGEmBus `1.22.0` is bundled in the installer and installed automatically if missing or older.
- **Android Phone**: Android 12 or newer (`minSdk 31`, `targetSdk 36`).
- **Link**: Shared Wi-Fi, phone Wi-Fi hotspot, USB tethering cable, or Bluetooth tethering. No internet access is required.

Verified so far: **Windows 11** (including clean Build `26300.9457` installs with no pre-installed .NET runtime, fresh ViGEmBus `1.22.0`, and Memory Integrity **On** and **Off**) and **Samsung Galaxy S21 FE (`SM-G990B2`) on Android 16**; Windows 10, Android 12–15, 5 GHz hotspot, stock gesture navigation, and other DSU-capable emulators are best effort / untested until confirmed — reports welcome via GitHub Issues.

## Installation

### PC (Windows)

1. Download the latest `PhantomPad-Setup-<version>.exe` from the [Releases](https://github.com/Adyan5786/phantompad/releases) page alongside `app-release.apk` and `SHA256SUMS.txt` (`v1.3.0` is an Android-only release; Protocol v1 and the Windows host are unchanged since `v1.2.0`).
2. Run the installer. Because the installer is currently unsigned, your browser may flag the download (for example, Microsoft Edge shows an unknown/uncommon download prompt — you can verify `SHA256SUMS.txt` below before keeping it), and Windows SmartScreen may show a warning — click **More info → Run anyway**.
3. Accept the **one-time UAC prompt**. Admin rights are used during setup to install ViGEmBus `1.22.0` (if needed) and add the scoped Windows Firewall rule.
4. Once installed, PhantomPad launches **non-elevated** as your normal user account and lives in the system tray / main window.

To uninstall, use **Settings → Apps → Installed apps → PhantomPad**. The ViGEmBus removal prompt defaults to **No** (keeping the shared driver), the firewall rule is removed, and your settings/logs in `%LOCALAPPDATA%\PhantomPad` are preserved.

### Phone (Android)

1. Download `app-release.apk` from the [Releases](https://github.com/Adyan5786/phantompad/releases) page onto your phone.
2. Open the APK file. If prompted, allow **Install unknown apps** for your browser or file manager.
3. Finish installing PhantomPad. On Android 17+ (API 37+), grant the local network permission when prompted.

<details>
<summary>Verify release downloads (optional)</summary>

In PowerShell (Windows), inside the folder containing your downloaded files and `SHA256SUMS.txt`:

```powershell
Get-Content SHA256SUMS.txt | ForEach-Object {
  $expected, $file = $_ -split '\s+', 2
  $actual = (Get-FileHash $file -Algorithm SHA256).Hash.ToLower()
  if ($actual -eq $expected.ToLower()) { "OK: $file" } else { "MISMATCH: $file" }
}
```

On Bash/Linux/macOS:

```bash
sha256sum -c SHA256SUMS.txt
```

To verify the Android APK signature (requires `apksigner` from Android SDK Build-Tools):

```bash
apksigner verify --print-certs app-release.apk
```

Expected values:
- Signer DN: `CN=PhantomPad`
- Certificate SHA-256: `36b4f8cd0ff43413cf9919255a76100900dd52440ae1c91082d001c4aeba5eec`

</details>

## First Pairing Walkthrough

1. Connect your phone and PC over shared Wi-Fi, a phone hotspot, or USB tethering (see [Setup Guides](#setup-guides) below).
2. On the **PC**, open PhantomPad to the **Connect** page and click **Start pairing** (this opens a **120-second** pairing window with a 3-attempt limit and automatically resumes listening if paused).
3. On the **phone**, open PhantomPad, go to **Connect**, and tap **Pair a new PC** (shows all reachable endpoints on the local link, or enter the PC's local IP manually). For subsequent reconnects, **Find PC** ranks `USB tethering` > `Wi-Fi` / `Wi-Fi hotspot` > `Bluetooth tethering`.
4. Compare the **6-digit verification code** displayed on both the PC and the phone.
5. Confirm on **both** devices only if the codes match — click **Codes match, pair** on the PC and confirm on the phone. Once confirmed, both sides pin each other's static public key and future reconnects happen automatically without a code.

## Setup Guides

Before connecting over Wi-Fi hotspot or LAN:

- Set the Windows network profile for that connection to **Private** (or use the **Network** page in PhantomPad to fix it).
- Turn off **Wi-Fi adapter power saving** in Windows Device Manager / Power Options if your adapter sleeps or drops packets.

### Phone Hotspot (5 GHz recommended)

1. Enable **Mobile Hotspot** on your phone (choose **5 GHz** if your phone and PC Wi-Fi adapter support it; 2.4 GHz works too but is more sensitive to interference).
2. **Keep Mobile Data on** if possible: when Mobile Data is off, Windows marks the hotspot as "No Internet" and WLAN AutoConfig may periodically scan other channels, causing disconnects on single-antenna Wi-Fi dongles.
3. Connect the PC to the hotspot and set the Windows network profile to **Private**.
4. Open PhantomPad on both devices and connect.

> **Note:** Heavy downloads on a 2.4 GHz hotspot can raise controller delay even with DSCP EF (`0xB8`) enabled by default (see [docs/PERF.md](docs/PERF.md) and [docs/NETWORK_NOTES.md](docs/NETWORK_NOTES.md)).

### USB Tethering

1. Connect your phone to the PC with a USB data cable.
2. Enable **USB tethering** on your phone (Settings → Connections / Network & internet → Mobile Hotspot and Tethering → USB tethering).
3. PhantomPad allows USB tethering adapters automatically even if Windows classifies the RNDIS profile as `Public` or `Unknown`.
4. Open PhantomPad on both devices and connect.

### Bluetooth Tethering (slow-paced games only)

Bluetooth tethering works without extra app configuration, though delay spikes occur (measured median round trip ~30 ms, spikes of 100–350 ms in [docs/PERF.md](docs/PERF.md)):

1. Turn on **Bluetooth tethering** on your phone.
2. On the PC, pair your phone, open **Devices and Printers**, right-click the phone, and select **Connect using → Access point** (PAN).
3. Turn **PC Wi-Fi off** if needed so traffic uses the Bluetooth link.
4. Open PhantomPad on both devices and connect.

## Motion Calibration, DualShock 4 Gyro & DSU

- **Gyro bias calibration**: Keep the phone still on a flat surface and run the **3-second gyro calibration** from **Settings → Calibration** on the phone. Calibration is stored per device and checked with a 60-second drift self-check.
- **Per-layout overrides**: A layout's JSON `motion` block is its default; changing **Settings → Motion** edits a per-layout override stored by layout ID. The Motion selector offers 3 modes: **`Off`**, **`Sticks`**, and **`Native (DSU / PS4)`** (Native motion requires a landscape layout). Built-in presets are read-only — use **Duplicate to edit** to customize them.
- **DualShock 4 native gyro**: In PC **Settings → Virtual controller**, select **DualShock 4 (Native gyro)**, and on your phone choose **Native motion (DSU / PS4)** (USB-right landscape). For native-gyro PC games, leave **Steam Input off** so the game reads the DS4 sensor directly; turn **Steam Input on** for games without native DS4 gyro or older XInput-only titles.
- **DSU for PC emulators**: With **Xbox 360 (Recommended)** selected, enable **Emulator motion server (DSU)** in PC **Settings** (off by default; loopback only on `127.0.0.1:26760`) and set your phone's motion output to **Native motion (DSU / PS4)**. Use **either** DualShock 4 gyro **or** DSU in an emulator — never both simultaneously (PhantomPad pauses DSU automatically in DS4 mode). See [docs/DSU.md](docs/DSU.md) for full setup details and the USB-right landscape reference pose table.

## Measured Performance Reference

All values below are exact round-trip (RTT) measurements from [docs/PERF.md](docs/PERF.md) on a Samsung Galaxy S21 FE (`SM-G990B2/DS`, Android 16) and a Windows 11 PC with a 2.4 GHz Realtek RTL8723B dongle. One-way delay is roughly half of RTT.

| Link | Conditions | p50 RTT | p99 RTT | Loss | Longest Gap |
| --- | --- | --- | --- | --- | --- |
| USB tethering | 9m16s active (`--dev-link`) | 3.24 ms | 7.58 ms | 0.00% | 79.79 ms |
| Mobile hotspot (2.4 GHz) | 8m07s active (`--dev-link`) | 4.41 ms | 123.23 ms | 0.00% | 199.55 ms |
| Hotspot + download (EF `0xB8`) | 15m active play, 36.8 Mbps DL | 4.86–18.46 ms | 94.00–148.52 ms | 0.00% | 77.54–140.22 ms |
| Bluetooth tethering | ~14m, PC Wi-Fi off | 30.36 ms | 238.40 ms | 0.00% | 349.15 ms |

## Troubleshooting

- **Phone cannot find PC**: Confirm both devices are on the same local link, check the PC **Network** page to ensure the Windows profile is **Private** (for Wi-Fi/hotspot) and the `PhantomPad` firewall rule is present, or enter the PC's local IP manually during pairing.
- **Hotspot disconnects periodically**: If Mobile Data is off, Windows marks the hotspot "No Internet" and WLAN AutoConfig scans other channels. Keep Mobile Data on during hotspot sessions or switch to USB tethering (see [docs/NETWORK_NOTES.md](docs/NETWORK_NOTES.md)).
- **High latency / lag spikes on Wi-Fi**: Pause large downloads on the PC, turn off Wi-Fi adapter power saving, use a 5 GHz hotspot if supported, or switch to USB tethering.
- **No virtual controller detected**: Confirm ViGEmBus `1.22.0` is installed (the PC **Connect** page shows a banner if missing). Re-run the installer to install it.
- **DSU motion not working in emulator**: Confirm **Xbox 360 (Recommended)** and **Emulator motion server (DSU)** are enabled in PC **Settings** (DSU pauses automatically in DualShock 4 mode), the emulator points to `127.0.0.1` on the configured port (default `26760`), the phone's motion output is set to **Native motion (DSU / PS4)**, and the phone is held in **USB-right landscape**. Never enable both DS4 gyro and DSU in the same emulator.
- **Collecting diagnostics**: Open **Settings → Advanced → Copy diagnostics** in the PC app to export `%LOCALAPPDATA%\PhantomPad\diagnostics\phantompad-diagnostics-*.zip` (recent logs, stats CSVs when available, version info, `NetworkCheck` output, and driver status). Keys, pairing codes, Windows usernames, hostnames, MAC addresses, and public IPs are excluded (private LAN IPs and adapter names are included). Note: `versions.txt` reports Windows 11 Build `26300` as `Microsoft Windows 10.0.26300 (X64)` (standard .NET reporting).

## FAQ

### Why does the installer ask for admin rights?
Admin rights are requested **only** during installation (or when you click a fix button on the **Network** page) to install the ViGEmBus `1.22.0` driver and configure the scoped Windows Firewall rule or network profile. The PhantomPad app itself runs **non-elevated** as your normal user account.

### Why is a firewall rule needed, and what does it allow?
The PC must accept incoming UDP controller packets from your phone. The installer creates a single tightly scoped inbound rule named `PhantomPad`:
- **Protocol / Port**: Inbound UDP `45821`
- **Profile**: `Private` only
- **Remote IP**: `LocalSubnet` only
- **Program**: `PhantomPad.App.exe` only

Uninstalling PhantomPad removes this rule.

### What can and cannot PhantomPad access?
- **Can**: Receive controller input and motion data from paired phones over your local link; expose an Xbox 360 or DualShock 4 virtual pad via ViGEmBus; optionally serve DSU motion data on `127.0.0.1:26760`; optionally send opt-in unelevated PC keyboard, media, and mouse input via `SendInput` (default OFF, UIPI blocks elevated windows); store its own encrypted keys, settings, layouts, and rolling logs under `%LOCALAPPDATA%\PhantomPad` and Android app storage.
- **Cannot**: The protocol has no access to your files, screen, clipboard, camera, microphone, or running processes, and it never connects to the internet.

## Privacy

PhantomPad has **no telemetry, no accounts, and no internet access**. All communication stays strictly on your local shared Wi-Fi, Wi-Fi hotspot, USB tethering, or Bluetooth tethering link (plus optional `127.0.0.1` loopback for DSU). Keys, pairing codes, and full packets are never written to logs.

## Security Summary

- **Cryptography**: `Noise_XX_25519_ChaChaPoly_SHA256` for pairing (6-digit visual code comparison) and `Noise_IK_25519_ChaChaPoly_SHA256` for reconnect via Torann `0.3.2` (MIT). ChaCha20-Poly1305 AEAD transport with 17-byte header AAD and a 64-entry anti-replay sliding window.
- **Pinned trusted devices**: Host keys are stored sealed with Windows DPAPI (`CurrentUser`); phone keys are wrapped by Android Keystore AES-GCM. Unauthenticated, unknown, or revoked senders are silently dropped.
- **Network & privilege isolation**: Scoped inbound UDP `45821` firewall rule (`Private`, `LocalSubnet`, `PhantomPad.App.exe` only); per-packet interface checks; elevated helper actions are restricted to a strict whitelist (`SetPrivate`, `AddFirewall`, `RemoveFirewall`).
- **Input safety**: Non-throwing protocol parsers with a 512-byte max frame ceiling; layout JSON files are strictly validated with a **256 KiB** size cap before parsing.
- **Opt-in PC input**: Disabled by default (`OFF`) and gated by authenticated `CONFIG` negotiation (`FEATURE_PC_INPUT`). Uses unelevated `SendInput` (respecting Windows UIPI boundaries), a strict key allowlist/blocklist, and automatic lifecycle `ReleaseAll` on disconnect, disable, or session change.
- **Reporting vulnerabilities**: See [SECURITY.md](SECURITY.md). Full threat model in [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md).

## Known Limits

- Windows and Android only.
- Online games with anti-cheat are not supported.
- Opt-in PC keyboard, media, and mouse input runs unelevated (`SendInput`), so Windows UIPI blocks input to elevated windows (such as Task Manager or apps run as Administrator).
- Portrait layouts are non-DSU only; portrait DSU motion is planned for `v1.5.0`.
- Gesture navigation was tested on Samsung One UI only.
- DSU motion was verified with a DSU-capable PC emulator in USB-right landscape only.
- Bluetooth tethering is suitable for slow-paced games only.

## Documentation

| Document | Description |
| --- | --- |
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | System data flow and lifecycle rules |
| [PROTOCOL.md](docs/PROTOCOL.md) | v1 wire protocol specification |
| [LAYOUT_FORMAT.md](docs/LAYOUT_FORMAT.md) | `.phantomlayout` JSON format specification |
| [DSU.md](docs/DSU.md) | Cemuhook DSU emulator setup and axis mapping |
| [THREAT_MODEL.md](docs/THREAT_MODEL.md) | Security model and test traceability |
| [PERF.md](docs/PERF.md) | Recorded performance and resource measurements |
| [NETWORK_NOTES.md](docs/NETWORK_NOTES.md) | Hotspot, download congestion, and Bluetooth notes |
| [TESTING.md](docs/TESTING.md) | Test environment baseline, release QA records, and clean VM verification |
| [RELEASING.md](docs/RELEASING.md) | Release signing and packaging guide |
| [CHANGELOG.md](CHANGELOG.md) | Release history and version notes |
| [ROADMAP.md](ROADMAP.md) | Planned releases and future feature scope |
| [SECURITY.md](SECURITY.md) | Supported versions and vulnerability reporting |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Build, test, and contribution guide |
| [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) | Third-party licenses and notices |
