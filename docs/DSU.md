# Native Motion: DualShock 4 Gyro & Cemuhook DSU

PhantomPad supports two native motion outputs on Windows (both require **Native motion (DSU / PS4)** in the phone app):

- **DualShock 4 (Native gyro)** — built-in gyro inside the virtual PS4 controller for native-gyro PC games, Steam Input, and PS4-capable emulators.
- **Xbox 360 + Emulator motion server (DSU)** — an Xbox 360 virtual controller paired with a local loopback Cemuhook DSU (`v1001`) UDP feed on `127.0.0.1`.

## DualShock 4 Native Gyro Mode

1. Open **PhantomPad** on your PC and go to **Settings → Virtual controller**.
2. Select **DualShock 4 (Native gyro)** (switching briefly reconnects the virtual controller).
3. On your phone, open **Settings → Motion** and choose **Native motion (DSU / PS4)**.
4. Hold the phone in **USB-right landscape** (USB port on the right).

### Steam Input: On vs. Off for Native-Gyro PC Games

- **Steam Input Off (recommended for native-gyro PC games):** Games with native DualShock 4 gyro support read the virtual DS4 controller's motion sensors directly. Disable Steam Input for that game if it already supports PS4 gyro natively so Steam does not translate or double-map the sensor data.
- **Steam Input On:** Use Steam Input for games that do not support DS4 gyro natively (or older Windows games that expect Xbox/XInput controllers). Steam Input can map the virtual DS4 gyro to mouse or stick aim.

### DualShock 4 vs. DSU in Emulators (Use Only One)

Never feed **both** DualShock 4 native gyro and a DSU motion server into an emulator at the same time. Dual motion sources can conflict, double-scale sensitivity, or cause jitter and drift.

- **PhantomPad automatically pauses the DSU server** when **DualShock 4 (Native gyro)** is selected in PC **Settings**.
- If you want to use **Cemuhook DSU**, select **Xbox 360 (Recommended)** and turn on **Emulator motion server (DSU)**.
- If you want to use **native DS4 motion**, select **DualShock 4 (Native gyro)** and disable any separate DSU/CemuhookUDP motion source in your emulator's input settings.

## Emulator Setup (DSU Mode)

PhantomPad can send your phone's gyroscope and accelerometer data to PC emulators that support Cemuhook DSU over a local DSU server on `127.0.0.1`.

1. Open **PhantomPad** on your PC and go to **Settings → Virtual controller**.
2. Select **Xbox 360 (Recommended)**.
3. Turn on **Emulator motion server (DSU)** and check the **DSU port** (default `26760`).
4. Open your emulator's **motion / DSU / CemuhookUDP** settings.
5. Add a motion server with IP address `127.0.0.1` and the same port (`26760` by default).

