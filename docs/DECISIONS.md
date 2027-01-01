# DECISIONS
D-001 Name: PhantomPad (working name; confirm availability before first public release).
D-002 License: GPL-3.0-or-later. Keeps every dependency option open and keeps improvements open.
D-003 Platforms: Android phone (minSdk 31 goal, targetSdk 36) and Windows 10/11 x64 host. Android only; no iOS.
D-004 Stack: Kotlin + Compose (phone); C# on .NET 10 (host); WinForms tray UI; self-contained publish. Core logic has no UI dependency.
D-005 Virtual device: Xbox 360 via ViGEmBus 1.22.0 behind IVirtualPad. VIIPER backend is future phase F7 and the contingency if ViGEm fails.
D-006 Transports: one UDP socket over any IP link (Wi-Fi, phone hotspot, USB tether); Bluetooth RFCOMM carrying the same frames. No remote/internet mode.
D-007 Protocol: binary, versioned; header with 64-bit counter (nonce in encrypted mode); STATE snapshots, latest wins; tap-safety latch + ack; reliable control mini-channel; reserved ranges for touchpad, keyboard, mouse, raw motion.
D-008 Security: Noise XX for pairing with 6-digit code comparison, Noise IK for reconnect; no custom primitives. Crypto library (P4.1): `Torann` 0.3.2 (NuGet) on Windows/.NET 10 and `com.stonygrey:torann:0.3.2` (Maven Central) on Android/Kotlin (MIT, Noise rev 34, explicit `SetSendNonce`/`SetReceiveNonce` for UDP reordering, zero-alloc `Span<byte>` transport on C#). `minSdk` stays 31 (does not need to rise to 33: Torann tests on API 33, but its Conscrypt `ChaCha20/Poly1305/NoPadding` + `IvParameterSpec` and Bouncy Castle `X25519` calls only require API 28+; `ch.trancee:noise-protocol` was rejected because JCA `XDH`/`XECPublicKeySpec` requires API 33 and JVM 21). See `docs/spikes/crypto-lib.md`.
D-009 Host listens on one UDP port; scoped Windows Firewall rule (Private, LocalSubnet, our exe); per-packet interface check; silent to unauthenticated senders.
D-010 Motion is mapped on the phone into ordinary PadState; raw motion fields reserved for DSU/DS4 later.
D-011 Lifecycle grace: user/error 0 s; suspend and idle 15 s; link loss 20 s. Idle pause after 5 min (configurable). Auto-reconnect only after suspend, idle or link loss.
D-012 Privacy: no internet use, telemetry or accounts.
D-013 Online games with anti-cheat are not supported; documented, not engineered around.
D-014 v1 is one phone; the host session manager is designed for N.
D-015 Layout format: own versioned JSON (.phantomlayout). .mlo import is future phase F4.
D-016 Keyboard and mouse are future phases F2/F3; layout actions for them are reserved.
D-017 Performance budgets as in ARCHITECTURE.md; recalibrated at P3.5.
D-018 Android local-network: declare ACCESS_LOCAL_NETWORK, request at runtime on API 37+, never declare NEARBY_WIFI_DEVICES.
D-019 minSdk 31; may become 33 if the chosen crypto library requires it (P4.1).
D-020 Hotspot/USB: phone selects its network interface by subnet, not by interface name.
D-021 Bluetooth library: raw Winsock AF_BTH (ws2_32.dll P/Invoke) + BluetoothGetDeviceInfo (bthprops.cpl) on Windows; platform android.bluetooth.BluetoothSocket on Android. Picked over 32feet (InTheHand.Net.Bluetooth 4.2.2) because 4.2.2 removed pre-accept Authenticate/Encrypt/Server socket access and adds an unnecessary NuGet dependency while wrapping the same AF_BTH driver; P6 host must still enforce Noise IK + IKeyStore since unbonded createInsecureRfcommSocketToServiceRecord can connect. See docs/spikes/bluetooth.md.
D-022 Hardware reality: the reference test PC uses a 2.4 GHz-only Wi-Fi + Bluetooth combo dongle. USB tethering is the reference link for baselines; Wi-Fi and Bluetooth targets are set from measured baselines.
D-023 DSCP/traffic-class marking of controller UDP traffic is an experiment in P5.6; it ships only if measurements show a benefit.
D-024 Reference hardware: Realtek RTL8723B Wi-Fi (2.4 GHz, 802.11n) + Realtek Bluetooth 4.0 on one USB dongle. Bluetooth is treated as a first-class transport; USB tether is the baseline; no hardware purchase is assumed.
D-025 Grace ownership: HostSession owns the link-loss grace; PadLifecycle owns user, error, suspend and idle graces. Wire with PadLifecycleOptions.LinkLost = 0.
D-026 Protocol amendments queued: HS_MSG (0x44) replaces PAIR_REQ/PAIR_RESP in P4.2; DISCOVER_REQ padded in P5.1; HELLO/HELLO_ACK are dev-link only; AEAD is ChaCha20-Poly1305 only.
D-027 Allocation tests warm up, measure many iterations, assert a tiny bound, and never skip silently. JVM numbers are checked on the CI Java version too.
D-028 Bluetooth RFCOMM measured about 100 ms input batching and about 198 ms median round trip on the reference dongle; P6.2-P6.5 on hold; viability thresholds: action games need phone-to-PC gap p99 under 40 ms with no 100 ms bursts; casual-only under 120 ms.
D-029 Torann 0.3.2 pinned on both platforms; SecureSession is the only code that touches it, so it can be replaced locally. MIT notices to THIRD_PARTY_NOTICES.md.
D-030 Allocation tests warm up at least 20,000 iterations (10,000 on the host), run several rounds, assert on the smallest round, and fail loudly when the counter is unsupported. Supersedes the wording of D-027.
D-031 Paired hosts are identified by host id (hash of the static public key); IP addresses are per-transport hints only.
D-032 The host rebinds its sockets after network changes; WLAN AutoConfig scanning on no-internet hotspots is a documented cause of drops, handled by Network Check guidance rather than by disabling the service.
D-033 Claude pool is small: Sonnet 5.5 alone is the fallback for Tier A and B; Opus only for short read-only reviews or one hard design question.
D-034 Congestion experiments (traffic class EF, watchdog 400 ms) run one change at a time against the TEST-5B reference; defaults change only if measurements show a benefit.
D-035 Bluetooth: RFCOMM transport cancelled (P6.2-P6.5); Bluetooth PAN documented as a zero-code fallback for slow-paced games (median RTT about 30 ms, gap p99 about 153 ms); BLE spike deferred to optional phase F11.
D-036 DSCP EF (0xB8) is enabled by default on Android controller UDP sockets after Run B cut hotspot download RTT p99 by >60% and kept all gaps under 150 ms with zero watchdog trips; default 250 ms watchdog is unchanged.
D-037 PC app enables WinForms dark mode (`Application.SetColorMode(SystemColorMode.Dark)`, guarded with `#pragma warning disable WFO5001` on .NET 10) for native dark window chrome/scrollbars and applies explicit `DesignTokens` colours (`#0B1620` bg, `#12212E` surface, `#00D4F0` accent) across Status, Pair, Devices, and HostStatus forms.
D-038 Sticks default to the FIXED origin with the enlarged touch zone (tested on the S21 FE); supersedes the relative-default wording in Addendum 7.
D-039 The PC windows move to WPF in one main window with a left menu; the tray icon stays a WinForms NotifyIcon; view-models are reused.
D-040 No hand-written cryptographic primitives. The P8.4 cipher was removed (P8.4-1).
D-041 Claude pool is for short read-only reviews only (about 5% of the five-hour window each); implementation prompts run on Gemini. Measured: a Tier B prompt on Sonnet 5.5 cost 54% of the five-hour and 28% of the weekly Claude pool.
D-042 DSU motion is verified for landscape with the USB port on the right only; the controller screen is locked to that orientation in DSU mode. A mid-session flip cannot be supported with emulator sensor fusion.
D-043 Axis, sign and frame bugs: reference-pose table and tests first; at most two gameplay-guess attempts before a read-only review.
D-044 Helium replaces Hydrogen as the executor and the Tier A model (Medium thinking); two-prompt trial passed — Helium stays as executor; Hydrogen stays as a fallback while available.
D-045 A layout's motion block is its default; Settings, Motion edits a per-layout override stored by layout id; presets are read-only; existing global motion settings migrate into the two current layouts' overrides.
D-046 The Switch preset is an asymmetric Switch Pro layout; the earlier personal wide layout lives under My layouts (Switch (2)). Exit stays bottom-centre.
D-047 Portrait layouts (upright Wii remote) are deferred: they need a verified portrait axis transform for DSU. A conditional TILT button for stick mode and a per-layout control-scale slider are optional Phase 11 additions.
D-048 Reviews on the Claude pool are scoped to named files and run at Medium (5 to 15% of its weekly pool); never a whole-phase review at High.
D-049 Presets are never edited in place: Duplicate to edit creates a copy in My layouts. Align and distribute stay in the core for now; the editor screen exposes no multi-select in v1.
D-050 Protocol v1 keeps the phone send time as the motion timestamp; a later protocol version may add a sensor timestamp, negotiated through the existing version range.
D-051 Play, Test mode and the editor use the same widget rectangles; heavy overlap is a hint in the editor, not a silent move.
D-052 Supported means verified: Android 16 on the S21 FE and Windows 11 are verified; other versions are best effort until a tester confirms them.
D-053 Code signing plan: apply to the SignPath Foundation programme; keep releases unsigned and documented until approved.
D-054 The Windows app is self-contained, so .NET security fixes ship only through new releases: patch release on each .NET 10 servicing advisory or at least quarterly.
D-055 After v1.0.0, main stays releasable: features are built on branches, merged after CI and a device check, and released with a tag; v1.0.x fixes go to main directly.
D-056 v1.1–v1.10 roadmap locked: single-phone features ship first (v1.1–v1.8, including Zorin OS Linux host in v1.8; Steam Deck unverified) and multi-phone features (F1 + two-phone Wii Remote/Nunchuk) sit at v1.9–v1.10. F4 (.mlo) and F11 (BLE) skipped; F7/F10 (VIIPER) monitored; Android 17 deferred. v1.1.0 adds IVirtualPadBackend + ViGEm DS4 native gyro while keeping Protocol v1 unchanged (phone-side lightbar edge glow moves to v1.6.0 Protocol v2).
D-057 v1.2.0 adds optional PC keyboard/mouse input via additive Protocol v1 KEYBOARD (0x03) and MOUSE (0x04) frames gated by authenticated CONFIG FEATURE_PC_INPUT (0x0004), routed to a default-OFF unelevated WindowsPcInputSink with a strict allowlist/blocklist that keeps Alt+Tab while blocking dangerous OS combos (elevated windows remain blocked by UIPI). Non-DSU layouts may use PORTRAIT orientation (refining D-047; DSU motion remains locked to USB-right landscape per D-042), enabling the redesigned portrait Media & Mouse preset with scroll strip and deferred double-tap-and-drag. Schema v1 adds optional per-layout hardwareBindings for physical phone button capture and mapping.
D-058 In-game feel & Motion Companion (v1.3.0, Android-only; Protocol v1 and host/ untouched; schemaVersion = 1 strictly additive): adds optional stick deadzoneShape (RADIAL/AXIAL) and outerDeadzone, trigger sticky and hairTriggerThreshold, visibleWhen.tiltEnabled (STICK mode only), and LayoutAction.TiltSwitch (BUTTON only). Motion Companion runs with an empty widget list and strictly neutral touch/hardware inputs (in DSU mode sticks are strictly 0); explicit user-selected Sticks mode remains active in Companion without overwriting saved per-layout motion overrides. Recenter in Companion DSU mode resets only the phone's local HUD baseline (Protocol v1 sends raw accel/gyro with no host recenter command). Screen dimming always restores BRIGHTNESS_OVERRIDE_NONE on pause, stop, exit, and dispose.