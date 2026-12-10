# Bluetooth RFCOMM Spike (P6.1)

**Date:** 2026-12-11
**Hardware:** Samsung Galaxy S21 FE (`Adyan's S21 FE`, Android) ↔ Windows 11 PC (`DESKTOP-FHURI9L`, Realtek RTL8723B Wi-Fi 2.4 GHz + Realtek Bluetooth 4.0 combo USB dongle `VID_0BDA&PID_B720`, D-024).
**Custom UUID:** `7f3c9a10-4b2d-4c8e-9f1a-5068616e746f` (RFCOMM channel `3` dynamically bound via `BT_PORT_ANY` and advertised via SDP).
**Throwaway code:** [docs/spikes/bluetooth/](bluetooth/) (`host/` .NET 10 console app + `android/` standalone APK; not referenced by `PhantomPad.sln` or `android/settings.gradle.kts`).

---

## 1. Windows RFCOMM Server Comparison (`32feet` vs Raw Winsock `AF_BTH`)

| Criterion | `InTheHand.Net.Bluetooth` 4.2.2 (`BluetoothListener`) | Raw Winsock `AF_BTH` (`ws2_32.dll` P/Invoke) |
| --- | --- | --- |
| Dependency | External NuGet package (`InTheHand.Net.Bluetooth` 4.2.2) | Zero NuGet dependencies (~120 LOC P/Invoke) |
| Pre-accept socket options (`SO_BTH_AUTHENTICATE`, `SO_BTH_ENCRYPT`, `SO_SNDBUF`) | **Not exposed** in 4.2.2 (`BluetoothListener` removed `Authenticate`, `Encrypt`, and `Server` socket property; accepted clients show `Authenticate=False Encrypt=False`) | **Full control** via `setsockopt(SOL_RFCOMM, ...)` before `bind()`/`listen()`/`accept()` |
| SDP registration | Automatic inside `BluetoothListener.Start()` | Explicit `WSASetService(RNRSERVICE_REGISTER)` with `NS_BTH` + `CSADDR_INFO` |
| Peer address & bond inspection | `RemoteMachineName` + `Client.RemoteEndPoint` | Exact 48-bit `SOCKADDR_BTH.btAddr` directly from `accept()` |
| 5s 125 Hz stream parity | `rx=625 tx=625` on host; `rxGapMs p50=1.43, p99=94.66, max=109.84` | `rx=625 tx=625` on host; `rxGapMs p50=1.40, p99=93.48, max=127.33` |
| 10-trial reconnect (close → first echo) | `p50=418.3 ms`, `max=593.0 ms` | `p50=388.7 ms`, `max=551.3 ms` |

**Decision (recorded in D-021):** Pick **raw Winsock `AF_BTH`** (`ws2_32.dll` P/Invoke) + `BluetoothGetDeviceInfo` (`bthprops.cpl`) on Windows, and standard `android.bluetooth.BluetoothSocket` on Android. Both wrap the same Windows `rfcomm.sys` driver with identical link performance, but raw Winsock removes the external dependency and restores pre-accept socket control (`SO_BTH_AUTHENTICATE`, `SO_BTH_ENCRYPT`, `SO_SNDBUF`, non-blocking/async I/O).

---

## 2. 5-Minute Bidirectional 125 Hz Measurements (40-Byte Frames)

Protocol: Android client connects to bonded PC by custom UUID (`createRfcommSocketToServiceRecord`) and sends 40-byte frames at 125 Hz (`8 ms` period) for `300 s` (`37,500` frames). Windows host (`BtSpikeHost --impl winsock --paced-tx`) receives frames and sends 40-byte frames back at `125 Hz` (echoing the latest phone timestamp for RTT measurement), plus a `20 Hz` host-TX control run (`15 s`) matching PhantomPad's actual `ACK` cadence.

| Run | Duration | Phone→Host Rate & RX Gap (p50 / p99 / longest stall) | Host→Phone Rate & RX Gap (p50 / p99 / longest stall) | Phone-Measured RTT (p50 / p99 / max) | Notes |
| --- | --- | --- | --- | --- | --- |
| **5-min Baseline (125 Hz both ways, hotspot idle)** | 300.24 s | 124.9 Hz (`37,500/37,500`, 0% loss)<br>`1.40 / 100.99 / 195.03 ms` | 58.6 Hz (`17,590` rx of `19,236` host tx)<br>`3.21 / 111.78 / 271.33 ms` | `26,884.15 / 33,947.13 / 34,479.16 ms` | Host→Phone saturates at ~58.6 Hz; ~64 KB `SO_SNDBUF` fills after ~21 s and causes ~27–34 s bufferbloat RTT |
| **5-min Busy 2.4 GHz Hotspot (125 Hz both ways + TCP echo load)** | 300.27 s | 124.9 Hz (`37,500/37,500`, 0% loss)<br>`1.42 / 97.84 / 178.74 ms` | 53.8 Hz (`16,151` rx of `17,798` host tx)<br>`3.56 / 110.74 / 218.63 ms` | `29,626.20 / 34,911.00 / 35,629.58 ms` | Host→Phone drops 8.2% (`58.6 → 53.8 Hz`); concurrent Wi-Fi TCP collapsed to `0.01 Mbps` (`327,680 B`, 16 × 10 s timeouts) |
| **15-s Control (125 Hz Phone→Host, 20 Hz Host→Phone, hotspot idle)** | 15.25 s | 123.0 Hz (`1,875/1,875`, 0% loss)<br>`1.27 / 99.90 / 109.92 ms` | 20.0 Hz (`303` rx of `305` host tx)<br>`46.87 / 125.35 / 130.90 ms` | `198.23 / 342.84 / 358.55 ms` | No queue buildup (`oneWayEst p50=99.11 ms, p99=171.42 ms`); batching occurs in ~100 ms bursts |

