# PhantomPad Performance Runs

All RTT values are round trip, measured on the phone. One-way is about half.

| Date | Setup | Duration | p50 RTT (ms) | p95 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-03 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 11m | n/a | n/a | n/a | 0.00 | 63.44 | Phase 3 first-playable baseline (`--dev-link`); host CSV only, RTT was not measured yet; 0 watchdogs |
| 2026-12-10 | Samsung Galaxy S21 FE (USB Tethering) + Windows 11 PC | 9m16s | 3.24 | 4.53 | 7.58 | 0.00 | 79.79 | Wide layout (`--dev-link`, `10.37.33.19`); phone log 556 s; 0 watchdogs. Corrects an earlier version of this row that included a 27 s hotspot verification run |
| 2026-12-10 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 8m07s | 4.41 | 55.87 | 123.23 | 0.00 | 199.55 | Wide layout (`--dev-link`, `10.251.236.163`); phone log 487 s; 0 watchdogs; see phases below |
| 2026-12-12 | Samsung Galaxy S21 FE (Bluetooth PAN tethering, PC Wi-Fi off) + Windows 11 PC | about 14m | 30.36 | 84.22 | 238.40 | 0.00 | 349.15 | Existing authenticated UDP stack, no code changes; steady minutes p50 27.9 to 32.5, p99 83 to 298; 3 watchdog trips only at the final disconnect; 399 s above 40 fps, median 39 fps |

## Measured Soak Runs & Chosen Defaults (P5.6 / P5.7)

Chosen defaults: heartbeat 30 Hz, send cap 125 Hz.

| Mode | Window (UTC) | Active Seconds (>40 fps) | RTT p50 (ms) | RTT p99 (ms) | Host Rx Gap p99 / Max (ms) | Phone Send Gap Max (ms) | Loss | Watchdogs |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| USB (idle heartbeat) | 07:51:30–08:22:24 | 0 of 1,855 | 5.4 | 5.8 (worst second 59.5) | 36.1 / 40.5 | 91.6 | 0% | 0 |
| Hotspot, data off, scanning paused | 09:07–09:38 | 452 of 1,837 | 4.7 | 10.4 (worst second 59.9) | 59.1 / 90.0 | 37.8 | 0% | 0 |

## TEST-5B (Real-World Hotspot + 5-Min Stress Test, 2026-12-12 19:36–20:06 UTC)

| Phase | Window (UTC) | Duration / Detail | RTT p50 (ms) | RTT p95 (ms) | RTT p99 (ms) | Longest Gap (ms) | Loss (%) | Watchdogs |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Overall | 19:36–20:06 | 30 min, 1,813 RTT / 1,818 host samples, 745 active s >40 fps, median 38.0 fps | 5.50 | 138.11 | 269.08 | 258.81 | 0.01 | 1 (0 disconnects) |
| Before stress test | 19:36–19:45 | 10 min | 4.93–6.62 | — | 13.44–55.65 | 40.02–51.88 | 0.00 | 0 |
| During Download | 19:46–19:52 | 36.8 Mbps | 6.15–43.00 | — | 143.05–405.35 | 165.26–258.81 | 0.00–0.09 | 1 |
| During Upload | 19:55–19:59 | 1.7 Mbps | 4.86–16.25 | — | 157.98–432.40 | 119.93–216.61 | 0.00 | 0 |
| After stress test | 20:00–20:06 | 7 min | 4.34–5.72 | — | 18.78–121.63 | 45.26–116.33 | 0.00 | 0 |

Note: Because saturated 2.4 GHz traffic pushed gaps >150 ms and RTT p99 >100 ms, DSCP / QoS prioritization (D-023) was tested in Run B below.

## Run B — Mobile Hotspot + DSCP EF (0xB8) Congestion Experiment (2026-12-13 03:58–04:13 UTC)

| Phase / Comparison | Window (UTC) | Detail | RTT p50 (ms) | RTT p95 (ms) | RTT p99 (ms) | Longest Gap (ms) | Loss (%) | Watchdogs |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Run B (EF 0xB8, Download) | 03:58–04:13 | 15 min active play, 42.5 fps median | 4.86–18.46 | 62.47–96.90 | 94.00–148.52 | 77.54–140.22 | 0.00 (overall) | 0 |
| TEST-5B (Off, Download ref) | 19:46–19:52 | 36.8 Mbps | 6.15–43.00 | — | 143.05–405.35 | 165.26–258.81 | 0.00–0.09 | 1 |

Outcome: DSCP EF (0xB8) cut hotspot download RTT p99 by >60% and kept all gaps under 150 ms with 0.00% overall loss and 0 watchdogs. EF (0xB8) was adopted as the default traffic class on Android controller UDP sockets, and P5.12 (400 ms watchdog) was skipped as unnecessary.

## Hotspot run, 2026-12-10, by phase (UTC)

| Window | p95 RTT (ms) | p99 RTT (ms) |
| --- | --- | --- |
| 19:50 to 19:53 (first 3 minutes) | 61 to 90 | 117 to 155 |
| 19:53 to 19:58 (remaining) | 20 to 25 | 31 to 42 |

