# PhantomPad Performance Runs

| Date | Setup | Duration | p50 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-03 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 11m | 0.00 | 0.00 | 0.00 | 63.44 | Phase 3 first-playable baseline (`--dev-link`); 0 watchdogs; ~650 run samples (938 daily total, 65.21 ms daily max gap); host CSV logs 0.00 ms RTT (computed client-side on phone) |
| 2026-12-10 | Samsung Galaxy S21 FE (USB Tethering) + Windows 11 PC | 10m | 3.29 | 28.13 | 0.00 | 79.79 | Wide layout (`--dev-link`, `10.37.33.19`); p95 RTT 5.71 ms; 0 watchdogs (583 phone / 610 host samples) |
| 2026-12-10 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 10m | 4.41 | 123.23 | 0.00 | 199.55 | Wide layout (`--dev-link`, `10.251.236.163`); p95 RTT 55.87 ms; 0 watchdogs (487 phone / 617 host samples) |
