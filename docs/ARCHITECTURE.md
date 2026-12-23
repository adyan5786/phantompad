# Architecture

## Data flow
- **Phone:** Layout -> InputEngine (touch + sensors) -> PadState -> StateSender -> SecureSession -> Transport (UDP over IP links)
- **PC:** Transport -> SecureSession -> StateReceiver (latest wins) -> PadLifecycle -> IVirtualPad (ViGEm) -> Windows -> game. Back channel: ACK (about 20 Hz), RUMBLE. Optional loopback Cemuhook DSU motion server (`127.0.0.1:26760`, off by default).

## Modules
- **Android `:core`** (pure Kotlin/JVM): protocol codec, StateSender, ControlChannel, PhoneSession, SecureSession, input math, layout model, editor state, motion mapping.
- **Android `:app`**: Compose UI, sensors, sockets, Bluetooth tethering detection, Keystore, haptics, network layer.
- **Host Core**: protocol codec, StateReceiver, ControlChannel, HostSession, SecureSession, PadLifecycle, UDP transport, InterfacePolicy, optional Cemuhook DSU server (`DsuServer`).
- **Host Windows**: ViGEm pad, XInput readback, network info, firewall helpers, DPAPI store.
- **Host App**: WPF single-window main UI with WinForms tray icon (Phase 10 / D-039).

## Connection rules (all tested)
1. State, not events; newest wins; stale and duplicate frames dropped; no queue, no replay.
2. At most 125 Hz when input changes; at least 30 Hz heartbeat when idle.
3. Tap-safety latch of buttons pressed since the last acked frame; host holds a latched press for TapHoldMs (default 30).
4. ACK about 20 Hz with echoed timestamp, loss stats and host load.
5. Watchdog: no valid frame for 250 ms neutralizes input; after 1.5 s the phone starts reconnecting; pad stays plugged during grace.
6. Hot paths allocate nothing and never log.
7. Stream transports: single-slot mailbox on send; drain and keep newest on receive.
8. Control messages use the reliable mini-channel; input never waits behind it.

## Lifecycle
| Event | Phone | PC |
| --- | --- | --- |
| User taps Disconnect | BYE(user), close | neutralize, unplug now |
| Screen off or app backgrounded | BYE(suspend), stop sensors/sender, release locks | neutralize, keep pad 15 s, then unplug |
| No input for 5 min | BYE(idle), Paused overlay | same as suspend |
| First touch after idle or app foreground | auto-reconnect (fast path) else Connect | re-attach within grace, else plug again |
| Link lost, no BYE | Reconnecting with backoff up to 20 s, then Connect | neutralize in 250 ms, keep pad 20 s, then unplug |
| Network changes | drop, message, one retry, then Connect | same as link lost |

Auto-reconnect only when the last end reason was suspend, idle or link loss.

## Security summary
One UDP port; scoped firewall rule; interface check; silent to unauthenticated senders; pairing by 6-digit code comparison (Noise XX); trusted-device reconnect (Noise IK); AEAD frames with counter nonce and replay window; DPAPI and Android Keystore for keys; no file, screen, clipboard or process access exists in the protocol.

## Performance budgets (initial)
One-way latency p50 under 8 ms and p99 under 25 ms; loss under 0.5%; longest gap p99.9 under 60 ms; reconnect 1.5 s or less; host CPU about 1-2% active and about 0% idle; host RAM under 80 MB; phone sensors at most 125 Hz; no thermal throttling in 1 hour. See [PERF.md](PERF.md) for measured results.