Findings: seconds where the phone shows an RTT spike are the same seconds where the host saw 100 to 200 ms between frames (for example host gap 199.55 ms and phone p99 165 ms at 19:52:07 UTC). Frames arrived late, not lost: loss 0%, stale drops 0. Cause of the bad first 3 minutes is not yet known; not reproduced in the 12-12 soak (data off, background scanning paused) and not reproduced in TEST-5B (data on, default WLAN AutoConfig, 30 minutes, 0 disconnects); likely Windows background scanning or other PC traffic, unproven.

## StabilityLab (simulated, in-process)

| Date | Setup | Duration | p50 RTT (ms) | p95 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-11 | Lab (Noise IK, loss 0%) | 2.7s | 0.14 | 0.22 | 0.32 | 0.00 | 48.26 | PASS; watchdog=250ms; reconnect=110ms; mem=2KB |
| 2026-12-11 | Lab (Noise IK, loss 1%) | 2.8s | 0.13 | 0.19 | 0.24 | 1.48 | 47.48 | PASS; watchdog=264ms; reconnect=111ms; mem=1KB |
| 2026-12-11 | Lab (Noise IK, loss 5%) | 2.7s | 0.14 | 0.23 | 0.32 | 3.73 | 46.67 | PASS; watchdog=264ms; reconnect=108ms; mem=3KB |
| 2026-12-11 | Lab (Noise IK, loss 20%) | 3.2s | 0.13 | 0.22 | 0.28 | 24.24 | 92.65 | PASS; watchdog=253ms; reconnect=123ms; mem=0KB |
| 2026-12-11 | Lab (Noise IK, jitter 0 ms) | 2.8s | 0.15 | 0.23 | 0.25 | 0.00 | 47.70 | PASS; watchdog=264ms; reconnect=110ms; mem=1KB |
| 2026-12-11 | Lab (Noise IK, jitter 20 ms) | 2.8s | 31.27 | 52.44 | 61.96 | 13.43 | 62.36 | PASS; watchdog=251ms; reconnect=124ms; mem=3KB |
| 2026-12-11 | Lab (Noise IK, jitter 100 ms) | 2.9s | 93.47 | 140.38 | 140.83 | 51.13 | 95.17 | PASS; watchdog=250ms; reconnect=156ms; mem=2KB |
| 2026-12-11 | Lab (Noise IK, blackout 0.3 s) | 1.2s | 0.15 | 0.19 | 0.20 | 30.65 | 311.83 | PASS; watchdog=250ms; reconnect=0ms; mem=1KB |
| 2026-12-11 | Lab (Noise IK, blackout 1.5 s) | 2.8s | 0.16 | 0.22 | 0.24 | 0.00 | 1624.44 | PASS; watchdog=250ms; reconnect=312ms; mem=2KB |
| 2026-12-11 | Lab (Noise IK, blackout 10 s) | 11.3s | 0.17 | 0.26 | 0.28 | 0.00 | 10138.78 | PASS; watchdog=264ms; reconnect=327ms; mem=0KB |
| 2026-12-11 | Lab (Noise IK, reorder 5% + dup 5%) | 2.8s | 0.17 | 20.50 | 40.84 | 1.49 | 61.98 | PASS; watchdog=264ms; reconnect=108ms; mem=1KB |
| 2026-12-11 | Lab (Noise IK, host restart) | 2.3s | 0.14 | 0.19 | 0.20 | 0.00 | 1504.98 | PASS; watchdog=15ms; reconnect=1319ms; mem=0KB |
| 2026-12-11 | Lab (Noise IK, network switch) | 1.2s | 0.17 | 0.22 | 0.23 | 0.00 | 47.51 | PASS; watchdog=264ms; reconnect=30ms; mem=3KB |
| 2026-12-11 | Lab (Noise IK, 30m soak) | 30m | n/a | n/a | n/a | 0.00 | n/a | PASS; stuck=0; exc=0; pad_err=0; disc=0; mem=0KB |

## Host Resource Cost (Idle & 10-Minute Active, 2026-12-13)

Runtime config (`PhantomPad.App` & `PhantomPad.Cli`): `ServerGarbageCollection=false`, `ConcurrentGarbageCollection=false`, `TieredCompilation=false`. Hot-path `UdpTransport` caches `IPEndPoint` on receive and `SocketAddress` on send (0 B wrapper allocations; .NET `Socket.SendTo` allocates 448 B/call internally). Idle listening schedules 0 timers and performs 0 polling.

| Mode | Setup | Duration | CPU (%) | Working Set (MB) | Managed Growth | Section 4.5 Budget | Result |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Idle (listening, no session) | Release `PhantomPad.App.exe` (12 logical cores) | 60s | 0.00% | 64.91–64.99 | n/a | ~0% CPU, <80 MB RAM | Met |
| Active (10m soak) | Release `StabilityLab.exe --soak --soak-seconds 600` (in-process `SecureFakePhoneClient` + `UdpFaultProxy` + `SecureLinkHost`) | 600s | 0.06% (sampled 55s in-loop) | 36.48–43.93 | 0 KB (`stuck=0 exc=0 pad_err=0 disc=0`) | ~1–2% CPU, <80 MB RAM | Met (upper bound; phone+proxy+host share process) |

