@'
# PhantomPad Performance Runs

| Date | Setup | Duration | p50 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-03 | Samsung Galaxy S21 FE (Mobile Hotspot) + Windows 11 PC (Wi-Fi) | 11m | 0.00 | 0.00 | 0.00 | 63.44 | Phase 3 first-playable baseline (`--dev-link`); 0 watchdogs; ~650 run samples (938 daily total, 65.21 ms daily max gap); host CSV logs 0.00 ms RTT (computed client-side on phone) |
'@ | Set-Content docs\PERF.md -Encoding UTF8