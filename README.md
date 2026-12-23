# PhantomPad

PhantomPad turns your Android phone into a local, low-overhead Xbox 360 controller for Windows 10/11 PCs over Wi-Fi hotspot, USB tethering, or Bluetooth tethering. It runs entirely on your local link with no internet connection, no accounts, and no telemetry.

Licensed under the [GNU General Public License v3.0 or later](LICENSE).

## Key Features

- **Virtual Xbox 360 controller** on Windows via ViGEmBus (1.22.0, bundled in the installer).
- **Encrypted local link** using Noise XX pairing (6-digit code comparison) and Noise IK reconnect over a single UDP port (`45821`).
- **Multiple local transports**: 5 GHz or 2.4 GHz phone Wi-Fi hotspot, USB tethering, and Bluetooth PAN tethering.
- **Custom touch layouts**: 7 built-in read-only presets plus an on-device landscape layout editor with JSON import/export (`.phantomlayout`, max 256 KiB).
- **Motion controls**: Phone gyro-to-right-stick aiming, tilt steering, 3-second gyro bias calibration, and an optional loopback-only Cemuhook DSU (`v1001`) motion server (`127.0.0.1:26760`) for PC emulators.
- **Haptics & rumble**: Phone press haptics and PC-to-phone rumble forwarding (rate-limited up to 30 Hz).
- **Diagnostics without secrets**: Daily rolling logs and a diagnostics zip bundle (keys, pairing codes, and full packets are never logged).

## Screenshots

No screenshots have been committed yet. See [docs/screenshots/README.md](docs/screenshots/README.md) for the manual capture checklist.

## System Requirements

- **PC Host**: Windows 10 or Windows 11 (x64). ViGEmBus `1.22.0` is bundled in the installer and installed automatically if missing or older.
- **Android Phone**: Android 12 or newer (`minSdk 31`, `targetSdk 36`).
- **Link**: Phone Wi-Fi hotspot, USB tethering cable, or Bluetooth PAN tethering. No internet access is required.

## Installation

### PC (Windows)

