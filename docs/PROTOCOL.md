# PhantomPad Wire Protocol (v1)

Status: Normative specification for Phase 1–4 implementations in C# (.NET 10) and Kotlin (JVM 17 / Android).

## 1. Conventions and Transport Framing

- **Byte order**: All multi-byte integers are **little-endian (LE)** unsigned or two's-complement signed integers, unless explicitly noted as raw byte sequences (e.g., `magic`, IDs, nonces, UTF-8 text).
- **Default UDP port**: **`45821`** (IANA unassigned range; single multiplexed UDP port used for both LAN discovery and session traffic).
- **UDP limits**:
  - Minimum valid UDP datagram size: **17 bytes** (header only; each v1 message type defines its own minimum payload size).
  - Maximum UDP frame size: **512 bytes** (header + payload + optional 16-byte AEAD tag).
  - Any UDP datagram exceeding 512 bytes MUST be dropped immediately before allocating frame buffers.
- **Stream transport framing** (TCP, USB ADB forward, RFCOMM/L2CAP):
  - Every frame on a stream transport is preceded by a **`u16` LE length prefix** equal to the exact byte length of the following frame (`17..512`).
  - Receivers MUST validate `17 <= frameLength <= 512` before allocating or reading the frame body. A length of `0` or `> 512` is a fatal framing error (`ERR_MALFORMED_FRAME`) requiring stream close.

## 2. Frame Layout

```
+-------------------------------+-------------------------------+-------------------------------+
| Header (17 bytes)             | Payload (0..495 bytes)        | AEAD Tag (16 bytes, if ENC)   |
+-------------------------------+-------------------------------+-------------------------------+
```

### 2.1 Header (17 bytes, fixed)

| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 2 | `magic` | bytes | Fixed ASCII `"PP"`: `0x50 0x50`. |
| `2` | 1 | `version` | `u8` | Protocol version. `0x01` in v1. |
| `3` | 1 | `type` | `u8` | Message type ID (see Section 3). |
| `4` | 1 | `flags` | `u8` | Bitmask: `0x01` `ENC`, `0x02` `RELIABLE`, `0x04` `ACKREQ`. Bits `3..7` MUST be `0` on send and ignored on receive. |
| `5` | 4 | `sessionId` | `u32` | Session identifier carried inside the final encrypted handshake message (or assigned in dev-link `HELLO_ACK`). `0x00000000` for discovery, handshake (`HS_MSG` / `HELLO`), and pre-session `ERROR`. |
| `9` | 8 | `counter` | `u64` | Per-direction strictly increasing frame counter (starts at `1` for session frames; `0` allowed only in discovery and stateless `ERROR`). |

### 2.2 Encryption and Authentication (Phase 4, `ENC = 0x01`)

- When `flags & 0x01` (`ENC`) is set:
  - The 17-byte `Header` is transmitted in plaintext and serves as the **AAD (Additional Authenticated Data)** (17 bytes).
  - The `Payload` bytes are encrypted in place (cipher: **ChaCha20-Poly1305** only, 16-byte tag), and the **16-byte AEAD tag** is appended immediately after the ciphertext payload.
  - Maximum plaintext payload when `ENC` is set: `512 - 17 - 16 = 479` bytes.
  - **12-byte AEAD Nonce** (Noise §12.3 / Torann `ChaChaPolyCipher`): each direction uses its own Noise `Split()` transport key, and the nonce is:
    - Bytes `0..3`: `0x00 0x00 0x00 0x00` (4 zero bytes)
    - Bytes `4..11`: `counter` (`u64` LE)
  - Receivers MUST reject `counter == 0` and `counter == 0xFFFFFFFFFFFFFFFF` (counter exhaustion) on encrypted frames, and enforce a **64-entry anti-replay sliding window** per receive direction (`counter` in `(highWaterMark - 63 .. highWaterMark]` unseen, or `counter > highWaterMark`). Replay window state MUST ONLY advance after AEAD tag verification succeeds. Failures return `ERR_REPLAY_DETECTED` or `ERR_AUTH_FAILED` (never log keys or full packets).

