# Security Policy

## Supported Versions

| Version | Supported |
| --- | --- |
| `1.0.x` (upcoming stable release series) | Yes |
| `0.11.0-beta.1` (current `VERSION` pre-release) | Yes (until `1.0.0` ships) |
| `< 0.11.0-beta.1` | No |

## Reporting a Vulnerability

**Do not open a public GitHub issue for security vulnerabilities.**

Please report vulnerabilities privately using **GitHub Private Security Advisories**:

1. Go to the repository's **Security** tab on GitHub:
   `https://github.com/Adyan5786/phantompad/security/advisories/new`
2. Include a clear description of the issue, affected version(s) (`host` and/or `android`), reproduction steps, and potential impact.
3. Do not include personal pairing keys or sensitive personal files.

We will acknowledge reports and coordinate fixes and disclosure privately through the advisory thread.

## Security Architecture Overview

PhantomPad's security model is documented in full in [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) and [docs/PROTOCOL.md](docs/PROTOCOL.md). Summary of key controls:

- **Pairing (`Noise_XX_25519_ChaChaPoly_SHA256`)**: Derives a 6-digit visual code from the handshake hash (`u32_le(h[0..3]) % 1_000_000`) that must be confirmed on both devices before keys are stored. The host pairing window is user-initiated, expires after **120 seconds**, locks out after **3 failed/declined attempts**, and accepts only one active request at a time.
- **Reconnect (`Noise_IK_25519_ChaChaPoly_SHA256`)**: Authenticates pinned X25519 static keys without re-showing a pairing code. Unknown, revoked, or unauthenticated senders are silently dropped.
- **Transport encryption**: ChaCha20-Poly1305 AEAD via Torann `0.3.2` with the 17-byte frame header bound as AAD, per-direction 64-bit counters (rejecting `0` and `2^64 - 1`), and a **64-entry anti-replay sliding window** updated only after AEAD authentication succeeds.
- **Key storage at rest**: Host identity and trusted device records are sealed with **Windows DPAPI** (`CurrentUser`). Phone identity keys are wrapped with **Android Keystore AES-GCM**. Private keys, pairing codes, and full packets are never logged.
- **Network & privilege boundaries**:
  - Single multiplexed UDP port **`45821`** with a scoped Windows Firewall rule (`Private` profile, `LocalSubnet` remote IP, `PhantomPad.App.exe` only).
  - Per-packet interface policy check on the host (`Private`, USB tether allowed, `Public` blocked unless explicitly opted in).
  - The host app runs **non-elevated**; elevated CLI helper tasks are restricted to the fixed `ElevatedTask` whitelist (`SetPrivate`, `AddFirewall`, `RemoveFirewall`).
  - Optional DSU motion server binds exclusively to **`127.0.0.1`** (default port `26760`, off by default).
- **Rate limiting & parser safety**:
  - Pre-crypto handshake attempts are rate-limited (`3/s` per source IP, `10/s` global). Discovery replies are rate-limited (`1/s` per source, `10/s` global).
  - Protocol parsers are non-throwing and enforce a **512-byte** max frame ceiling before allocation.
  - Layout imports enforce a **256 KiB** max file size and strict UTF-8 / schema validation before parsing.
  - `Release` builds exclude `DevLinkHost` and reject plaintext `HELLO` / `HELLO_ACK` frames and `--dev-link`.

## Known Non-Goals / Out of Scope

- Online games with kernel anti-cheat systems are not supported and not bypassed.
- Compromised endpoint OS / root / same-user malware on Windows or Android.
- User manually confirming mismatched 6-digit pairing codes during pairing.
- Volumetric L2/L3 denial-of-service floods on the wireless medium.
- Traffic-size or packet-timing analysis on the wireless medium.