## Phone Resource Cost & Profiled Allocations (2026-12-13)

- **Encrypted STATE hot path**: Uses library-based Torann `CipherState` AEAD (`SecureSession.kt`). `SecureSessionTests.reportStateEncryptAndDecryptAllocations` (2,000 warmed frames): **5,744.0 B/op** (`11,488,000 B / 2,000`) for `encrypt` and **5,784.0 B/op** (`11,568,000 B / 2,000`) for `tryDecrypt`.
- **Idle & Suspended gating**: When input is unchanged, `StateSender` transmits only the 30 Hz heartbeat (`33 ms`). On `Suspended` or `Idle`, `PhoneLinkSession` + `UdpPadClient` stop `StateSender`, release `WifiLock`, pause `RebindableUdpSocket` (closing socket + interrupting RX thread), and shut down `statsExecutor`, re-binding on resume.
- **Display & UI power**: `PhantomPadTheme` defaults to dark mode (`#0B1620` background, `#12212E` surface, `#00D4F0` accent); `ControllerScreen` sets `window.attributes.preferredRefreshRate` to `60 Hz` by default (configurable `60 Hz` / `Native` on `HomeScreen`) *(palette and `Refresh rate` placement reflect the `2026-12-13` benchmark build; in `v1.0.0`, the graphite/red theme is active and `Refresh rate` lives under `Settings` → `Display` above `Paired PCs`)*.

### Android Profiling Commands

```powershell
$pkg = "io.github.adyan5786.phantompad"
adb shell dumpsys batterystats --reset
adb shell dumpsys gfxinfo $pkg reset
# Run 30-minute baseline (screen-on idle) or Active session, then capture:
adb shell dumpsys gfxinfo $pkg
adb shell dumpsys batterystats $pkg
adb shell dumpsys thermalservice
```

### 30-Minute Phone Session (Section 4.5)

| Mode | Setup | Duration | Battery Delta (%) | Temperature Trend | Jank (%) | Section 4.5 Budget | Result |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Screen-on idle baseline | Samsung Galaxy S21 FE (degraded battery), screen on at Home, ~50% brightness, 60 Hz, dark UI, hotspot on (PC connected, idle) | 31m 23s | -5% (`89% → 84%`; `193 mAh` device, `0.16 mAh` app CPU) | Status `0` (`BAT 36.4°C → 34.8°C`, `SKIN 36.6°C → 38.4°C`) | n/a | Baseline | Recorded |
| Active controller | Samsung Galaxy S21 FE Active (60 Hz cap, dark UI, Torann crypto, hotspot) + Windows host | 31m 28s | -7% (`84% → 77%`; **`+2%` delta** over idle; `269 mAh` device, `12.4 mAh` app CPU) | Status `0 → 1` (`BAT 35.1°C → 37.8°C`, `SKIN 38.4°C → 39.0°C`, `AP 42.2°C`) | 0.01% (`6 / 45,657` frames; `p50=5 ms`, `p95=8 ms`, `p99=11 ms`) | <= 8%/30m delta over idle, < 1% jank | Met (`+2%` delta, `0.01%` jank, `0` ART GC pauses; 2 sub-second hotspot Wi-Fi poll reconnects, rumble slightly strong) |
| Active controller + 125 Hz motion (P9.5) | Samsung Galaxy S21 FE Active (60 Hz cap, `#000000` Wide layout, 50% haptics, 70% rumble, 125 Hz / 8 ms gyro + tilt, Wi-Fi, unplugged) + Windows host | 30m | -7% (`69% → 62%`; **`+2%` delta** over idle; `288 mAh` device, `47.2 mAh` app CPU, `0.596 mAh` sensors) | Status `1 → 0` (`BAT 37.2°C → 35.9°C`, `SKIN 38.7°C → 37.7°C`) | 0.06% (`15 / 23,165` frames; `p50=5 ms`, `p95=9 ms`, `p99=11 ms`) | <= 8%/30m delta over idle, < 1% jank | Met (`+2%` delta, `0.06%` jank, `0` ART GC pauses, no throttling; `125 Hz` / `8 ms` kept as default sensor rate) |

Outcome: Continuous 125 Hz (8 ms) IMU streaming in P9.5 (~20 min *Tears of the Kingdom* gyro aim + ~10 min *Mario Kart 8 Deluxe* tilt steering) drew 0.596 mAh of sensor power over 30 minutes with 0 ART GC pauses, 0.06% frame jank, and no thermal throttling (`BAT 37.2°C → 35.9°C`, `SKIN 38.7°C → 37.7°C`), so 125 Hz (8 ms) was kept as the default sensor rate without dropping to 100 Hz.