## 3. Message Type Ranges

| Range | Category | Defined Types (v1) |
| --- | --- | --- |
| `0x00` | Invalid | Reserved (never valid on wire) |
| `0x01–0x1F` | Input | `0x01` `STATE`, `0x03` `KEYBOARD`, `0x04` `MOUSE`; reserved: `0x02` `TOUCHPAD`, `0x05` `MOTION_RAW`, `0x06–0x1F` reserved |
| `0x20–0x3F` | Link | `0x20` `ACK`, `0x21` `PING`, `0x22` `PONG`, `0x23` `BYE`, `0x24` `ERROR`, `0x25–0x3F` reserved |
| `0x40–0x5F` | Handshake & Pairing | `0x44` `HS_MSG`; dev-link builds only (`DEV_INSECURE_LINK`): `0x40` `HELLO`, `0x41` `HELLO_ACK`; reserved: `0x42–0x43`, `0x45–0x5F` |
| `0x60–0x7F` | Discovery | `0x60` `DISCOVER_REQ`, `0x61` `DISCOVER_RESP`, `0x62–0x7F` reserved |
| `0x80–0xBF` | Config / Layout / Rumble | `0x80` `CONFIG`, `0x81` `LAYOUT`, `0x82` `RUMBLE`, `0x83–0xBF` reserved |
| `0xC0–0xFF` | Reserved | Future extension |

Unknown or reserved message types in a valid frame MUST be rejected with `ERR_UNKNOWN_TYPE` (for session traffic) or silently dropped if unauthenticated/rate-limited.

## 4. Payload Definitions

### 4.1 Reliable Mini-Channel Prefix (4 bytes, when `RELIABLE = 0x02`)

Whenever `flags & 0x02` (`RELIABLE`) is set, the first 4 bytes of the payload (inside encryption if `ENC` is set) are the reliable mini-channel header, followed immediately by the message body:

| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 2 | `msgId` | `u16` | Non-zero message ID (`1..65535`, wraps skipping `0`). |
| `2` | 1 | `attempt` | `u8` | Transmission attempt (`0` = initial send, `1..4` = retransmission). |
| `3` | 1 | `reserved` | `u8` | Must be `0x00` in v1. |

### 4.2 Input: `STATE` (`0x01`) — 36 bytes fixed (max 48 bytes)

Fixed 36-byte payload (within the 48-byte v1 ceiling). Sent phone → host without `RELIABLE`.

| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 2 | `buttons` | `u16` | Active Xbox 360 button bitmask (see table below). Bit `15` MUST be `0`. |
| `2` | 2 | `latch` | `u16` | Latched/edge-captured button bitmask (same bits as `buttons`). Bit `15` MUST be `0`. |
| `4` | 2 | `leftX` | `i16` | Left stick X (`-32768..32767`, `0` neutral, `+` right). |
| `6` | 2 | `leftY` | `i16` | Left stick Y (`-32768..32767`, `0` neutral, `+` up). |
| `8` | 2 | `rightX` | `i16` | Right stick X (`-32768..32767`, `0` neutral, `+` right). |
| `10` | 2 | `rightY` | `i16` | Right stick Y (`-32768..32767`, `0` neutral, `+` up). |
| `12` | 1 | `leftTrigger` | `u8` | Left trigger (`0..255`). |
| `13` | 1 | `rightTrigger` | `u8` | Right trigger (`0..255`). |
| `14` | 2 | `gyroX` | `i16` | Motion block: gyro X in degrees per second × 16 (clamped to `i16`); `0` when motion invalid. |
| `16` | 2 | `gyroY` | `i16` | Motion block: gyro Y in degrees per second × 16 (clamped to `i16`); `0` when motion invalid. |
| `18` | 2 | `gyroZ` | `i16` | Motion block: gyro Z in degrees per second × 16 (clamped to `i16`); `0` when motion invalid. |
| `20` | 2 | `accelX` | `i16` | Motion block: accelerometer X in g × 4096 (clamped to `i16`); `0` when motion invalid. |
| `22` | 2 | `accelY` | `i16` | Motion block: accelerometer Y in g × 4096 (clamped to `i16`); `0` when motion invalid. |
| `24` | 2 | `accelZ` | `i16` | Motion block: accelerometer Z in g × 4096 (clamped to `i16`); `0` when motion invalid. |
| `26` | 2 | `motionFlags` | `u16` | Motion flags: bit `0` (`0x0001`) = motion valid. Bits `1..15` MUST be `0` on send. |
| `28` | 8 | `phoneTimestampUs` | `u64` | Phone monotonic timestamp in microseconds (for RTT / jitter echo in `ACK`). |