DSU is off by default (no `DSU:` line appears on PhantomPad's **Connect** page while disabled). Once enabled and your phone is connected, **Connect** shows one of three active messages: `DSU: waiting for an emulator`, `DSU: streaming`, or a prompt to enable **Native motion (DSU / PS4)** on your phone.

> **Note:** On your phone, set motion output to **Native motion (DSU / PS4)** in **Settings → Motion** so gyro/accelerometer samples are sent to the PC. The built-in `Switch` preset defaults to `Native motion (DSU / PS4)` + `Always`.

## Protocol Specification (v1001)

### Source & Version
- **Protocol**: Cemuhook UDP Motion Provider (DSU / DualShock UDP)
- **Protocol version**: `1001` (`0x03E9`, uint16 little-endian)
- **Reference specification**: `v1993/cemuhook-protocol` (`https://v1993.github.io/cemuhook-protocol/`)
- **DS4 coordinate convention**: SDL2 `SDL_SensorType` / DualShock 4 right-handed sensor frame (`+X` right, `+Y` up out of controller face, `+Z` toward player)
- **Transport**: UDP on IPv4 loopback (`127.0.0.1`) only, default port `26760` (configurable, disabled by default).

### Wire Format (Little-Endian)

#### 16-Byte Common Header
| Offset | Size | Type | Field | Notes |
| --- | --- | --- | --- | --- |
| `0` | 4 | ASCII | Magic | `"DSUC"` (client -> server) or `"DSUS"` (server -> client) |
| `4` | 2 | `uint16` | Version | `1001` |
| `6` | 2 | `uint16` | Length | Byte length after the 16-byte header (`datagram.Length - 16`, minimum `4`) |
| `8` | 4 | `uint32` | CRC32 | IEEE 802.3 CRC32 (poly `0xEDB88320`) over the full datagram with `[8..11]` zeroed |
| `12` | 4 | `uint32` | Sender ID | Random non-zero client/server session ID |

A 4-byte `uint32` **Message Type** follows at offset `16`.

### Message Types

#### `0x100000` — Protocol Version Information
- **Request (`20` bytes, `Length = 4`)**: header + message type (`0x100000`).
- **Response (`22` bytes, `Length = 6`)**: header + message type + `uint16` max supported version (`1001`).

#### `0x100001` — Information About Connected Controllers
- **Request (`25..28` bytes, `Length = 8 + count`)**:
  - `[20..23]` `int32` port count (`1..4`).
  - `[24..]` `count` bytes of slot numbers (`0..3` each).
- **Response (`32` bytes per requested slot, `Length = 16`)**:
  - `[20]` slot (`0..3`)
  - `[21]` slot state (`0` = not connected, `2` = connected)
  - `[22]` model (`0` = N/A, `2` = full gyro)
  - `[23]` connection type (`0` = N/A, `2` = Bluetooth)
  - `[24..29]` 6-byte MAC (`02:50:50:00:00:01` for active slot `0`; zeroed when disconnected)
  - `[30]` battery (`0x00` = N/A, `0x05` = Full when active)
  - `[31]` `0x00`
  - PhantomPad exposes a single slot (`0`) connected whenever a phone session is active; slots `1..3` always report disconnected.

#### `0x100002` — Actual Controllers Data
- **Request (`28` bytes, `Length = 12`)**:
  - `[20]` subscription flags (`0` = all controllers, bit `0` (`1`) = slot-based, bit `1` (`2`) = MAC-based; bits `2..7` must be `0`)
  - `[21]` slot (`0..3` when bit `0` is set)
  - `[22..27]` 6-byte MAC (matched when bit `1` is set)
  - Subscribes or refreshes the client for `5` seconds of silence before expiry. No immediate reply is sent; data packets stream as valid `STATE` motion samples arrive.
- **Response (`100` bytes, `Length = 84`)**:
  - `[20..30]` shared 11-byte slot header (slot `0`, connected `2`, full gyro `2`, Bluetooth `2`, MAC `02:50:50:00:00:01`, battery `0x05`)
  - `[31]` `isConnected` (`1`)
  - `[32..35]` `uint32` packet counter
  - `[36..39]` digital button bitmasks, HOME, Touch (`0`; buttons/sticks come from ViGEm Xbox pad)
  - `[40..43]` Left X/Y, Right X/Y sticks (`128` = neutral)
  - `[44..67]` analog D-pad, analog face/shoulder buttons, triggers, and Touch 1 / Touch 2 (`0`)
  - `[68..75]` `uint64` motion timestamp in microseconds (copied from `STATE.PhoneTimestampUs`)
  - `[76..87]` 3x `float32` accelerometer X, Y, Z in `g` (`raw / 4096.0`)
  - `[88..99]` 3x `float32` gyroscope Pitch, Yaw, Roll in `deg/s` (`raw / 16.0`)

## Phone Landscape -> DS4 Axis Conversion

Only USB-right landscape (`ROTATION_90`, top of phone on left, USB port on right) is supported. This frame was verified with a DSU-capable PC emulator.

Android sensors use `+X_p` right (portrait), `+Y_p` top (portrait), `+Z_p` out of screen toward user (`TYPE_ACCELEROMETER` reads `(0, 0, +1g)` flat face-up; `TYPE_GYROSCOPE` uses right-hand rule in `rad/s`, scaled in `STATE` to `deg/s * 16`).

### Axis Mapping (USB-Right Landscape -> DS4)

| Phone Axis | DSU Field | Sign |
| --- | --- | --- |
| `AccelY` (`+Y_p`) | `AccelX` | `+` |
| `AccelZ` (`+Z_p`) | `AccelY` | `-` |
| `AccelX` (`+X_p`) | `AccelZ` | `+` |
| `GyroY` (`+Y_p`) | `GyroPitch` | `-` |
| `GyroZ` (`+Z_p`) | `GyroYaw` | `-` |
| `GyroX` (`+X_p`) | `GyroRoll` | `+` |

### Reference Poses (USB-Right Landscape, 90° / 1g)

| Pose | Phone `Accel` `(X, Y, Z)` in `g` | DSU `Accel` `(X, Y, Z)` in `g` |
| --- | --- | --- |
| Flat face up (screen up) | `(0, 0, +1)` | `(0, -1, 0)` |
| Upright facing the player | `(+1, 0, 0)` | `(0, 0, +1)` |
| Tilted right (USB port down) | `(0, +1, 0)` | `(+1, 0, 0)` |
| Tilted forward (screen away from player) | `(-1, 0, 0)` | `(0, 0, -1)` |
