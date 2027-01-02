# CODEMAP.md
One line per file or module: path | purpose | key types | tests. Under 160 characters per line. Update only entries you touched.

## Android core (android/core)
android/core/build.gradle.kts | Pure Kotlin/JVM module build (JVM 17, Torann, kotlinx-serialization-json, JUnit) | - | SmokeTest, ProtocolVectorTests, ScenarioRunnerTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/PhantomPadDefaults.kt | Measured protocol and input defaults (125 Hz cap, 30 Hz heartbeat, timeouts) | PhantomPadDefaults | StateSenderTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/PadState.kt | Xbox 360 button flags and normalized pad state | PadButtons, PadState | FrameFuzzAndRoundTripTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/StateSenderOptions.kt | Configurable 8 ms min interval and 33 ms heartbeat options | StateSenderOptions | StateSenderTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/StateSender.kt | 0-alloc 125 Hz STATE sender (+DSU motion), 33 ms heartbeat, tap latch | StateSender, StateFrameSink | StateSenderTests, ScenarioRunnerTests, MotionDsuTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/PadTouchMath.kt | Pure 0-alloc stick radial clamp, deadzone, 8-way d-pad, trigger math | PadTouchMath | PadTouchMathTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/XboxControllerLayout.kt | Hard-coded landscape Xbox geometry & hit-test (+RECENTER) | XboxControllerLayout | PadTouchMathTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/WideControllerLayout.kt | Hard-coded landscape Wide controls (+recenter, BACK/START) & hit-test | WideControllerLayout, WideWidgetDef | WideControllerLayoutTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/ControllerTouchTracker.kt | 0-alloc multitouch pointerId tracker producing PadState fields | ControllerTouchTracker | PadTouchMathTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/pad/RumbleController.kt | Pure motor/press/rumble-strength amplitude mapper & expiry controller | RumbleSink, RumbleMapper, RumbleController | RumbleControllerTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/MotionConfig.kt | Motion/tilt/DSU config | MotionConfig, MotionOutput, TiltOutputAxis | TiltSteerMapperTests, MotionDsuTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/MotionWireEncoding.kt | 0-alloc DSU gyro and accel wire encoding | MotionWireEncoding | MotionDsuTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/OneEuroFilter.kt | 0-alloc 1D 1-Euro filter | OneEuroFilter | GyroStickMapperTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/GyroStickMapper.kt | 0-alloc bias-aware gyro-to-right-stick mapper (+no-GYRO fallback) | GyroStickMapper | GyroStickMapperTests, ControllerCanvasLayoutTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/MotionSource.kt | Sensor source (+accel) & fan-out | CompositeMotionListener, MotionSensorKind | TiltSteerMapperTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/TiltSteerMapper.kt | 0-alloc tilt-to-axis mapper + recenterHold + TiltSwitch gating | TiltSteerMapper | TiltSteerMapperTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/MotionLifecycleController.kt | Registers MotionSource (+accel for DSU) while Active/Weak | MotionLifecycleController | MotionLifecycleTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/GyroBiasCalibration.kt | 0-alloc 3s gyro bias calibrator | GyroBias, GyroBiasCalibrator | GyroCalibrationAndDriftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/GyroBiasStore.kt | Per-device atomic gyro bias file store | IGyroBiasStore, FileGyroBiasStore | GyroCalibrationAndDriftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/GyroDriftSelfCheck.kt | 0-alloc 60s gyro drift self-check | GyroDriftSelfCheck, GyroDriftCheckResult | GyroCalibrationAndDriftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/motion/MotionPadPipeline.kt | Thread-safe 0-alloc motion+touch+DSU (+raw tilt recenter) | MotionPadPipeline, PadOutputSink | GyroCalibrationAndDriftTests, MotionDsuTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/InputGeometry.kt | Pure 2D hit shapes, non-stick priority, smallest-area-then-zOrder hit-test | HitShape, RectZone, CircleZone, HitTesting | DpadAndMultiTouchTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/StickMath.kt | 0-alloc stick math, RADIAL/AXIAL, outerDz, expo, computeSampleInto | StickMath, StickDeadzoneShape, StickSpec | StickAndTriggerInputTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/DpadAndTriggerMath.kt | 8-way d-pad hysteresis, sticky/hair-trigger math | DpadMath, TriggerSpec, TriggerMath | DpadAndMultiTouchTests, StickAndTriggerInputTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/InputWidget.kt | Widget specs (+Touchpad, visibleWhen.tiltEnabled, isTiltControl) | InputWidget, ButtonWidget, StickWidget, TouchpadWidget | ControllerCanvasLayoutTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/PcInputAccumulator.kt | 0-alloc PC keyboard ring & coalesced mouse/tap accumulator | PcInputSink, PcInputAccumulator, MutableKeyEvent, MutableMouseState | DpadAndMultiTouchTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/HardwareKeyMapper.kt | 0-alloc Android hardware keyCode mapper (pad/trig/PC/mouse) | HardwareKeyMapper | DpadAndMultiTouchTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/MultiTouchProcessor.kt | 0-alloc touch+PC+tp+hw+sticky trig(+lock/val redraw, dz clear) | MultiTouchProcessor | DpadAndMultiTouchTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/OledBurnInShift.kt | 0-alloc 8-point OLED burn-in pixel-shift helper (60s step, [-2,+2]) | OledBurnInShift | TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/CanvasInsets.kt | Pure cutout/gesture-nav safe bounds and accidental edge-touch guard | SafeInsets, EdgeGuard, CanvasInsets | ControllerCanvasLayoutTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/input/ControllerWidgetLayout.kt | LayoutDocument builder (+TOUCHPAD, isTiltControl, opacity, filterVisible) | ControllerWidgetLayout, WidgetVisual | ControllerCanvasLayoutTests, LayoutTransformAndBindingTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutTransform.kt | Normalized->px, controlScale, mirror, overlap (>85%), tiltEnabled | LayoutTransform | LayoutTransformAndBindingTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutPresets.kt | Loader for 8 read-only presets (Xbox..Minimal, media_mouse #5) | LayoutPresets | LayoutPresetsTests
android/core/src/main/resources/layouts/*.json | 8 read-only presets (portrait media_mouse, preset motion defaults) | - | LayoutPresetsTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/BuiltinLayouts.kt | Built-in preset facade backed by LayoutPresets (+MEDIA_MOUSE) | BuiltinLayouts | LayoutTransformAndBindingTests, ControllerCanvasLayoutTests, LayoutPresetsTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutModels.kt | v1 doc (+AUTO, variant, scale, menuPos, bg, iconAssetId, tp opts) | LayoutDocument, LayoutVariant, LayoutBackground, NormalizedPoint | LayoutCodecAndValidationTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutActionAndMacro.kt | Polymorphic actions (+TiltSwitch, PC actions, allowlist) | LayoutAction, PcActionAllowlist, MacroDefinition | LayoutCodecAndValidationTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutMotionSpec.kt | 17-field MotionConfig serialization (+JSON encode/decode) | LayoutMotionConfig | LayoutCodecAndValidationTests, MotionSettingsCardTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutMigration.kt | Non-throwing JSON layout schema migration pipeline (empty for v1) | LayoutMigration, LayoutMigrator, MigrationResult | LayoutMigrationTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutValidator.kt | Validator (+scale, menuPos, assetId, variant, TiltSwitch, hwBind) | LayoutValidator, ValidationResult | LayoutCodecAndValidationTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutCodec.kt | Non-throwing 256 KiB-bounded strict-UTF8 JSON codec (+depth<=64, BOM) | LayoutCodec, LayoutDecodeResult, LayoutEncodeResult | LayoutCodecAndValidationTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutStore.kt | Atomic .phantomlayout store (+100 cap, LayoutCreationHelper) | ILayoutStore, FileLayoutStore, LayoutCreationHelper | LayoutStorageAndTransferTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutTransfer.kt | Export/import (+userMessage, 100 cap) | LayoutTransfer, ImportConflictStrategy, LayoutImportResult | LayoutStorageAndTransferTests, LayoutImportFuzzTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutErrorMessages.kt | Plain-language errors (no raw fallback/id leak) | LayoutErrorMessages | LayoutDraftAndErrorsTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/LayoutDraftStore.kt | Atomic draft store & gen-guarded autosaver (single task) | ILayoutDraftStore, FileLayoutDraftStore, DraftAutosaver | LayoutDraftAndErrorsTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/editor/EditorState.kt | Editor state (+selectedIds, activeVariant, lastCoalesceKey) | EditorState, EditorVariant, EditorResult | EditorTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/editor/EditorCommand.kt | Pure v1 editor cmds (+multi move/del/align/dist, mirror, scale, menuPos) | EditorCommand | EditorTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/editor/WidgetDefaults.kt | Unique IDs & widget defaults (+TOUCHPAD) | WidgetDefaults | EditorTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/editor/EditorGeometry.kt | Grid snap, bounds, align | EditorGeometry | EditorTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/editor/LayoutEditor.kt | Validated reducer (+multi-select, mirror, scale, menuPos, AUTO variant) | LayoutEditor | EditorTests, TiltSwitchAndOledShiftTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/time/IClock.kt | Injectable monotonic clock and timer scheduling interface | IClock, ScheduledTask | FakeClock
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/ProtocolConstants.kt | Wire v1 constants (+PC input), enums | ProtocolConstants, MessageType, ConfigFeatures | ProtocolVectorTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/PcKeyCode.kt | Curated logical PC keyboard key codes & 0-alloc check | PcKeyCode | ProtocolVectorTests, FrameFuzzAndRoundTripTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/ProtocolMessages.kt | v1 header and payload types (+Keyboard/Mouse mutable+immutable) | FrameHeader, StatePayload, KeyboardPayload, MousePayload | ProtocolVectorTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/FrameWriter.kt | Non-throwing v1 frame encoders (0-alloc STATE/KEYBOARD/MOUSE) | FrameWriter | ProtocolVectorTests, FrameFuzzAndRoundTripTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/FrameReader.kt | Non-throwing stream/header/STATE/KEYBOARD/MOUSE decoders (0-alloc) | FrameReader, MutableHeaderResult | ProtocolVectorTests, FrameFuzzAndRoundTripTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/FrameReaderPayloads.kt | Non-throwing v1 payload decoders (+Keyboard/Mouse) | FrameReaderPayloads, ReadResult | ProtocolVectorTests, FrameFuzzAndRoundTripTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/ControlChannelTypes.kt | Reliable control channel message, status, and options types | ControlTransmit, ControlMessage, ControlReceiveStatus, ControlChannelOptions | ControlChannelTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/protocol/ControlChannel.kt | Reliable mini-channel (+KEYBOARD), 50/100/200/400 ms retries, 64-ID window | ControlChannel | ControlChannelTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/PhoneSessionTypes.kt | PhoneSession states/events/EndReason codes | PhoneSessionState, PhoneSessionEvent, PhoneAction, PhoneSessionOptions, EndReason | PhoneSessionTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/PhoneSession.kt | Pure phone lifecycle state machine with auto-reconnect guard and IClock timers | PhoneSession | PhoneSessionTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/ISession.kt | Session encryption seam and mutable result holder | ISession, MutableSessionResult | SecureSessionTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/ReplayWindow.kt | 64-entry anti-replay sliding window over u64 frame counters | ReplayWindow | SecureSessionTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/SecureSession.kt | Torann Noise AEAD transport (locked header read, header AAD, replay) | SecureSession, PeerStaticValidator | SecureSessionTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/SecureSessionHandshake.kt | Noise XX pairing and version-negotiated Noise IK reconnect over HS_MSG | HandshakeWriteMessageResult, HandshakeFrameReadResult | SecureSessionTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/PairingCodec.kt | Non-throwing pairing op codec over encrypted Layout frames | PairingOp, DecodedPairingOp, PairingCodec | PairingClientTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/PairingClient.kt | Pure Noise XX pairing initiator with IClock retries, hostId/hint save | PairingClient | PairingClientTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/HostIdentityProbe.kt | Companion DISCOVER_REQ probe detecting wrong host static key | HostIdentityProbe | ReconnectClientTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/ReconnectClient.kt | IK reconnect, mono wire counter map, msgId=1, PC input | ReconnectClient | ReconnectClientTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/session/PhoneLinkSession.kt | Wires PhoneSession & ReconnectClient (+CONFIG/PC input/releaseAll) | PhoneLinkSession | PhoneLinkSessionTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/stats/LinkStatsCalculator.kt | Pure EWMA RTT, RFC 3550 jitter, and sliding loss window calculators | LinkStatsCalculator, RttSmoother, JitterCalculator, LossWindowCalculator | LinkStatsCalculatorTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/stats/PhoneStatsCsvLogger.kt | Phone CSV (+traffic_class), 7-file logger, GapTracker | IntervalGapTracker, PhoneStatsCsvLogger, PhoneStatsSample | PhoneStatsCsvLoggerTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/trust/KeyStoreModels.kt | Identity & hostId-keyed trust models, pinned LinkKind codes | IdentityKeyPair, PairedHostRecord, LinkKind | TrustModelsTests, AndroidKeyStoreTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/trust/HostResolver.kt | Resolves paired host by hostId, single record, or picker | HostResolver, HostResolution | HostResolverTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/trust/IKeyStore.kt | Phone identity and paired-host store interface | IKeyStore | AndroidKeyStoreTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/discovery/DiscoveryModels.kt | Discovery models, SHA-256 HostIdHash (+hex), DiscoveryTransport seam | HostIdHash, InterfaceSubnet, DiscoveryStep, DiscoveryResult, DiscoveryTransport | DiscoveryClientTests
android/core/src/main/java/io/github/adyan5786/phantompad/core/discovery/DiscoveryClient.kt | Pure 3-step LAN discovery over paired hosts' address hints | DiscoveryClient | DiscoveryClientTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/SmokeTest.kt | Core unit test smoke check | SmokeTest | SmokeTest.instantiatesCoreClass
android/core/src/test/java/io/github/adyan5786/phantompad/core/AllocationProbe.kt | JVM ThreadMXBean min-allocation test helper with warmup | AllocationProbe | StateSenderTests, FrameFuzzAndRoundTripTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/MiniJson.kt | Zero-dep JSON parser and vector file loader | MiniJson, TestVectors | ProtocolVectorTests, ScenarioRunnerTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/VectorPayloadVerifier.kt | Golden vector payload assertion (+KEYBOARD/MOUSE) | - | ProtocolVectorTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/ProtocolVectorTests.kt | Golden vector (+pc-input), truncation, malformed tests | ProtocolVectorTests | ProtocolVectorTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/FrameFuzzAndRoundTripTests.kt | Round-trip, fuzz, 0-alloc STATE/KEYBOARD/MOUSE tests | FrameFuzzAndRoundTripTests | FrameFuzzAndRoundTripTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/FaultSim.kt | Deterministic seeded loss, duplicate, reorder, delay sim | FaultSim, FaultSimOptions | ScenarioRunnerTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/ScenarioRunner.kt | JSON scenario runner driving FakeClock and StateSender | ScenarioRunner | ScenarioRunnerTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/ScenarioRunnerTests.kt | Runs all protocol/scenarios/*.json tests against StateSender | ScenarioRunnerTests | ScenarioRunnerTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/ControlChannelScenarioRunner.kt | FaultSim wire-simulation runner driving FakeClock and ControlChannel | ControlChannelScenarioRunner | ControlChannelTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/protocol/ControlChannelTests.kt | Unit and FaultSim tests for ControlChannel loss, dup, reorder, ack-loss, exhaustion, wrap | ControlChannelTests | ControlChannelTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/time/FakeClock.kt | Deterministic pooled IClock test double with advanceMs | FakeClock | StateSenderTests, ScenarioRunnerTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/pad/StateSenderTests.kt | Unit, idle-heartbeat, latch, 0-alloc tests | StateSenderTests | StateSenderTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/pad/PadTouchMathTests.kt | Unit tests for radial clamp, deadzone edges, 8-way d-pad, multitouch | PadTouchMathTests | PadTouchMathTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/pad/WideControllerLayoutTests.kt | Bounds, non-overlap, BACK/START, and touch tests for WideControllerLayout | WideControllerLayoutTests | WideControllerLayoutTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/pad/RumbleControllerTests.kt | Mapping, press/rumble strength scaling, duration cap, stop-on-end tests | RumbleControllerTests | RumbleControllerTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/motion/FakeMotionSource.kt | In-memory MotionSource test double with timestamped sample emitters | FakeMotionSource | MotionLifecycleTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/motion/MotionLifecycleTests.kt | Unit & PhoneSession tests for MotionConfig, accel, and MotionSource | MotionLifecycleTests | MotionLifecycleTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/motion/MotionDsuTests.kt | DSU scaling, pipeline gating, StateSender motion block tests | MotionDsuTests | MotionDsuTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/motion/GyroStickMapperTests.kt | Synthetic gyro-to-right-stick, mode, latency, and 0-alloc tests | GyroStickMapperTests | GyroStickMapperTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/motion/TiltSteerMapperTests.kt | Tilt rotations, clamp, centre, holds | TiltSteerMapperTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/motion/GyroCalibrationAndDriftTests.kt | Calibration, bias store, 60s drift, CENTER | GyroCalibrationAndDriftTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/input/StickAndTriggerInputTests.kt | Stick RADIAL/AXIAL/outerDz, curves, hair-trigger | StickAndTriggerInputTests | StickAndTriggerInputTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/input/DpadAndMultiTouchTests.kt | Hysteresis, overlap, 10-ptr, sticky trig, 0-alloc | DpadAndMultiTouchTests | DpadAndMultiTouchTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/input/ControllerCanvasLayoutTests.kt | CanvasInsets, bounds, visibleWhen (+DSU tilt), FIXED/FLOATING hitboxes | ControllerCanvasLayoutTests | ControllerCanvasLayoutTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/input/TiltSwitchAndOledShiftTests.kt | TiltSwitch gating/validation/editor, tiltEnabled vis, OledBurnInShift, 0-alloc | TiltSwitchAndOledShiftTests | TiltSwitchAndOledShiftTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/LayoutCodecAndValidationTests.kt | Round-trip, dz/trigger opts, TOUCHPAD, validation | LayoutCodecAndValidationTests | LayoutCodecAndValidationTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/LayoutStorageAndTransferTests.kt | Atomic, rename, dup, blank/template, 100-cap, export/import tests | LayoutStorageAndTransferTests | LayoutStorageAndTransferTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/LayoutMigrationTests.kt | Unit tests for v1 migration pass-through, chaining, and failure | LayoutMigrationTests | LayoutMigrationTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/LayoutPresetsTests.kt | 8 presets (portrait+landscape ARs), order, defaults, margins | LayoutPresetsTests | LayoutPresetsTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/LayoutTransformAndBindingTests.kt | Transform, overlap hint, PC/touchpad binding tests | LayoutTransformAndBindingTests | LayoutTransformAndBindingTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/LayoutDraftAndErrorsTests.kt | Draft store, gen-guard race, batching, plain errors | LayoutDraftAndErrorsTests | LayoutDraftAndErrorsTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/LayoutImportFuzzTests.kt | Seeded mutated preset & adversarial import fuzz tests | LayoutImportFuzzTests | LayoutImportFuzzTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/editor/EditorTests.kt | Command, action compat, plain messages, align tests | EditorTests | EditorTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/layout/editor/EditorFuzzTests.kt | Undo/redo cap, batch, coalesceKey, PRNG tests | EditorFuzzTests | -
android/core/src/test/java/io/github/adyan5786/phantompad/core/session/PhoneSessionTests.kt | Table-driven 9x15 matrix, FakeClock timer, backoff, and auto-reconnect tests | PhoneSessionTests | PhoneSessionTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/session/SecureSessionTests.kt | XX/IK handshake, version nego, vector interop, tamper/replay/exhaustion tests | SecureSessionTests | SecureSessionTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/session/SecureSessionFuzzTests.kt | Seeded time/alloc-bounded fuzz tests for handshake parsing and TryDecrypt | SecureSessionFuzzTests | SecureSessionFuzzTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/session/PairingClientTests.kt | PairingClient tests: accept, decline, 120s timeout, 3-attempt, MITM, busy | PairingClientTests | PairingClientTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/session/ReconnectClientTests.kt | IK reconnect, revoked host, version mismatch, wrong-key probe tests | ReconnectClientTests | ReconnectClientTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/session/PhoneLinkSessionTests.kt | FaultSim lifecycle & socket-rebind integration | PhoneLinkSessionTests | PhoneLinkSessionTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/stats/LinkStatsCalculatorTests.kt | Unit tests for RTT smoothing, jitter, loss window eviction/reset | LinkStatsCalculatorTests | LinkStatsCalculatorTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/stats/PhoneStatsCsvLoggerTests.kt | Unit tests for phone CSV formatting, percentiles, and 7-file retention | PhoneStatsCsvLoggerTests | PhoneStatsCsvLoggerTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/trust/TrustModelsTests.kt | Unit tests for phone trust models | TrustModelsTests | TrustModelsTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/trust/HostResolverTests.kt | HostResolver & multi-IP, DHCP hint, picker, unknown/revoked tests | HostResolverTests | HostResolverTests
android/core/src/test/java/io/github/adyan5786/phantompad/core/discovery/DiscoveryClientTests.kt | Discovery order, multi-host hints, USB tether, 109B pad, hostId tests | DiscoveryClientTests | DiscoveryClientTests

## Android app (android/app)
android/app/build.gradle.kts | Android app module (SDK 36, min 31, VERSION, signing, R8 minify+shrink) | - | -
android/app/proguard-rules.pro | Minimal R8 keep rules for Torann reflection and kotlinx.serialization layouts/enums | - | -
android/keystore.properties.example | Placeholder release signing config template (copy to gitignored keystore.properties) | - | -
android/app/src/main/AndroidManifest.xml | App manifest (allowBackup=false) with INTERNET, ACCESS_NETWORK_STATE, ACCESS_LOCAL_NETWORK, WAKE_LOCK, VIBRATE | - | -
android/app/src/main/java/io/github/adyan5786/phantompad/MainActivity.kt | Router, draft recovery, display prefs, Motion Companion, hw-key | MainActivity, resolveControllerKeyDispatch | LayoutEditorPropertyTests, MotionCompanionTests
android/app/src/main/java/io/github/adyan5786/phantompad/motion/PhoneMotionCoordinator.kt | Per-layout motion prefs, CompanionMotionState, cal/drift, pipeline | PhoneMotionCoordinator, CompanionMotionState | MotionSettingsCardTests, MotionCompanionTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/PhoneUiState.kt | Pure UI state: Connect (+Companion), hosts, dev lock, HUD | PhoneTab, ConnectTabUiState, buildLastUsedHostsByLayoutId | PhoneUiStateTests, MotionCompanionTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/HomeScreen.kt | 3-tab shell, Connect tab (+Motion Companion button), prefs | HomeScreen, selectedLayoutScrollIndex | LayoutManagementUiTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/ControllerScreen.kt | Full-bleed Canvas, safeBounds Menu pill, Companion, drawer, neutral dispose | ControllerScreen, menuPillHorizontalShiftPx | MotionSettingsCardTests, QuickControlDrawerTests, MotionCompanionTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/QuickControlDrawer.kt | Flat drawer (+Companion toggle), AutoDimTimeout, ScreenDimController | QuickControlDrawer, PlayScreenOverlayState, ScreenDimController | QuickControlDrawerTests, MotionCompanionTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/MotionCompanionScreen.kt | OLED gyro view, PC-parity 2D tilt dot, cutout insets, >=56dp | MotionCompanionContent, motionCompanionModeLabel, companionDsuScreenY | MotionCompanionTests, DesignColorAuditTests
android/app/src/test/java/io/github/adyan5786/phantompad/ui/MotionCompanionTests.kt | Unit tests for Companion neutral PadState, overrides, orient, dim | MotionCompanionTests | MotionCompanionTests
android/app/src/main/java/io/github/adyan5786/phantompad/haptics/AndroidHaptics.kt | VibratorManager RumbleSink and short press haptic feedback | AndroidHaptics | -
android/app/src/main/java/io/github/adyan5786/phantompad/motion/AndroidMotionSource.kt | SensorManager MotionSource (gyro/gameRot/gravity/optional accel) at 8 ms | AndroidMotionSource | -
android/app/src/main/java/io/github/adyan5786/phantompad/motion/LayoutMotionStore.kt | Per-layout motion override store (+removeOverride, migration) | MotionPrefStore, SharedPrefsMotionPrefStore, LayoutMotionStore | MotionSettingsCardTests
android/app/src/main/java/io/github/adyan5786/phantompad/net/NetworkSelector.kt | Private IPv4 selector, cellular filter & event guard, LinkKind, API 37+ | NetworkSelector, NetworkInterfaceCandidate, SelectedInterface | NetworkSelectorTests
android/app/src/main/java/io/github/adyan5786/phantompad/net/NetworkLayer.kt | ConnectivityManager (cellular-ignore), WifiLock, bind, Screen/Net | NetworkLayer | -
android/app/src/main/java/io/github/adyan5786/phantompad/net/UdpPadClient.kt | UDP PhoneLinkSession, rebindable socket, rumble, motion, PC input (CONFIG-gated) | UdpPadClient, RebindableUdpSocket, InputCoalescer | UdpPadClientSocketTests
android/app/src/main/java/io/github/adyan5786/phantompad/net/LanDiscoveryScanner.kt | Interface-bound UDP discovery scanner (paired + discoverAll) | LanDiscoveryScanner | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/theme/Theme.kt | Dark-only flat 12 dp Material3 theme using DesignColors | PhantomPadTheme | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/theme/Type.kt | Geist and Geist Mono font families and 12/14/16/20/28 sp typography | GeistFamily, GeistMonoFamily, Typography | -
android/app/src/main/res/font/geist*.ttf | Bundled Geist and Geist Mono Regular fonts (OFL, see THIRD_PARTY_NOTICES.md) | - | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/DesignComponents.kt | 24 dp 2 dp-stroke line icons, up/down chevron, FlatCard, StatusBanner | FlatCard, StatusBanner, ChevronLineIcon | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/LayoutsTab.kt | Layouts tab: all 8 presets in New dialog, More menu, rename | LayoutsTab, starterTemplatesForNewLayout, validateRenameInput | LayoutManagementUiTests
android/app/src/test/java/io/github/adyan5786/phantompad/ui/LayoutManagementUiTests.kt | JVM tests for rename validation & last-used host tags | LayoutManagementUiTests | LayoutManagementUiTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/LayoutEditorIcons.kt | Extracted 2 dp-stroke line icons for editor top bar | - | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/LayoutEditorOverlays.kt | Grid (token alpha), handles, hitboxes, overlap outline | ResizeHandle, buildEditorWidgetLayout | LayoutEditorViewModelTests, LayoutEditorPropertyTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/LayoutEditorViewModel.kt | Editor VM (+TiltSwitch palette/batch, hwBind, tp) | LayoutEditorViewModel, ButtonPaletteChoice | LayoutEditorViewModelTests, LayoutEditorPropertyTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/LayoutEditorPropertySheet.kt | Props (+dzShape/outerDz, slider axis/auto-horiz, TiltSwitch) | LayoutEditorPropertySheet, triggerOptionsForModeSwitch | LayoutEditorPropertyTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/HardwareBindingsDialog.kt | Physical button capture/assign dialog (flat capture box) | HardwareBindingsDialog | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/LayoutEditorDialogs.kt | Add palette (+Touchpad), exit/discard/recover/details dialogs | AddWidgetPaletteDialog, RecoverDraftDialog, LayoutDetailsDialog | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/LayoutEditorScreen.kt | 2-row portrait / 1-row landscape editor bar, Test, recover | LayoutEditorScreen, useTwoRowEditorTopBar | LayoutEditorPropertyTests
android/app/src/test/java/io/github/adyan5786/phantompad/ui/LayoutEditorViewModelTests.kt | Editor VM, recovery clear/orphan, dedupe & task reuse tests | LayoutEditorViewModelTests | LayoutEditorViewModelTests
android/app/src/test/java/io/github/adyan5786/phantompad/ui/LayoutEditorPropertyTests.kt | JVM tests for props, V13.1/V13.2, TiltSwitch, hitbox parity | LayoutEditorPropertyTests | LayoutEditorPropertyTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/SettingsTab.kt | Settings: haptics, rumble, refresh, OLED/centered auto-dim, Motion | SettingsTab | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/MotionSettingsCard.kt | Motion card: Off/Sticks/Native (DSU/PS4), 3 DSU modes, cal | MotionSettingsCard, MotionUiMode, motionUiModeFor | MotionSettingsCardTests
android/app/src/test/java/io/github/adyan5786/phantompad/ui/MotionSettingsCardTests.kt | MotionSettingsCard (+labels/copy), rotation cache, overrides, cancel-pointer | MotionSettingsCardTests | MotionSettingsCardTests
android/app/src/test/java/io/github/adyan5786/phantompad/ui/PhoneUiStateTests.kt | Unit tests for Connect status/last-connected, primary PC, dev unlock, HUD | PhoneUiStateTests | PhoneUiStateTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/HostPickerDialog.kt | Material3 dialog to choose among multiple paired hosts by name/id | HostPickerDialog | -
android/app/src/test/java/io/github/adyan5786/phantompad/net/NetworkSelectorTests.kt | Subnet match, preference, cellular ignore, LinkKind, API 37+ tests | NetworkSelectorTests | NetworkSelectorTests
android/app/src/test/java/io/github/adyan5786/phantompad/net/UdpPadClientSocketTests.kt | RebindableUdpSocket close/rebind/default EF trafficClass & InputCoalescer tests | UdpPadClientSocketTests | UdpPadClientSocketTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/PairingScreen.kt | BackHandler, auto-discover PC picker, manual IP hint, 6-digit verify | PairingScreen, DiscoveredPairingHost | -
android/app/src/test/java/io/github/adyan5786/phantompad/ui/QuickControlDrawerTests.kt | JVM tests for drawer reset, Back, DSU guard, layout switch, dim/restore | QuickControlDrawerTests | QuickControlDrawerTests
android/app/src/main/java/io/github/adyan5786/phantompad/ui/ControllerIcons.kt | 0-alloc geometric vector icons (+media_*/vol_* 2dp stroke) | ControllerIcons | -
android/app/src/main/java/io/github/adyan5786/phantompad/ui/ControllerCanvasRenderer.kt | 0-alloc #000 renderer (+clipped slider fill, pip inset) | DesignColors, drawControllerWidgets | DesignColorAuditTests
android/app/src/test/java/io/github/adyan5786/phantompad/ui/DesignColorAuditTests.kt | P12.0 audit scanning :app main Kotlin for hard-coded color literals | DesignColorAuditTests | DesignColorAuditTests
android/app/src/main/res/drawable/ic_launcher_*.xml | P12.0 adaptive icon (bg #101112, fg #DC2626 gamepad+arc, mono #FFF) | - | -
android/app/src/main/java/io/github/adyan5786/phantompad/trust/KeyWrapper.kt | AndroidKeyStore AES-GCM key wrapper | KeyWrapper, AndroidKeystoreAesGcmWrapper | -
android/app/src/main/java/io/github/adyan5786/phantompad/trust/KeyStoreBinaryCodec.kt | CRC32 v3 code-pinned & v1/v2-reading codec with record validation | KeyStoreBinaryCodec | AndroidKeyStoreTests
android/app/src/main/java/io/github/adyan5786/phantompad/trust/AndroidKeyStore.kt | Atomic IKeyStore with single .corrupt backup & user warning | AndroidKeyStore | AndroidKeyStoreTests
android/app/src/test/java/io/github/adyan5786/phantompad/trust/AndroidKeyStoreTests.kt | Pinned codes, v1/v2/v3, validation, .corrupt & 1k-fuzz trust tests | AndroidKeyStoreTests | AndroidKeyStoreTests

## Host core (host/src/PhantomPad.Core)
host/Directory.Build.props | Shared .NET 10 build properties, VERSION-derived Version/InformationalVersion/FileVersion, Debug DEV_INSECURE_LINK | - | -
host/PhantomPad.slnx | .NET 10 solution for host projects and tests (Core, Windows, App, Cli, Tests) | - | -
host/src/PhantomPad.Core/PhantomPad.Core.csproj | Platform-neutral core class library (net10.0, Torann 0.3.2, InternalsVisibleTo) | - | SmokeTests
host/src/PhantomPad.Core/PhantomPadDefaults.cs | Measured protocol and host timing defaults (125 Hz cap, 30 Hz heartbeat, grace/watchdog) | PhantomPadDefaults | StateReceiverTests, PadLifecycleTests
host/src/PhantomPad.Core/Pad/PadButtons.cs | Xbox 360 button flags enum (ushort) | PadButtons | PadStateTests
host/src/PhantomPad.Core/Pad/PadState.cs | Immutable pad state, Neutral, Normalize | PadState | PadStateTests
host/src/PhantomPad.Core/Pad/PadResult.cs | Virtual pad result (+generic) and error codes | PadResult, PadResult<T>, PadError | PadStateTests
host/src/PhantomPad.Core/Pad/IVirtualPad.cs | Virtual gamepad interface (+Feedback, SubmitMotion) | IVirtualPad | FakePad
host/src/PhantomPad.Core/Pad/IVirtualPadBackend.cs | Backend seam & feedback | VirtualControllerType, PadFeedback, IVirtualPadBackend | Ds4ReportExBuilderTests
host/src/PhantomPad.Core/Pad/Ds4ReportExBuilder.cs | 0-alloc 63-byte DS4_REPORT_EX builder | Ds4ReportExBuilder | Ds4ReportExBuilderTests
host/src/PhantomPad.Core/Pad/SessionEndReason.cs | Session termination reasons for pad grace policy | SessionEndReason | PadLifecycleTests
host/src/PhantomPad.Core/Pad/PadLifecycleOptions.cs | Configurable grace durations per session end reason | PadLifecycleOptions | PadLifecycleTests
host/src/PhantomPad.Core/Pad/PadLifecycle.cs | Virtual pad session lifecycle, grace timers, and events | PadLifecycle | PadLifecycleTests
host/src/PhantomPad.Core/Pad/StateReceiverOptions.cs | Configurable TapHoldMs and WatchdogMs options | StateReceiverOptions | StateReceiverTests
host/src/PhantomPad.Core/Pad/StateReceiver.cs | 0-alloc STATE receiver (+NoteNonStateCounter, tap latch, watchdog) | StateReceiver | StateReceiverTests, ScenarioRunnerTests
host/src/PhantomPad.Core/Pad/RumbleSender.cs | Pure latest-wins <=30Hz rumble sender with 150ms keepalive and final zero | RumbleSender, RumbleSenderOptions | RumbleSenderTests
host/src/PhantomPad.Core/Time/IClock.cs | Injectable clock and one-shot timer interface | IClock | FakeClock
host/src/PhantomPad.Core/Time/SystemClock.cs | System UTC clock and Threading.Timer scheduler | SystemClock | -
host/src/PhantomPad.Core/Motion/IMotionSink.cs | Core motion sample and session state sink interface | MotionSample, IMotionSink | DsuServerTests
host/src/PhantomPad.Core/Motion/DsuMotionConverter.cs | Phone USB-right landscape to DS4 axis converter (ay,-az,ax; -gy,-gz,gx) | DsuMotionAxes, DsuMotionConverter | DsuMotionAndCodecTests
host/src/PhantomPad.Core/Motion/DsuCodec.cs | Non-throwing Cemuhook DSU v1001 codec and IEEE CRC32 | DsuConstants, DsuRequest, DsuCodec | DsuMotionAndCodecTests
host/src/PhantomPad.Core/Motion/DsuServer.cs | 127.0.0.1-only 0-alloc DSU UDP server with 5s timeout, streaming & motion-valid state | DsuServerOptions, DsuServer | DsuServerTests
host/src/PhantomPad.Core/Protocol/ProtocolConstants.cs | Wire v1 constants (+PC input), enums | ProtocolConstants, MessageType, ConfigFeatures | ProtocolVectorTests
host/src/PhantomPad.Core/Protocol/PcKeyCode.cs | Curated logical PC keyboard key codes & 0-alloc check | PcKeyCode, PcKeyCodeExtensions | ProtocolVectorTests, FrameFuzzAndRoundTripTests
host/src/PhantomPad.Core/Protocol/ProtocolMessages.cs | FrameHeader, ReliablePrefix, v1 payload structs (+Keyboard/Mouse) | FrameHeader, StatePayload, KeyboardPayload, MousePayload | ProtocolVectorTests
host/src/PhantomPad.Core/Protocol/FrameWriter.cs | Span-based non-throwing v1 frame encoders (+Keyboard/Mouse) | FrameWriter | ProtocolVectorTests, FrameFuzzAndRoundTripTests
host/src/PhantomPad.Core/Protocol/FrameReader.cs | Span-based non-throwing v1 header, stream, STATE decoders | FrameReader | ProtocolVectorTests, FrameFuzzAndRoundTripTests
host/src/PhantomPad.Core/Protocol/FrameReader.Payloads.cs | Span-based non-throwing v1 payload decoders (+Keyboard/Mouse) | FrameReader | ProtocolVectorTests, FrameFuzzAndRoundTripTests
host/src/PhantomPad.Core/Protocol/FaultSim.cs | Deterministic seeded loss, duplicate, reorder, delay sim | FaultSim, FaultSimOptions | FaultSimTests, ScenarioRunnerTests
host/src/PhantomPad.Core/PcInput/IPcInputSink.cs | PC keyboard/mouse injection sink interface | IPcInputSink | PcInputTests
host/src/PhantomPad.Core/PcInput/PcInputPolicy.cs | Strict key allowlist blocking dangerous OS combos | PcInputPolicy | PcInputTests
host/src/PhantomPad.Core/PcInput/PcInputRouter.cs | Epoch/enable-gated held keys/mouse, mouse order drop, ReleaseAll | PcInputRouter | PcInputTests
host/src/PhantomPad.Core/Protocol/ControlChannel.cs | Reliable mini-channel (+Keyboard), 50/100/200/400 ms retries, 64-ID window | ControlChannel, ControlChannelOptions | ControlChannelTests
host/src/PhantomPad.Core/Session/HostSessionTypes.cs | HostSession states, events, PadOutput, and transition result types | SessionState, SessionEvent, PadOutput, SessionTransition | HostSessionTests
host/src/PhantomPad.Core/Session/HostSession.cs | Pure host session state machine with link-loss grace timer & PadLifecycle | HostSession | HostSessionTests
host/src/PhantomPad.Core/Session/DevLinkHost.cs | Debug dev-link host with ~20 Hz paced ACK, motion sink, stats | DevLinkHost, DevLinkStats | DevLinkHostTests
host/src/PhantomPad.Core/Session/ISession.cs | Session encryption seam (Encrypt / TryDecrypt) | ISession | SecureSessionTests
host/src/PhantomPad.Core/Session/ReplayWindow.cs | 64-entry anti-replay sliding window over u64 frame counters | ReplayWindow | SecureSessionTests
host/src/PhantomPad.Core/Session/SecureSession.cs | ChaCha20-Poly1305 AEAD transport (counter nonce, header AAD, 64-entry replay) | SecureSession, PeerStaticValidator | SecureSessionTests
host/src/PhantomPad.Core/Session/SecureSession.Handshake.cs | Noise XX pairing and version-negotiated Noise IK reconnect over HS_MSG | SecureSession | SecureSessionTests
host/src/PhantomPad.Core/Session/HandshakeRateLimiter.cs | IClock IP-keyed handshake (10/s global, 3/s IP), discovery, and 1-shot version limiter | HandshakeRateLimiter | SecureLinkHostTests
host/src/PhantomPad.Core/Session/SecureLinkHost.cs | Noise IK host, grace, discovery, PC input gating/CONFIG/ReleaseAll, motion, rumble | SecureLinkHost | SecureLinkHostTests, PcInputTests
host/src/PhantomPad.Core/Session/PairingCodec.cs | Non-throwing pairing op codec over encrypted Layout frames | PairingOp, PairingCodec | PairingTests
host/src/PhantomPad.Core/Session/PairingWindow.cs | 120s pairing window, 3-attempt limit, single active request, RequestReceived | PairingWindow, PairingWindowCloseReason | PairingTests
host/src/PhantomPad.Core/Session/PairingHost.cs | Rate-limited Noise XX pairing responder + armed discovery while open | PairingHost | PairingTests
host/src/PhantomPad.Core/Discovery/DiscoveryResponder.cs | Armed-only rate-limited discovery responder (+CAP_PC_INPUT) with SHA-256 hostId | DiscoveryResponder | DiscoveryResponderTests
host/src/PhantomPad.Core/Stats/HostLoadMonitor.cs | Pure CPU load calculator and cached Environment.CpuUsage monitor | HostLoadCalculator, IHostLoadMonitor, ProcessHostLoadMonitor | LinkStatsCalculatorTests
host/src/PhantomPad.Core/Stats/LinkStatsCalculator.cs | Pure EWMA RTT, RFC 3550 jitter, and sliding loss window calculators | LinkStatsCalculator, RttSmoother, JitterCalculator, LossWindowCalculator | LinkStatsCalculatorTests
host/src/PhantomPad.Core/Stats/RollingStatsCsvLogger.cs | Daily stats CSV formatter, 7-file logger, 0-alloc IntervalGapTracker | IntervalGapTracker, RollingStatsCsvLogger, StatsCsvFormatter, HostStatsSample | RollingStatsCsvLoggerTests
host/src/PhantomPad.Core/Transport/ITransport.cs | Datagram transport interface with endpoint and ifIndex | ITransport | UdpTransportTests
host/src/PhantomPad.Core/Transport/NetworkAdapterInfo.cs | Network adapter type, category, IPv4Mask, and adapter info record | NetworkAdapterType, NetworkCategory, NetworkAdapterInfo | InterfacePolicyTests
host/src/PhantomPad.Core/Transport/InterfacePolicy.cs | Lock-free ifIndex policy & IPv4 interface/subnet signature | InterfacePolicy | InterfacePolicyTests, SupervisedUdpTransportTests
host/src/PhantomPad.Core/Transport/UdpTransport.cs | Single-socket UDP transport with cached EndPoint/SocketAddress hot path and InterfacePolicy | UdpTransport | UdpTransportTests, InterfacePolicyTests
host/src/PhantomPad.Core/Transport/INetworkChangeSource.cs | Injectable network address/availability change event source | INetworkChangeSource, SystemNetworkChangeSource | SupervisedUdpTransportTests
host/src/PhantomPad.Core/Transport/SupervisedUdpTransport.cs | Debounced (500ms), skip-unchanged, close-before-rebind UDP supervisor | SupervisedUdpTransport | SupervisedUdpTransportTests
host/src/PhantomPad.Core/Trust/TrustedStoreModels.cs | Trusted device, identity, warning models | TrustedDeviceRecord, HostIdentityKeyPair | -
host/src/PhantomPad.Core/Trust/ITrustedStore.cs | Host trusted device and identity store interface | ITrustedStore | WindowsTrustedStoreTests
host/tests/PhantomPad.Core.Tests/PhantomPad.Core.Tests.csproj | Core xUnit test project (references Core, StatsSummary, StabilityLab) | - | -
host/tests/PhantomPad.Core.Tests/SmokeTests.cs | Trivial xUnit smoke test | SmokeTests | SmokeTests.TrueIsTrue
host/tests/PhantomPad.Core.Tests/PcInput/PcInputTests.cs | Allowlist, held-mod block, SecureLinkHost 0x03/0x04/CONFIG/ReleaseAll, Discovery | PcInputTests
host/tests/PhantomPad.Core.Tests/Pad/FakePad.cs | In-memory IVirtualPad double (+Feedback, motion) | FakePad | PadStateTests
host/tests/PhantomPad.Core.Tests/Pad/Ds4ReportExBuilderTests.cs | DS4 report, 4-pose, 0-alloc tests | Ds4ReportExBuilderTests
host/tests/PhantomPad.Core.Tests/Pad/PadStateTests.cs | Unit tests for PadState, Normalize, FakePad | PadStateTests | PadStateTests
host/tests/PhantomPad.Core.Tests/Pad/PadLifecycleTests.cs | Table-driven unit tests for PadLifecycle | PadLifecycleTests | PadLifecycleTests
host/tests/PhantomPad.Core.Tests/Pad/StateReceiverTests.cs | Unit and 0-alloc tests for StateReceiver | StateReceiverTests | StateReceiverTests
host/tests/PhantomPad.Core.Tests/Pad/RumbleSenderTests.cs | Mapping, 30Hz rate-limit, keepalive, final zero, and SecureLinkHost rumble tests | RumbleSenderTests | RumbleSenderTests
host/tests/PhantomPad.Core.Tests/Motion/FakeDsuClient.cs | Loopback UDP Cemuhook DSU v1001 test client | FakeDsuClient | DsuMotionAndCodecTests, DsuServerTests
host/tests/PhantomPad.Core.Tests/Motion/DsuMotionAndCodecTests.cs | DSU CRC32, 4-pose axis conversion, codec, structured fuzz tests | DsuMotionAndCodecTests | DsuMotionAndCodecTests
host/tests/PhantomPad.Core.Tests/Motion/DsuServerTests.cs | DSU loopback, SecureLinkHost integration, 0-alloc tests | DsuServerTests | DsuServerTests
host/tests/PhantomPad.Core.Tests/Time/FakeClock.cs | Deterministic IClock test double with Advance | FakeClock | PadLifecycleTests
host/tests/PhantomPad.Core.Tests/Protocol/RepoPathHelper.cs | Locates repo root, vectors, and scenarios directories | RepoPathHelper | ProtocolVectorTests, ScenarioRunnerTests
host/tests/PhantomPad.Core.Tests/Protocol/FaultSimTests.cs | Unit tests for deterministic FaultSim | FaultSimTests | FaultSimTests
host/tests/PhantomPad.Core.Tests/Protocol/ScenarioRunner.cs | JSON scenario runner driving FakeClock and StateReceiver | ScenarioRunner | ScenarioRunnerTests
host/tests/PhantomPad.Core.Tests/Protocol/ScenarioRunnerTests.cs | Runs all protocol/scenarios/*.json tests | ScenarioRunnerTests | ScenarioRunnerTests
host/tests/PhantomPad.Core.Tests/Protocol/ProtocolVectorTests.cs | Golden vector (+pc-input), truncation, malformed tests | ProtocolVectorTests | ProtocolVectorTests
host/tests/PhantomPad.Core.Tests/Protocol/FrameFuzzAndRoundTripTests.cs | Round-trip, fuzz, 0-alloc STATE/KEYBOARD/MOUSE tests | FrameFuzzAndRoundTripTests | FrameFuzzAndRoundTripTests
host/tests/PhantomPad.Core.Tests/Protocol/ControlChannelTests.cs | FaultSim and unit tests for ControlChannel retries, dedup, reorder, wrap | ControlChannelTests | ControlChannelTests
host/tests/PhantomPad.Core.Tests/Session/HostSessionTests.cs | Table-driven state x event matrix and link-lost/resume HostSession tests | HostSessionTests | HostSessionTests
host/tests/PhantomPad.Core.Tests/Session/DevLinkHostTests.cs | Debug dev-link loopback, lifecycle, 20 Hz ACK, 0-alloc tests | DevLinkHostTests | DevLinkHostTests
host/tests/PhantomPad.Core.Tests/Session/SecureSessionTests.cs | XX/IK handshake, version nego, vector interop, tamper/replay/exhaustion tests | SecureSessionTests | SecureSessionTests
host/tests/PhantomPad.Core.Tests/Session/SecureSessionFuzzTests.cs | Seeded time/alloc-bounded fuzz tests for handshake parsing and TryDecrypt | SecureSessionFuzzTests | SecureSessionFuzzTests
host/tests/PhantomPad.Core.Tests/Session/SecureLinkHostTests.cs | IK reconnect, revoked/unknown silent drop, rate limit, version mismatch, 0-alloc | SecureLinkHostTests | SecureLinkHostTests
host/tests/PhantomPad.Core.Tests/Session/SessionLifecycleIntegrationTests.cs | FakePhone + FaultSim grace/watchdog tests | SessionLifecycleIntegrationTests | -
host/tests/PhantomPad.Core.Tests/Session/PairingTests.cs | PairingWindow/Host tests: accept, decline, 120s, 3-attempt, MITM, concurrent | PairingTests | PairingTests
host/tests/PhantomPad.Core.Tests/Discovery/DiscoveryResponderTests.cs | Armed, short-drop, no-amp, rate-limit, and host wiring discovery tests | DiscoveryResponderTests | DiscoveryResponderTests
host/tests/PhantomPad.Core.Tests/Stats/LinkStatsCalculatorTests.cs | Unit tests for RTT, jitter, loss window, and host load calculators | LinkStatsCalculatorTests | LinkStatsCalculatorTests
host/tests/PhantomPad.Core.Tests/Stats/RollingStatsCsvLoggerTests.cs | Unit tests for CSV formatting, daily rollover, and 7-file retention | RollingStatsCsvLoggerTests | RollingStatsCsvLoggerTests
host/tests/PhantomPad.Core.Tests/Transport/UdpTransportTests.cs | 127.0.0.1 loopback, ifIndex, oversize, Send SocketException, steady-state 0-alloc tests | UdpTransportTests | UdpTransportTests
host/tests/PhantomPad.Core.Tests/Transport/InterfacePolicyTests.cs | InterfacePolicy, USB tether subnet, and UdpTransport mid-session drop tests | InterfacePolicyTests | InterfacePolicyTests
host/tests/PhantomPad.Core.Tests/Transport/SupervisedUdpTransportTests.cs | Debounce, skip-rebind, close-before-rebind, backoff, dispose tests | SupervisedUdpTransportTests | SupervisedUdpTransportTests

## Host windows (host/src/PhantomPad.Windows)
host/src/PhantomPad.Windows/PhantomPad.Windows.csproj | Windows library (net10.0-windows, references Core & Nefarius.ViGEm.Client) | - | -
host/src/PhantomPad.Windows/Pad/ViGemPad.cs | ViGEmBus Xbox 360 virtual pad & driver availability check | ViGemPad | ViGemPadDeviceTests, tools/PadSmoke
host/src/PhantomPad.Windows/Pad/ViGemDs4Pad.cs | ViGEmBus DS4 pad over 0-alloc SubmitRawReport + AwaitRawOutputReport/TryParseDs4OutputReport | ViGemDs4Pad | ViGemDs4PadTests, ViGemDs4PadDeviceTests
host/src/PhantomPad.Windows/Pad/ViGemPadBackend.cs | ViGEmBus IVirtualPadBackend returning Xbox360 or DualShock4 pads | ViGemPadBackend | ViGemDs4PadDeviceTests
host/src/PhantomPad.Windows/Network/NetworkListManagerInterop.cs | COM interop for Windows Network List Manager adapter categories | NetworkListManagerInterop | -
host/src/PhantomPad.Windows/Network/WifiNativeProbe.cs | powrprof/registry Wi-Fi power-save and wlanapi 2.4 GHz probes | WifiNativeProbe | -
host/src/PhantomPad.Windows/Network/NetworkInfo.cs | Adapter listing (+IPv4Mask), virtual filter, NetworkCheck, watcher | NetworkInfo, NetworkCheckResult, NetworkAdapterWatcher | NetworkInfoTests
host/src/PhantomPad.Windows/Network/NetworkRemediation.cs | Elevated CLI tasks, non-UNC/ProcessPath-checked netsh firewall & Set-NetConnectionProfile | ElevatedTask, NetworkRemediation, ElevatedTaskRunner | NetworkRemediationTests
host/src/PhantomPad.Windows/Trust/DpapiDataProtector.cs | CurrentUser Windows DPAPI CryptProtectData protector | IDataProtector, DpapiDataProtector | -
host/src/PhantomPad.Windows/Trust/TrustedStoreCodec.cs | Non-throwing JSON codec for trusted devices and host identity | TrustedStoreCodec | WindowsTrustedStoreTests
host/src/PhantomPad.Windows/Trust/WindowsTrustedStore.cs | Atomic DPAPI ITrustedStore with corrupt recovery | WindowsTrustedStore | WindowsTrustedStoreTests
host/tests/PhantomPad.Windows.Tests/Trust/WindowsTrustedStoreTests.cs | WindowsTrustedStore unit tests | WindowsTrustedStoreTests | WindowsTrustedStoreTests
host/src/PhantomPad.Windows/PcInput/WindowsPcInputSink.cs | Unelevated Win32 SendInput keyboard/mouse sink + ReleaseAll | WindowsPcInputSink | WindowsPcInputSinkTests
host/src/PhantomPad.Windows/Settings/HostSettings.cs | Non-throwing atomic settings.json store (+PcInput, GlobalHotkeysEnabled) | HostSettings, HostSettingsStore | HostSettingsStoreTests
host/src/PhantomPad.Windows/Logging/RollingFileLogger.cs | Daily rolling %LOCALAPPDATA%/PhantomPad/logs logger (7 files, start/stop markers) | RollingFileLogger | DiagnosticsAndLoggingTests
host/src/PhantomPad.Windows/Diagnostics/DiagnosticsBundleBuilder.cs | Zips recent logs, stats CSVs, versions, NetworkCheck, driver status (no secrets) | DiagnosticsBundleBuilder, DiagnosticsBundleOptions, DiagnosticsBundleResult | DiagnosticsAndLoggingTests
host/tests/PhantomPad.Windows.Tests/Diagnostics/DiagnosticsAndLoggingTests.cs | Tests for RollingFileLogger retention, start/stop markers, diagnostics zip | DiagnosticsAndLoggingTests | DiagnosticsAndLoggingTests
host/src/PhantomPad.Windows/Settings/StartupRegistration.cs | Per-user HKCU Run registry startup registration (no admin) | IStartupRegistration, WindowsStartupRegistration | -
host/src/PhantomPad.Windows/Runtime/HostRuntimeTelemetry.cs | Seqlock LiveTelemetrySnapshot, ManagedVirtualPad, swappable CompositeMotionSink | LiveTelemetrySnapshot | HostRuntimeTests
host/src/PhantomPad.Windows/Runtime/HostRuntime.cs | Shared listen/pair runtime (+ConnectedDeviceId, DSU, PcInput) | HostRuntime, HostRuntimeOptions | HostRuntimeTests
host/tests/PhantomPad.Windows.Tests/PcInput/WindowsPcInputSinkTests.cs | SendInput VK, mouse button diff, ReleaseAll, disallowed key tests | WindowsPcInputSinkTests | WindowsPcInputSinkTests
host/tests/PhantomPad.Windows.Tests/Settings/HostSettingsStoreTests.cs | Tests for HostSettingsStore defaults (+PcInput, GlobalHotkeys), round-trip | HostSettingsStoreTests | HostSettingsStoreTests
host/tests/PhantomPad.Windows.Tests/Runtime/HostRuntimeTests.cs | HostRuntime listen, 0-timer idle, dedup connect, pairing tests | HostRuntimeTests | HostRuntimeTests
host/tests/PhantomPad.Windows.Tests/Tray/TrayShellTests.cs | SingleInstanceGuard, TrayIconFactory, ICO, quick-switch, hotkeys, TrayContext | TrayShellTests | TrayShellTests
host/tests/PhantomPad.Windows.Tests/Tray/GlobalHotkeyManagerTests.cs | Fake-backend tests for hotkey register, unregister, conflicts, dispose | GlobalHotkeyManagerTests | GlobalHotkeyManagerTests
host/tests/PhantomPad.Windows.Tests/Tray/DesignColorAuditTests.cs | P12.0 audit scanning PhantomPad.App for hard-coded color literals | DesignColorAuditTests | DesignColorAuditTests
host/tests/PhantomPad.Windows.Tests/PhantomPad.Windows.Tests.csproj | Windows xUnit test project referencing Core, Windows, App, Cli, FakePhone, FaultProxy | - | -
host/tests/PhantomPad.Windows.Tests/Network/NetworkInfoTests.cs | Unit tests for adapter/virtual classification, tether, no-Wi-Fi N/A, warnings | NetworkInfoTests | NetworkInfoTests
host/tests/PhantomPad.Windows.Tests/Network/NetworkRemediationTests.cs | Unit tests for whitelisted tasks, runas elevation, netsh rule, and NetworkCheck UI | NetworkRemediationTests | NetworkRemediationTests
host/tests/PhantomPad.Windows.Tests/ProgramArgsTests.cs | Host CLI --listen/--network-check/--allow-public and --dev-link tests | ProgramArgsTests | ProgramArgsTests
host/tests/PhantomPad.Windows.Tests/Pad/XInputNative.cs | xinput1_4.dll XInputGetState P/Invoke and state mapping | XInputNative, XInputState | ViGemPadDeviceTests
host/tests/PhantomPad.Windows.Tests/Pad/DeviceFactAttribute.cs | xUnit fact that skips cleanly when ViGEmBus is missing | DeviceFactAttribute, DeviceTestCase | ViGemPadDeviceTests
host/tests/PhantomPad.Windows.Tests/Pad/ViGemPadDeviceTests.cs | ViGemPad XInput readback, unplug, and latency device tests | ViGemPadDeviceTests | ViGemPadDeviceTests
host/tests/PhantomPad.Windows.Tests/Pad/ViGemDs4PadTests.cs | Unit tests for TryParseDs4OutputReport flag preservation and validation | ViGemDs4PadTests | ViGemDs4PadTests
host/tests/PhantomPad.Windows.Tests/Pad/ViGemDs4PadDeviceTests.cs | ViGemDs4Pad plug, submit/motion, and unplug device test | ViGemDs4PadDeviceTests | ViGemDs4PadDeviceTests
host/tests/PhantomPad.Windows.Tests/Pad/FakePhoneFaultProxyDeviceTests.cs | FakePhone/FaultProxy->ViGemPad XInput test | FakePhoneFaultProxyDeviceTests | -

## Host app & cli (host/src/PhantomPad.App, host/src/PhantomPad.Cli)
host/src/PhantomPad.App/PhantomPad.App.csproj | WPF + WinForms (tray only) host app + embedded ico/fonts (net10.0-windows) | - | -
host/src/PhantomPad.App/Assets/phantompad.ico | P12.0 multi-size app icon (16/20/24/32/48/64/256 px, #101112/#DC2626) | - | TrayShellTests
host/src/PhantomPad.App/Program.cs | Single-instance WPF entry (explicit shutdown, PHANTOMPAD_HIDDEN_START=1), dark mode, shared RollingFileLogger, elevated CLI | Program | TrayShellTests
host/src/PhantomPad.App/DesignTokens.cs | DESIGN.md graphite/red tokens, 8px spacing, 6px radius, WPF brush & helpers | DesignTokens | TrayShellTests, DesignColorAuditTests
host/src/PhantomPad.App/SingleInstanceGuard.cs | Named mutex + focus event single-instance guard | SingleInstanceGuard | TrayShellTests
host/src/PhantomPad.App/TrayIconFactory.cs | Original gamepad+arc state icons (Idle, Listening, Connected, Error) at 16/20/24/32 px | TrayIconFactory | TrayShellTests
host/src/PhantomPad.App/GlobalHotkeyManager.cs | Optional Win32 global hotkeys via NativeWindow + IGlobalHotkeyBackend | GlobalHotkeyManager, IGlobalHotkeyBackend | GlobalHotkeyManagerTests
host/src/PhantomPad.App/TrayApplicationContext.cs | Tray context (&& escape, DeviceId link), quick-switch, hotkeys | TrayApplicationContext | TrayShellTests
host/src/PhantomPad.App/Resources/Strings.resx | Single resource file for tray notifications and driver download URL | - | -
host/src/PhantomPad.App/Resources/AppStrings.cs | Strongly-typed ResourceManager wrapper over Strings.resx | AppStrings | -
host/src/PhantomPad.App/Themes/Colors.xaml | WPF DESIGN.md colour tokens as Color and SolidColorBrush | - | -
host/src/PhantomPad.App/Themes/Spacing.xaml | WPF 8 px spacing, 6 px radius, outline, rail width tokens | - | -
host/src/PhantomPad.App/Themes/Type.xaml | WPF Geist/Geist Mono families, 9/10/12/16 pt sizes, text styles | - | -
host/src/PhantomPad.App/Themes/Controls.xaml | WPF styles: Primary/SecondaryButton, Tag, NavItem, ListRow, Toggle, TextInput, OptionRadio | - | -
host/src/PhantomPad.App/Fonts/*.ttf | Geist and Geist Mono Regular, embedded WPF Resource (OFL, see THIRD_PARTY_NOTICES.md) | - | -
host/src/PhantomPad.App/MainWindow.xaml.cs | WPF single window: DWM title bar, left rail, status footer, page host, visualizer gate | MainWindow | TrayShellTests
host/src/PhantomPad.App/Pages/ConnectPage.xaml(.cs) | Connect page: driver banner, guide, status (+DSU), pairing, adapters | ConnectPage | ViewModelTests
host/src/PhantomPad.App/Pages/PhonesPage.xaml(.cs) | Phones page: trusted list, last seen, link, inline Rename and Remove confirmation | PhonesPage | ViewModelTests
host/src/PhantomPad.App/Pages/NetworkPage.xaml(.cs) | Network page: adapters (+2.4 GHz note), Other adapters, firewall card, conditional Wi-Fi power, Allow public | NetworkPage | ViewModelTests
host/src/PhantomPad.App/Pages/SettingsPage.xaml(.cs) | Settings: PcInput+UIPI, hotkeys, VC+DSU, Visualizer | SettingsPage, WpfVisualizerTimer | SettingsViewModelTests
host/src/PhantomPad.App/Pages/AboutPage.xaml(.cs) | About page: version, protocol version, GPL-3.0-or-later licence, project link, third-party notices | AboutPage | -
host/src/PhantomPad.App/TrayApplicationContext.MainWindow.cs | Open/close MainWindow, tray left-click, Pair->Connect, reset PairVM, visualizer dispose | TrayApplicationContext | TrayShellTests
THIRD_PARTY_NOTICES.md | OFL 1.1, ViGEmBus BSD-3, Torann/BouncyCastle/ViGEm.Client MIT, kotlinx/test notices | - | -
README.md | Release README: hero, badges, screenshots, install, pairing, setup, DS4/DSU motion, PC input, FAQ | - | -
SECURITY.md | Supported versions, private advisory reporting, security architecture overview | - | -
CONTRIBUTING.md | Repo layout, prerequisites, build/test commands, AGENTS conventions, PR checklist | - | -
CHANGELOG.md | Keep a Changelog entries matching release.yml parser | - | -
.github/ISSUE_TEMPLATE/bug_report.yml | Bug report form (device/OS/app versions, transport, repro, diagnostics zip) | - | -
.github/ISSUE_TEMPLATE/feature_request.yml | Feature request form | - | -
.github/ISSUE_TEMPLATE/config.yml | Disables blank issues; directs security reports to private advisories | - | -
host/src/PhantomPad.App/ViewModels/StatusViewModel.cs | Pure VM for status tone, device, transport, 5s median delay, loss, pad state, DSU (+motion-valid) | StatusTone, StatusViewModel | ViewModelTests
host/src/PhantomPad.App/ViewModels/PairViewModel.cs | Pure view-model for 120s pairing window, PairFlowState, countdown, 6-digit request, and Reset | PairViewModel, PairFlowState | ViewModelTests
host/src/PhantomPad.App/ViewModels/ConnectViewModel.cs | Connect page VM: status/tone (5s median delay, 4 DSU states), pairing, adapters, driver, guide | ConnectViewModel, NetworkAdapterRow | ViewModelTests
host/src/PhantomPad.App/ViewModels/DevicesViewModel.cs | Trusted device VM (DeviceId-strict link), Rename, Remove | DevicesViewModel | ViewModelTests
host/src/PhantomPad.App/ViewModels/SettingsViewModel.cs | Pure VM for Settings validation, DSU, PcInput, GlobalHotkeys, ControllerType | SettingsViewModel | SettingsViewModelTests
host/src/PhantomPad.App/ViewModels/LiveInputVisualizerViewModel.cs | Pure VM for sticks/triggers/buttons (+Guide)/tilt/DS4/rumble | LiveInputVisualizerViewModel, IVisualizerTimer | ViewModelTests
host/src/PhantomPad.App/ViewModels/DebugCountersViewModel.cs | Pure debug counters VM computing working set, delta CPU %, allocs/s, GC counts | DebugCountersViewModel, DebugCountersSnapshot | ViewModelTests
host/src/PhantomPad.App/ViewModels/NetworkCheckViewModel.cs | NetworkCheck VM: adapters (+2.4 GHz note), conditional Wi-Fi power advice, firewall check | NetworkCheckViewModel | ViewModelTests
host/tests/PhantomPad.Windows.Tests/Tray/ViewModelTests.cs | Unit tests for Status, Connect, Pair, Devices, NetworkCheck, Debug, LiveInputVisualizer | ViewModelTests | ViewModelTests
host/tests/PhantomPad.Windows.Tests/Tray/SettingsViewModelTests.cs | Tests for SettingsViewModel bounds, ControllerType, DS4, GlobalHotkeys | SettingsViewModelTests | SettingsViewModelTests
host/src/PhantomPad.Cli/PhantomPad.Cli.csproj | Console host CLI (net10.0-windows, workstation non-concurrent GC, TieredCompilation=false) | - | ProgramArgsTests
host/src/PhantomPad.Cli/Program.cs | CLI entry point delegating --listen/--pair to HostRuntime | Program | ProgramArgsTests

## Tools, protocol, scripts
docs/PROTOCOL.md | Normative PhantomPad v1 wire protocol specification | - | -
docs/LAYOUT_FORMAT.md | Normative PhantomPad v1 JSON controller layout format specification | - | -
docs/DSU.md | Native motion guide (DS4 gyro + Steam Input + DSU), v1001 spec, axis/pose tables | - | -
docs/THREAT_MODEL.md | Assets (+opt-in PC input), allowlist, ReleaseAll, UIPI, section 5 test map | - | -
protocol/vectors/input.json | Golden hex vector for STATE input frame | - | -
protocol/vectors/link.json | Golden hex vectors for ACK, PING, PONG, BYE, ERROR | - | -
protocol/vectors/handshake.json | Golden hex vectors for dev-link HELLO, HELLO_ACK, and HS_MSG | - | -
protocol/vectors/noise-handshake.json | Deterministic fixed-ephemeral Noise XX/IK HS_MSG and AEAD transport vectors | - | -
protocol/vectors/discovery.json | Golden hex vectors for DISCOVER_REQ, DISCOVER_RESP | - | -
protocol/vectors/control.json | Golden hex vectors for CONFIG, LAYOUT, RUMBLE | - | -
protocol/vectors/pc-input.json | Golden hex vectors for KEYBOARD (0x03) and MOUSE (0x04) + malformed cases | - | ProtocolVectorTests
protocol/vectors/malformed.json | Malformed, oversize, unknown-type, wrong-version test vectors | - | -
protocol/scenarios/*.json | 7 deterministic StateReceiver fault and timing scenarios | - | ScenarioRunnerTests
VERSION | Single source of truth for app version read by Android Gradle and host MSBuild | - | -
.github/workflows/ci.yml | GitHub Actions CI for host (.NET 10 Release build + tests) and android (JDK 17 / Gradle) | - | -
.github/workflows/release.yml | Tag-only (v*) release workflow: SHA-pinned actions, Inno 6.7.1, step-scoped signing secrets | - | -
scripts/dev.ps1 | PowerShell dev helpers: Install-Debug, Open-App, Show-Log, Pull-Stats, Run-Host, Pair-Host, Network-Check | - | -
scripts/build-android-release.ps1 | Clears stale APKs, :core:test, R8 release APK, apksigner verify, SHA-256 report | - | -
scripts/publish-windows.ps1 | Self-contained win-x64 publish, ViGEmBus SHA-256 fetch/verify, Inno Setup 6 build | - | -
installer/phantompad.iss | Inno Setup 6 script: app, HKCU Run, UDP 45821 firewall, conditional ViGEmBus 1.22.0 | - | -
installer/README.md | Installer build instructions, AppId, ViGEmBus SHA-256, and install/uninstall summary | - | -
tools/PadSmoke/PadSmoke.csproj | Standalone Xbox 360 virtual pad smoke tool (not in CI) | - | -
tools/PadSmoke/Program.cs | Plugs ViGemPad, holds A 2s, sweeps left stick 3s, unplugs | - | -
tools/FakePhone/FakePhone.csproj | Console scripted phone STATE sender referencing Core (DEV_INSECURE_LINK in Debug) | - | FakePhoneFaultProxyDeviceTests
tools/FakePhone/FakePhoneRunner.cs | Scripted STATE runner (hold-a, sweep, mash, idle; dev-link in Debug) | FakePhoneRunner, FakePhoneScenario | FakePhoneFaultProxyDeviceTests
tools/FakePhone/Program.cs | CLI entry point for FakePhone scripted UDP sender | - | -
tools/FakePhone/SecureFakePhoneClient.cs | Noise IK UDP FakePhone client with auto-reconnect and endpoint switch | SecureFakePhoneClient | StabilityLab
tools/FaultProxy/FaultProxy.csproj | Console UDP fault proxy referencing Core | - | FakePhoneFaultProxyDeviceTests
tools/FaultProxy/UdpFaultProxy.cs | Seeded UDP loss/delay/jitter/reorder/dup/blackout proxy | UdpFaultProxy, FaultProxyOptions | FakePhoneFaultProxyDeviceTests
tools/FaultProxy/Program.cs | CLI entry point for UdpFaultProxy | - | -
tools/StabilityLab/StabilityLab.csproj | Scripted stability matrix & soak runner referencing Core, FakePhone, FaultProxy, StatsSummary | - | StabilityLabTests
tools/StabilityLab/LabModels.cs | Pure matrix specs, assertions, soak counters, PERF.md table formatter, CLI parser | LabMatrix, LabAssertions, PerfTableFormatter | StabilityLabTests
tools/StabilityLab/LabSupport.cs | 0-alloc LabVirtualPad and LabTrustedStore for scripted stability runs | LabVirtualPad, LabTrustedStore | -
tools/StabilityLab/StabilityLabRunner.cs | Runs 13-scenario fault matrix and 30-minute soak against SecureLinkHost | StabilityLabRunner | -
tools/StabilityLab/Program.cs | CLI entry point for StabilityLab (--quick, --soak, --soak-seconds, --out) | - | -
tools/StatsSummary/StatsSummary.csproj | Console stats CSV summary tool (net10.0) | - | StatsSummaryTests
tools/StatsSummary/StatsAnalyzer.cs | Pure CSV parser (host/phone), trim, per-min FPS, traffic_class, RTT, loss, gap p99 | StatsAnalyzer, OverallSummary, MinuteSummary | StatsSummaryTests
tools/StatsSummary/Program.cs | CLI entry point printing overall, FPS, traffic_class, host load, per-minute stats | - | StatsSummaryTests
host/tests/PhantomPad.Core.Tests/Stats/StatsSummaryTests.cs | Unit and console-run tests for StatsSummary | StatsSummaryTests | StatsSummaryTests
host/tests/PhantomPad.Core.Tests/Stats/StabilityLabTests.cs | Unit tests for LabMatrix, LabAssertions, PerfTableFormatter, LabCliParser | StabilityLabTests | StabilityLabTests
docs/screenshots/README.md | Screenshot list (6 Android, 4 PC) and capture tips | - | -
docs/PERF.md | Real-device perf runs, clean P5.6/P5.7 soaks, TEST-5B, Run B (EF 0xB8), StabilityLab, idle/active host cost | - | -
docs/RELEASING.md | Release keystore, backup warning, GitHub Actions secrets, VERSION bump, build scripts | - | -
docs/TESTING.md | Test environment baseline, Bluetooth/USB tether notes, release QA records, clean VM verification | - | -
docs/DECISIONS.md | Architectural decisions D-001 through D-057 including D-008 crypto, D-036 DSCP EF, D-037 dark mode | - | -
docs/spikes/bluetooth.md | P6.1 Bluetooth RFCOMM spike report, measurements, and library comparison | - | -
docs/spikes/bluetooth/host/BtSpikeHost.csproj | Throwaway .NET 10 BT spike host project (32feet + Winsock AF_BTH) | - | -
docs/spikes/bluetooth/host/Program.cs | Spike CLI framing 40-byte 125 Hz echo/paced BT RFCOMM server | Program | -
docs/spikes/bluetooth/host/ThirtyTwoFeetRfcommServer.cs | Throwaway 32feet BluetoothListener server for P6.1 comparison | ThirtyTwoFeetRfcommServer | -
docs/spikes/bluetooth/host/WinsockRfcommServer.cs | Throwaway raw Winsock AF_BTH P/Invoke RFCOMM server with WSASetService | WinsockRfcommServer | -
docs/spikes/bluetooth/android/app/src/main/java/io/github/adyan5786/phantompad/btspike/MainActivity.kt | Throwaway Android RFCOMM spike client (125 Hz, reconnect, probe, Wi-Fi load) | MainActivity | -
docs/spikes/crypto-lib.md | P4.1 Noise library spike report, candidate comparison matrix, and minSdk analysis | - | -
docs/spikes/crypto/dotnet/CryptoSpike.csproj | Throwaway .NET 10 crypto spike (Torann 0.3.2, Noise.NET, NSec) | - | -
docs/spikes/crypto/dotnet/Program.cs | Noise XX/IK vector, out-of-order nonce, and --interop responder spike | Program | -
docs/spikes/crypto/kotlin/build.gradle.kts | Throwaway JVM 17 crypto spike (Torann, emeraldpay, lazysodium) + :trancee | - | CryptoSpikeTests, TranceeSpikeTests
docs/spikes/crypto/kotlin/src/test/kotlin/CryptoSpikeTests.kt | Vector, out-of-order nonce, and Kotlin<->C# Torann interop spike tests | CryptoSpikeTests | CryptoSpikeTests
docs/spikes/crypto/kotlin/trancee/src/test/kotlin/TranceeSpikeTests.kt | JVM 21 ch.trancee:noise-protocol vector and out-of-order nonce spike tests | TranceeSpikeTests | TranceeSpikeTests