Button bitmask (`buttons` and `latch`):
- `0`: `A` (`0x0001`), `1`: `B` (`0x0002`), `2`: `X` (`0x0004`), `3`: `Y` (`0x0008`)
- `4`: `LB` (`0x0010`), `5`: `RB` (`0x0020`), `6`: `Back` (`0x0040`), `7`: `Start` (`0x0080`)
- `8`: `LStick` (`0x0100`), `9`: `RStick` (`0x0200`)
- `10`: `DUp` (`0x0400`), `11`: `DDown` (`0x0800`), `12`: `DLeft` (`0x1000`), `13`: `DRight` (`0x2000`)
- `14`: `Guide` (`0x4000`), `15`: reserved (`0x8000`, masked out on receive)

#### `KEYBOARD` (`0x03`, `RELIABLE = 1`) — `4 + 8 = 12` bytes fixed
Starts with 4-byte Reliable Prefix (`[0..3]`), followed by body. Sent phone → host. Phones MUST NOT send `0x03` unless authenticated `CONFIG.activeFeatures` has bit `2` (`FEATURE_PC_INPUT = 0x0004`) set.

| Body Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 1 | `action` | `u8` | `0` = `TAP`, `1` = `DOWN`, `2` = `UP`. Any other value MUST be rejected with `ERR_MALFORMED_FRAME`. |
| `1` | 2 | `keyCode` | `u16` | Curated logical `PcKeyCode` value (see table below). `0x0000` and undefined values MUST be rejected with `ERR_MALFORMED_FRAME`. |
| `3` | 1 | `modifiers` | `u8` | Bitmask: bit `0` = `Ctrl` (`0x01`), bit `1` = `Shift` (`0x02`), bit `2` = `Alt` (`0x04`), bit `3` = `Win`/`Meta` (`0x08`). Bits `4..7` MUST be `0` (non-zero MUST be rejected with `ERR_MALFORMED_FRAME`). |
| `4` | 4 | `reserved` | `u32` | MUST be `0x00000000` in v1 (non-zero MUST be rejected with `ERR_MALFORMED_FRAME`). |

Curated logical `PcKeyCode` (`u16`) ranges:
- `0x0001–0x001A`: `A–Z`
- `0x0020–0x0029`: `Digit0–Digit9`
- `0x0030–0x003B`: `F1–F12`
- `0x0040–0x004C`: `Escape`, `Enter`, `Tab`, `Space`, `Backspace`, `Delete`, `Insert`, `Home`, `End`, `PageUp`, `PageDown`, `CapsLock`, `PrintScreen`
- `0x0050–0x0053`: `ArrowUp`, `ArrowDown`, `ArrowLeft`, `ArrowRight`
- `0x0060–0x006A`: `Minus`, `Equal`, `BracketLeft`, `BracketRight`, `Backslash`, `Semicolon`, `Quote`, `Backquote`, `Comma`, `Period`, `Slash`
- `0x0070–0x0077`: `ControlLeft`, `ControlRight`, `ShiftLeft`, `ShiftRight`, `AltLeft`, `AltRight`, `MetaLeft`, `MetaRight`
- `0x0080–0x0086`: `VolumeMute`, `VolumeDown`, `VolumeUp`, `MediaPlayPause`, `MediaStop`, `MediaNext`, `MediaPrev`

