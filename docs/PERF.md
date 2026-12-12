# PhantomPad Performance Runs

All RTT values are round trip, measured on the phone. One-way is about half.

| Date | Setup | Duration | p50 RTT (ms) | p95 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-03 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 11m | n/a | n/a | n/a | 0.00 | 63.44 | Phase 3 first-playable baseline (`--dev-link`); host CSV only, RTT was not measured yet; 0 watchdogs |
| 2026-12-10 | Samsung Galaxy S21 FE (USB Tethering) + Windows 11 PC | 9m16s | 3.24 | 4.53 | 7.58 | 0.00 | 79.79 | Wide layout (`--dev-link`, `10.37.33.19`); phone log 556 s; 0 watchdogs. Corrects an earlier version of this row that included a 27 s hotspot verification run |
| 2026-12-10 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 8m07s | 4.41 | 55.87 | 123.23 | 0.00 | 199.55 | Wide layout (`--dev-link`, `10.251.236.163`); phone log 487 s; 0 watchdogs; see phases below |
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

## Measured Soak Runs & Chosen Defaults (P5.6 / P5.7)

| Mode | Duration | Samples | Loss | Max Gap | Rx Gap p99 | Watchdog | Chosen Settings |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| USB Tethering (P5.7) | 34 min | 1,907 | 0.00% | 50.81 ms | 36.11 ms | 0 | Default (heartbeat 30 Hz, send cap 125 Hz) |
| Mobile Hotspot 2.4 GHz (P5.6) | 31 min | 1,784 | 0.00% | 89.98 ms | 59.31 ms | 0 | Default (heartbeat 30 Hz, send cap 125 Hz) |

## Hotspot run, 2026-12-10, by phase (UTC)

| Window | p95 RTT (ms) | p99 RTT (ms) |
| --- | --- | --- |
| 19:50 to 19:53 (first 3 minutes) | 61 to 90 | 117 to 155 |
| 19:53 to 19:58 (remaining) | 20 to 25 | 31 to 42 |

Findings: seconds where the phone shows an RTT spike are the same seconds where the host saw 100 to 200 ms between frames (for example host gap 199.55 ms and phone p99 165 ms at 19:52:07 UTC). Frames arrived late, not lost: loss 0%, stale drops 0. Cause of the bad first 3 minutes is not yet known; to be tested in P5.5 and P5.6.