1. Download `PhantomPad-Setup-<version>.exe` from the [Releases](https://github.com/Adyan5786/phantompad/releases) page (verify against `SHA256SUMS.txt` if desired).
2. Run the installer. Because the installer is currently unsigned, Windows SmartScreen may show a warning — click **More info → Run anyway**.
3. Accept the **one-time UAC prompt**. Admin rights are used during setup to install ViGEmBus `1.22.0` (if needed) and add the scoped Windows Firewall rule.
4. Once installed, PhantomPad launches **non-elevated** as your normal user account and lives in the system tray / main window.

### Phone (Android)

1. Download `app-release.apk` from the [Releases](https://github.com/Adyan5786/phantompad/releases) page onto your phone.
2. Open the APK file. If prompted, allow **Install unknown apps** for your browser or file manager.
3. Finish installing PhantomPad. On Android 17+ (API 37+), grant the local network permission when prompted.

## First Pairing Walkthrough

1. Connect your phone and PC over the same local link (see [Setup Guides](#setup-guides) below).
2. On the **PC**, open PhantomPad to the **Connect** page and start pairing (this opens a **120-second** pairing window with a 3-attempt limit).
3. On the **phone**, open PhantomPad, go to **Connect**, and select your PC (auto-discovered on the local subnet, or enter the PC's local IP manually).
4. Compare the **6-digit verification code** displayed on both the PC and the phone.
5. Confirm on **both** devices only if the codes match. Once confirmed, both sides pin each other's static public key and future reconnects happen automatically without a code.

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
3. PhantomPad allows USB tether adapters automatically even if Windows classifies the RNDIS profile as `Public` or `Unknown`.
4. Open PhantomPad on both devices and connect.

### Bluetooth Tethering (slow-paced games only)

Bluetooth PAN tethering works without extra app configuration, though delay spikes occur (measured median round trip ~30 ms, spikes of 100–350 ms in [docs/PERF.md](docs/PERF.md)):

1. Turn on **Bluetooth tethering** on your phone.
2. On the PC, pair your phone, open **Devices and Printers**, right-click the phone, and select **Connect using → Access point**.
3. Turn **PC Wi-Fi off** if needed so traffic uses the Bluetooth PAN link.
4. Open PhantomPad on both devices and connect.

## Motion Calibration & DSU

- **Gyro bias calibration**: Keep the phone still on a flat surface and run the **3-second gyro calibration** from **Settings → Motion** on the phone. Calibration is stored per device and checked with a 60-second drift self-check.
- **Per-layout overrides**: A layout's JSON `motion` block is its default; changing **Settings → Motion** edits a per-layout override stored by layout ID. Built-in presets are read-only — use **Duplicate to edit** to customize them.
- **DSU for PC emulators**: Enable **Motion for emulators (DSU)** in PC **Settings** (default `127.0.0.1:26760`, loopback only) and set your phone's motion output to **DSU**. See [docs/DSU.md](docs/DSU.md) for emulator setup and the USB-right landscape reference pose table.

## Measured Performance Reference

All values below are exact round-trip (RTT) measurements from [docs/PERF.md](docs/PERF.md) on a Samsung Galaxy S21 FE (`SM-G990B2/DS`, Android 16) and a Windows 11 PC with a 2.4 GHz Realtek RTL8723B dongle. One-way delay is roughly half of RTT.

| Link | Conditions | p50 RTT | p99 RTT | Loss | Longest Gap |
| --- | --- | --- | --- | --- | --- |
| USB tethering | 9m16s active (`--dev-link`) | 3.24 ms | 7.58 ms | 0.00% | 79.79 ms |
| Mobile hotspot (2.4 GHz) | 8m07s active (`--dev-link`) | 4.41 ms | 123.23 ms | 0.00% | 199.55 ms |
| Hotspot + download (EF `0xB8`) | 15m active play, 36.8 Mbps DL | 4.86–18.46 ms | 94.00–148.52 ms | 0.00% | 77.54–140.22 ms |
| Bluetooth PAN tethering | ~14m, PC Wi-Fi off | 30.36 ms | 238.40 ms | 0.00% | 349.15 ms |

## Troubleshooting

- **Phone cannot find PC**: Confirm both devices are on the same local link, check the PC **Network** page to ensure the Windows profile is **Private** (for Wi-Fi/hotspot) and the `PhantomPad` firewall rule is present, or enter the PC's local IP manually during pairing.
- **Hotspot disconnects periodically**: If Mobile Data is off, Windows marks the hotspot "No Internet" and WLAN AutoConfig scans other channels. Keep Mobile Data on during hotspot sessions or switch to USB tethering (see [docs/NETWORK_NOTES.md](docs/NETWORK_NOTES.md)).
- **High latency / lag spikes on Wi-Fi**: Pause large downloads on the PC, turn off Wi-Fi adapter power saving, use a 5 GHz hotspot if supported, or switch to USB tethering.
- **No virtual controller detected**: Confirm ViGEmBus `1.22.0` is installed (the PC **Connect** page shows a banner if missing). Re-run the installer to install it.
- **DSU motion not working in emulator**: Confirm **Motion for emulators (DSU)** is enabled in PC **Settings**, the emulator points to `127.0.0.1` on the configured port (default `26760`), the phone's motion output is set to **DSU**, and the phone is held in **USB-right landscape**.
- **Collecting diagnostics**: Use the PC app's diagnostics zip export to gather recent logs, stats CSVs, version info, `NetworkCheck` output, and driver status without keys or pairing codes.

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
- **Can**: Receive controller input and motion data from paired phones over your local link; expose an Xbox 360 virtual pad via ViGEmBus; optionally serve DSU motion data on `127.0.0.1:26760`; store its own encrypted keys, settings, layouts, and rolling logs under `%LOCALAPPDATA%\PhantomPad` and Android app storage.
- **Cannot**: The protocol has no access to your files, screen, clipboard, camera, microphone, or running processes, and it never connects to the internet.

## Privacy

PhantomPad has **no telemetry, no accounts, and no internet access**. All communication stays strictly on your local Wi-Fi/hotspot, USB tether, or Bluetooth PAN link (plus optional `127.0.0.1` loopback for DSU). Keys, pairing codes, and full packets are never written to logs.

## Security Summary

- **Cryptography**: `Noise_XX_25519_ChaChaPoly_SHA256` for pairing (6-digit visual code comparison) and `Noise_IK_25519_ChaChaPoly_SHA256` for reconnect via Torann `0.3.2` (MIT). ChaCha20-Poly1305 AEAD transport with 17-byte header AAD and a 64-entry anti-replay sliding window.
- **Pinned trusted devices**: Host keys are stored sealed with Windows DPAPI (`CurrentUser`); phone keys are wrapped by Android Keystore AES-GCM. Unauthenticated, unknown, or revoked senders are silently dropped.
- **Network & privilege isolation**: Scoped inbound UDP `45821` firewall rule (`Private`, `LocalSubnet`, `PhantomPad.App.exe` only); per-packet interface checks; elevated helper actions are restricted to a strict whitelist (`SetPrivate`, `AddFirewall`, `RemoveFirewall`).
- **Input safety**: Non-throwing protocol parsers with a 512-byte max frame ceiling; layout JSON files are strictly validated with a **256 KiB** size cap before parsing.
- **Reporting vulnerabilities**: See [SECURITY.md](SECURITY.md). Full threat model in [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md).

## Known Limits

- Windows and Android only.
- Online games with anti-cheat are not supported.
- Keyboard and mouse emulation are not yet supported.
- Gesture navigation was tested on Samsung One UI only.
- DSU motion was verified with the Eden emulator in USB-right landscape only.
- Bluetooth tethering is suitable for slow-paced games only.

## More Documentation

- [ARCHITECTURE.md](docs/ARCHITECTURE.md) — system data flow and lifecycle rules
- [PROTOCOL.md](docs/PROTOCOL.md) — v1 wire protocol specification
- [LAYOUT_FORMAT.md](docs/LAYOUT_FORMAT.md) — `.phantomlayout` JSON format specification
- [DSU.md](docs/DSU.md) — Cemuhook DSU emulator setup and axis mapping
- [THREAT_MODEL.md](docs/THREAT_MODEL.md) — security model and test traceability
- [PERF.md](docs/PERF.md) — recorded performance and resource measurements
- [NETWORK_NOTES.md](docs/NETWORK_NOTES.md) — hotspot, download congestion, and Bluetooth notes
- [TESTING.md](docs/TESTING.md) — test environment baseline
- [RELEASING.md](docs/RELEASING.md) — release signing and packaging guide
- [CONTRIBUTING.md](CONTRIBUTING.md) — build, test, and contribution guide
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) — third-party licenses and notices