#### `MOUSE` (`0x04`, `RELIABLE = 0`) — 12 bytes fixed
Sent phone → host without `RELIABLE`. Phones MUST NOT send `0x04` unless authenticated `CONFIG.activeFeatures` has bit `2` (`FEATURE_PC_INPUT = 0x0004`) set.

| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 2 | `dx` | `i16` | Relative horizontal pointer delta (`-32768..32767`, `+` right). |
| `2` | 2 | `dy` | `i16` | Relative vertical pointer delta (`-32768..32767`, `+` down). |
| `4` | 2 | `wheelY` | `i16` | Vertical scroll delta (`-32768..32767`, `+` up). |
| `6` | 2 | `wheelX` | `i16` | Horizontal scroll delta (`-32768..32767`, `+` right). |
| `8` | 1 | `buttons` | `u8` | Bitmask: bit `0` = `Left` (`0x01`), bit `1` = `Right` (`0x02`), bit `2` = `Middle` (`0x04`), bit `3` = `Back` (`0x08`), bit `4` = `Forward` (`0x10`). Bits `5..7` MUST be `0` (non-zero MUST be rejected with `ERR_MALFORMED_FRAME`). |
| `9` | 1 | `flags` | `u8` | MUST be `0x00` in v1 (non-zero MUST be rejected with `ERR_MALFORMED_FRAME`). |
| `10` | 2 | `reserved` | `u16` | MUST be `0x0000` in v1 (non-zero MUST be rejected with `ERR_MALFORMED_FRAME`). |

### 4.3 Link Messages (`0x20–0x24`)

#### `ACK` (`0x20`) — 32 bytes fixed
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 8 | `ackCounter` | `u64` | Counter of the acknowledged frame (or highest contiguous counter). |
| `8` | 8 | `echoedPhoneTimestampUs` | `u64` | Echoed `phoneTimestampUs` from acknowledged `STATE`/`PING`, or `0`. |
| `16` | 4 | `rxReceived` | `u32` | Total frames received by host in this session. |
| `20` | 4 | `rxLost` | `u32` | Total lost frames detected via counter gaps. |
| `24` | 4 | `rxOutOfOrder` | `u32` | Total out-of-order / late frames observed. |
| `28` | 1 | `hostLoadPct` | `u8` | Host CPU/loop load percentage (`0..100`; `255` = unknown). |
| `29` | 1 | `hostQueueDepth` | `u8` | Pending input/pad queue depth on host (`0..255`). |
| `30` | 2 | `ackMsgId` | `u16` | Reliable `msgId` being acknowledged, or `0` for unreliable frames. |

#### `PING` (`0x21`) — 8 bytes fixed
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 8 | `senderTimestampUs` | `u64` | Sender monotonic timestamp in microseconds. |

#### `PONG` (`0x22`) — 16 bytes fixed
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 8 | `echoedTimestampUs` | `u64` | Copied `senderTimestampUs` from `PING`. |
| `8` | 8 | `responderTimestampUs` | `u64` | Responder monotonic timestamp in microseconds. |

#### `BYE` (`0x23`) — 4 bytes fixed (body)
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 1 | `reason` | `u8` | `0` = `USER`, `1` = `ERROR`, `2` = `SUSPEND`, `3` = `IDLE`. |
| `1` | 2 | `errorCode` | `u16` | Error code from Section 7 if `reason == 1`, otherwise `0`. |
| `3` | 1 | `flags` | `u8` | Reserved, `0x00` in v1. |

