# PhantomPad Performance Runs

All RTT values are round trip, measured on the phone. One-way is about half.

| Date | Setup | Duration | p50 RTT (ms) | p95 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-03 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 11m | n/a | n/a | n/a | 0.00 | 63.44 | Phase 3 first-playable baseline (`--dev-link`); host CSV only, RTT was not measured yet; 0 watchdogs |
| 2026-12-10 | Samsung Galaxy S21 FE (USB Tethering) + Windows 11 PC | 9m16s | 3.24 | 4.53 | 7.58 | 0.00 | 79.79 | Wide layout (`--dev-link`, `10.37.33.19`); phone log 556 s; 0 watchdogs. Corrects an earlier version of this row that included a 27 s hotspot verification run |
| 2026-12-10 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 8m07s | 4.41 | 55.87 | 123.23 | 0.00 | 199.55 | Wide layout (`--dev-link`, `10.251.236.163`); phone log 487 s; 0 watchdogs; see phases below |

## Hotspot run, 2026-12-10, by phase (UTC)

| Window | p95 RTT (ms) | p99 RTT (ms) |
| --- | --- | --- |
| 19:50 to 19:53 (first 3 minutes) | 61 to 90 | 117 to 155 |
| 19:53 to 19:58 (remaining) | 20 to 25 | 31 to 42 |

Findings: seconds where the phone shows an RTT spike are the same seconds where the host saw 100 to 200 ms between frames (for example host gap 199.55 ms and phone p99 165 ms at 19:52:07 UTC). Frames arrived late, not lost: loss 0%, stale drops 0. Cause of the bad first 3 minutes is not yet known; to be tested in P5.5 and P5.6.