### Why Phone→Host sustains 125 Hz while Host→Phone caps at ~54–59 Hz
1. **Batching on Android (`Phone → Host`):** Host `rxGapMs` (`p50 = 1.4 ms`, `p99 = 100 ms`) shows Android's Bluetooth stack coalesces ~12 frames into ~480-byte ACL bursts roughly every ~100 ms, sustaining 125 Hz with 0% loss.
2. **Per-write ceiling on Windows (`Host → Phone`):** Sending 125 separate 40-byte `send()` calls/s from Windows hits a ~58.6 Hz ceiling when PC Wi-Fi (`Wi-Fi 2`) is connected to the 2.4 GHz hotspot (and ~53.8 Hz when hotspot TCP traffic is active). In a 5 s check with PC Wi-Fi turned **off**, Host→Phone climbed to `538/625` (~107 Hz, `p50 RTT = 217.21 ms`).
3. **Design consequence for P6:** Host→Phone `ACK`/`RUMBLE` traffic (~20 Hz) stays well below the ~54 Hz ceiling, avoiding bufferbloat. Any Host→Phone Bluetooth sender MUST also pace/coalesce or cap `SO_SNDBUF` rather than queuing unbounded frames at 125 Hz.

---

## 3. Reconnect Time (10 Trials Each)

Measured on Android (`socket.close()` → `createRfcommSocketToServiceRecord()` → `connect()` → first 40-byte echo received):

| Implementation | `connectOnly` (min / p50 / p99 / max) | `closeToConnect` (min / p50 / p99 / max) | `closeToFirstEcho` (min / p50 / p99 / max) |
| --- | --- | --- | --- |
| `32feet` (`BluetoothListener`) | `127.4 / 357.2 / 527.3 / 527.3 ms` | `130.2 / 361.0 / 529.3 / 529.3 ms` | `184.1 / 418.3 / 593.0 / 593.0 ms` |
| `winsock` (`AF_BTH`) | `251.8 / 329.9 / 493.9 / 493.9 ms` | `254.7 / 332.9 / 497.6 / 497.6 ms` | `301.9 / 388.7 / 551.3 / 551.3 ms` |

Initial cold connect across the 5-minute runs took `2,758 ms` (idle) and `2,506 ms` (pre-load); subsequent warm reconnects settle in **~0.39–0.42 s (p50)** and **< 0.60 s (max)**.

---

## 4. Unbonded Device Test (`bondState = 10`, `BOND_NONE`)

After unpairing `Adyan's S21 FE` and `DESKTOP-FHURI9L` on both sides (`bondState = 10`):

| Server | Android Client Call | Result |
| --- | --- | --- |
| `32feet` (`BluetoothListener`) | `createInsecureRfcommSocketToServiceRecord` | **Connected & echoed** (`6,417.1 ms`) |
| `winsock --auth` (`SO_BTH_AUTHENTICATE=1`, `SO_BTH_ENCRYPT=1`) | `createInsecureRfcommSocketToServiceRecord` | **Connected & echoed** (`2,307.0 ms`) |
| `winsock --no-auth` | `createInsecureRfcommSocketToServiceRecord` | **Connected & echoed** (`3,159.6 ms`) |
| `winsock --auth` | `createRfcommSocketToServiceRecord` (secure) | **Rejected/timed out** (`14,628.1 ms`, `IOException: read failed... read ret: -1`) when pairing was not accepted |

**Finding:** **Yes, an unbonded device CAN connect** to the Windows RFCOMM listener using `createInsecureRfcommSocketToServiceRecord(uuid)`, even when `SO_BTH_AUTHENTICATE=1` and `SO_BTH_ENCRYPT=1` are set on the Winsock listening socket. In production (P6), the Windows host must not rely on RFCOMM link settings alone: it should check OS bond state via `BluetoothGetDeviceInfo` (`fAuthenticated`) on `accept()` and rely on PhantomPad's Noise IK handshake + `IKeyStore` pinned identity before granting `IVirtualPad` access.

---

## 5. Behaviour While the 2.4 GHz Hotspot Is Busy (Realtek RTL8723B Combo Dongle)

1. **Connection setup contention:** When `Wi-Fi 2` (RTL8723B 802.11n) began heavy TCP traffic (`1.14 Mbps` over `10.251.236.12:19876`) *while* `BluetoothSocket.connect()` was in flight, SDP/RFCOMM connection setup **failed** after `6.4 s` (`IOException: read failed, socket might closed or timeout, read ret: -1`). Connecting BT *before* heavy Wi-Fi load succeeded in `2,506 ms`.
2. **Mutual airtime contention once connected:** Because Wi-Fi (`802.11n` 2.4 GHz) and Bluetooth 4.0 share the same RTL8723B radio via Packet Traffic Arbitration (PTA):
   - Continuous 125 Hz bidirectional Bluetooth RFCOMM starved concurrent Wi-Fi hotspot TCP down to `0.01 Mbps` over 5 minutes (`327,680 B`, 16 socket timeouts of 10 s; `0.54 Mbps` with 2 drops in a 10 s run).
   - Busy hotspot traffic reduced Host→Phone BT throughput by `8.2%` (`58.6 → 53.8 Hz`), while Phone→Host remained at `124.9 Hz` with 0% frame loss and a `218.63 ms` longest Phone RX stall (`178.74 ms` longest Host RX stall).
3. **Implication:** Bluetooth and 2.4 GHz hotspot Wi-Fi should not be used concurrently for heavy traffic on the reference combo dongle (users use one transport at a time).