#### `ERROR` (`0x24`) — 12 bytes fixed
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 2 | `errorCode` | `u16` | Error code (Section 7). |
| `2` | 1 | `offendingType` | `u8` | `type` of offending frame (`0` if truncated before byte 4). |
| `3` | 1 | `offendingVersion` | `u8` | `version` of offending frame. |
| `4` | 1 | `minVersion` | `u8` | Sender's minimum supported protocol version (`1`). |
| `5` | 1 | `maxVersion` | `u8` | Sender's maximum supported protocol version (`1`). |
| `6` | 2 | `detail` | `u16` | Context-specific detail (`0` if unused). |
| `8` | 4 | `offendingCounterLow` | `u32` | Low 32 bits of offending frame's `counter` (`0` if N/A). |

### 4.4 Handshake & Pairing (`0x40–0x44`)

`HELLO` (`0x40`) and `HELLO_ACK` (`0x41`) exist in **dev-link builds only** (`DEV_INSECURE_LINK` / Debug builds) and MUST be rejected as `ERR_UNKNOWN_TYPE` in release builds. Production pairing and reconnect use Noise Protocol Framework (`Noise_XX_25519_ChaChaPoly_SHA256` and `Noise_IK_25519_ChaChaPoly_SHA256`) carried over `HS_MSG` (`0x44`).

#### `HELLO` (`0x40`, dev-link only) — 40 bytes fixed (`sessionId = 0`)
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 1 | `minVersion` | `u8` | Minimum protocol version supported by client (`1`). |
| `1` | 1 | `maxVersion` | `u8` | Maximum protocol version supported by client (`1`). |
| `2` | 2 | `capabilities` | `u16` | Bit `0`: `CAP_ENCRYPT` (`0x0001`), Bit `1`: `CAP_RUMBLE` (`0x0002`). |
| `4` | 16 | `clientId` | bytes | 16-byte stable client identifier. |
| `20` | 16 | `clientNonce` | bytes | 16-byte random challenge nonce. |
| `36` | 2 | `preferredTickHz` | `u16` | Preferred phone input rate (e.g., `120`). |
| `38` | 2 | `reserved` | `u16` | `0x0000` in v1. |

#### `HELLO_ACK` (`0x41`, dev-link only) — 40 bytes fixed (`sessionId = assigned non-zero u32`)
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 1 | `selectedVersion` | `u8` | Negotiated version (`min(clientMax, hostMax)`). |
| `1` | 1 | `minVersion` | `u8` | Minimum protocol version supported by host (`1`). |
| `2` | 1 | `maxVersion` | `u8` | Maximum protocol version supported by host (`1`). |
| `3` | 1 | `authRequired` | `u8` | `0` = trusted/Phase 1–3 open, `1` = pairing required. |
| `4` | 2 | `capabilities` | `u16` | Negotiated capability intersection. |
| `6` | 2 | `negotiatedTickHz` | `u16` | Accepted input rate in Hz. |
| `8` | 16 | `hostId` | bytes | 16-byte stable host identifier. |
| `24` | 16 | `hostNonce` | bytes | 16-byte random challenge nonce. |

#### `HS_MSG` (`0x44`, `RELIABLE = 1`) — `4 + 4 + noiseLen` bytes (`sessionId = 0`)
Starts with 4-byte Reliable Prefix (`[0..3]`), followed by body:
| Body Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 1 | `hsPattern` | `u8` | `1` = `XX` (`Noise_XX_25519_ChaChaPoly_SHA256`), `2` = `IK` (`Noise_IK_25519_ChaChaPoly_SHA256`). Reject any other value. |
| `1` | 1 | `msgIndex` | `u8` | `0`-based Noise message index (`0..2` for `XX`, `0..1` for `IK`). Reject out-of-range values. |
| `2` | 2 | `noiseLen` | `u16` | Byte length of `noiseBytes` (`0..487`). Reject if `> 487` or body length `!= 4 + noiseLen`. |
| `4` | `noiseLen` | `noiseBytes` | bytes | Raw Noise handshake message bytes. |

- **Session ID assignment**: The final encrypted Noise handshake message (`XX` `msgIndex = 2` phone → host; `IK` `msgIndex = 1` host → phone) carries a 4-byte `u32` LE non-zero `sessionId` inside its encrypted Noise payload. Non-final handshake messages carry an empty Noise payload (`0` bytes).
- **6-digit comparison code (pairing)**: Upon completing `Noise_XX`, both sides derive the 6-digit visual confirmation code from the 32-byte Noise `handshakeHash` (`h`) as `u32_le(h[0..3]) % 1_000_000`, zero-padded to 6 decimal digits (`"000000".."999999"`).

### 4.5 Discovery (`0x60–0x61`)

- **No mDNS**: LAN discovery uses only PhantomPad UDP frames on the configured port (`45821` default).
- **Host rules**: Host replies **only when armed**, **rate-limited per source** (and globally), and **never larger than the request** (`replyFrameBytes <= requestFrameBytes`). Requests shorter than `109` bytes (`17 + 28 + 64`) MUST be silently dropped.
- **Phone discovery order**: (1) unicast to the last-known address of the trusted host; (2) directed broadcast on the chosen interface (socket bound to that interface's source address); (3) manual IP entry.

#### `DISCOVER_REQ` (`0x60`) — `92` bytes minimum payload (`109` bytes minimum frame; `sessionId = 0`, `counter = 0`)
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 1 | `minVersion` | `u8` | Client min version (`1`). |
| `1` | 1 | `maxVersion` | `u8` | Client max version (`1`). |
| `2` | 2 | `reserved` | `u16` | `0x0000`. |
| `4` | 4 | `probeTag` | `u32` | Random client tag echoed in `DISCOVER_RESP`. |
| `8` | 84+ | `padding` | bytes | Zero-filled padding (`>= 84` bytes, so frame is `>= 109` bytes = max `DISCOVER_RESP` size). Hosts drop shorter requests. |

#### `DISCOVER_RESP` (`0x61`) — `28 + nameLen` bytes (`<= 109` bytes total frame; `sessionId = 0`, `counter = 0`)
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 1 | `minVersion` | `u8` | Host min version (`1`). |
| `1` | 1 | `maxVersion` | `u8` | Host max version (`1`). |
| `2` | 2 | `udpPort` | `u16` | Host session/discovery UDP port (default `45821`). |
| `4` | 4 | `echoedProbeTag` | `u32` | Copied `probeTag` from `DISCOVER_REQ`. |
| `8` | 16 | `hostId` | bytes | 16-byte host identity hash: `SHA-256(hostStaticPublicKey)[0..15]`. |
| `24` | 2 | `capabilities` | `u16` | Bit `0`: `CAP_ENCRYPT` (`0x0001`), Bit `1`: `CAP_RUMBLE` (`0x0002`), Bit `2`: `CAP_TRANSPORT_UDP` (`0x0004`), Bit `3`: `CAP_TRANSPORT_BLUETOOTH` (`0x0008`), Bit `4`: `CAP_PC_INPUT` (`0x0010`, informational). |
| `26` | 1 | `busy` | `u8` | `0` = available, `1` = active session in progress. |
| `27` | 1 | `nameLen` | `u8` | Byte length of `hostName` (`0..64`). Reject if `> 64` or length mismatch. |
| `28` | `nameLen` | `hostName` | UTF-8 | Host display name. |

### 4.6 Config / Layout / Rumble (`0x80–0x82`)

#### `CONFIG` (`0x80`, `RELIABLE = 1`) — `4 + 8 = 12` bytes fixed
Starts with 4-byte Reliable Prefix (`[0..3]`), followed by body:
| Body Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 2 | `inputRateHz` | `u16` | Target input send rate in Hz (`1..1000`). |
| `2` | 2 | `idleTimeoutSec` | `u16` | Inactivity timeout in seconds (`0` = disabled). |
| `4` | 2 | `activeFeatures` | `u16` | Bit `0`: rumble enabled (`0x0001`), Bit `1`: motion enabled (`0x0002`), Bit `2`: `FEATURE_PC_INPUT` (`0x0004`, keyboard/mouse enabled). |
| `6` | 2 | `reserved` | `u16` | `0x0000` in v1. |

- **PC-input gating**: `CAP_PC_INPUT` (`0x0010`) in unauthenticated `DISCOVER_RESP` is informational only (used for UI discovery hints). Phones MUST gate sending `KEYBOARD` (`0x03`) and `MOUSE` (`0x04`) strictly on the authenticated session's `CONFIG.activeFeatures` bit `2` (`FEATURE_PC_INPUT = 0x0004`), so manual-IP reconnects and live host toggle-off work securely, and v1.2+ phones never send `0x03`/`0x04` to v1.0/v1.1 hosts.
- **Forward compatibility**: Existing v1 `CONFIG` decoders accept unknown `activeFeatures` bits without failing (neither masking out nor rejecting them).

#### `LAYOUT` (`0x81`, `RELIABLE = 1`) — `4 + 10 + chunkLen` bytes
Starts with 4-byte Reliable Prefix (`[0..3]`), followed by body:
| Body Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 4 | `layoutHash` | `u32` | CRC32/FNV-1a hash of full layout payload. |
| `4` | 2 | `chunkIndex` | `u16` | `0`-based chunk index (`< totalChunks`). |
| `6` | 2 | `totalChunks` | `u16` | Total number of chunks (`>= 1`). |
| `8` | 2 | `chunkLen` | `u16` | Byte length of `chunkData` (`0..400`). |
| `10` | `chunkLen` | `chunkData` | bytes | UTF-8 JSON chunk bytes. |

#### `RUMBLE` (`0x82`, `RELIABLE = 0`) — 6 bytes fixed (host → phone)
| Offset | Size | Field | Type | Description |
| --- | --- | --- | --- | --- |
| `0` | 2 | `leftMotor` | `u16` | Low-frequency motor intensity (`0..65535`). |
| `2` | 2 | `rightMotor` | `u16` | High-frequency motor intensity (`0..65535`). |
| `4` | 2 | `durationMs` | `u16` | Vibration duration in milliseconds (`0` = stop immediately). |

## 5. Reliable Mini-Channel Rules

- Applies to any frame with `flags & 0x02` (`RELIABLE`).
- Sender assigns a monotonically wrapping non-zero `msgId` (`1..65535`, skipping `0`) and buffers the serialized message until an `ACK` arrives with `ackMsgId == msgId`.
- **Retransmission schedule**: if unacknowledged, retransmit with `attempt` incremented (`1..4`) and a new frame `counter`. Retries are sent **50 ms**, **150 ms**, **350 ms** and **750 ms** after the first send (waits of 50, 100, 200 and 400 ms after each preceding send; 4 retries max). If still unacknowledged **400 ms after the 4th retry** (**1150 ms** after the first send), declare reliable delivery failure (`ERR_TIMEOUT`).
- **Deduplication window**: receiver maintains a **64-entry sliding window** (`msgId` tracked via modular signed 16-bit difference `(i16)(msgId - highWaterMark)` in `[-63..0]`):
  - If `msgId` is fresh (ahead of window), advance window, deliver body once, and send `ACK` with `ackMsgId = msgId`.
  - If `msgId` is already marked seen inside the 64-ID window, **do not re-deliver** to the application, but **re-send `ACK`** with `ackMsgId = msgId` so lost ACKs recover.
  - If `msgId == 0` or older than the 64-ID window, drop as malformed/stale.

## 6. Version Negotiation and Mismatch Handling

1. **Dev-link handshake negotiation (`HELLO` / `HELLO_ACK`, dev-link builds only)**:
   - Client sends `HELLO` with `[clientMin, clientMax]`.
   - Host computes `selected = min(clientMax, hostMax)`. If `max(clientMin, hostMin) <= selected`, host responds with `HELLO_ACK` containing `selectedVersion`, `hostMin`, and `hostMax`.
   - Otherwise, host responds with a fixed 29-byte `ERROR` frame (`type = 0x24`, `errorCode = ERR_UNSUPPORTED_VERSION`, `minVersion = hostMin`, `maxVersion = hostMax`, `offendingVersion = clientMax`) and does not allocate a session.
2. **Header-version mismatch**:
   - If an incoming frame has valid `magic` (`0x50 0x50`), length `>= 17`, and `header.version` is outside `[hostMin, hostMax]`:
     - The receiver MUST NOT parse the payload beyond the 17-byte header.
     - The receiver MAY emit **at most one fixed-size `ERROR` reply** (29 bytes total: 17-byte `v1` header with `version = 0x01`, `type = 0x24`, `flags = 0x00`, `sessionId = 0`, `counter = 0`, plus 12-byte `ERROR` payload with `ERR_UNSUPPORTED_VERSION`).
     - This reply MUST be **rate-limited per source endpoint** (at most **1 reply per 1000 ms** per remote address, bounded LRU cache) to prevent reflection/amplification.

## 7. Error Codes (`u16`)

| Code | Name | Meaning |
| --- | --- | --- |
| `0x0000` | `ERR_NONE` | No error |
| `0x0001` | `ERR_INTERNAL` | Unexpected internal error |
| `0x0002` | `ERR_UNSUPPORTED_VERSION` | Unsupported header version or no handshake version overlap |
| `0x0003` | `ERR_MALFORMED_FRAME` | Bad magic, truncated frame, oversize frame, invalid field length, or non-zero reserved bits where forbidden |
| `0x0004` | `ERR_UNKNOWN_TYPE` | Unknown or reserved message `type` |
| `0x0005` | `ERR_INVALID_SESSION` | Unknown, zero (when required), or expired `sessionId` |
| `0x0006` | `ERR_AUTH_FAILED` | Pairing rejected or AEAD tag verification failed |
| `0x0007` | `ERR_REPLAY_DETECTED` | Non-increasing or replayed frame `counter` |
| `0x0008` | `ERR_BUSY` | Host already has an active controller session |
| `0x0009` | `ERR_RATE_LIMITED` | Peer exceeded rate or retransmit limit |
| `0x000A` | `ERR_TIMEOUT` | Handshake or reliable mini-channel timed out |
| `0x000B` | `ERR_DRIVER_UNAVAILABLE` | Virtual gamepad backend unavailable on host |

## 8. Golden Vectors

Normative byte-level test vectors for every v1 message type and malformed/error case reside in `protocol/vectors/*.json`:
- `protocol/vectors/input.json` (`STATE`)
- `protocol/vectors/pc-input.json` (`KEYBOARD`, `MOUSE`, PC-input `CONFIG`/`DISCOVER_RESP`, and malformed PC-input cases)
- `protocol/vectors/link.json` (`ACK`, `PING`, `PONG`, `BYE`, `ERROR`)
- `protocol/vectors/handshake.json` (`HELLO`, `HELLO_ACK` dev-link; `HS_MSG`)
- `protocol/vectors/noise-handshake.json` (deterministic Noise `XX`/`IK` `HS_MSG` handshake & ChaCha20-Poly1305 transport vectors)
- `protocol/vectors/discovery.json` (`DISCOVER_REQ`, `DISCOVER_RESP`)
- `protocol/vectors/control.json` (`CONFIG`, `LAYOUT`, `RUMBLE`)
- `protocol/vectors/malformed.json` (truncated, bad magic, oversize, unknown type, wrong version)
