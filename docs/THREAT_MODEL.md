# PhantomPad Threat Model

Status: Phase 4 security specification and test traceability for PhantomPad v1 (`Noise_XX_25519_ChaChaPoly_SHA256`, `Noise_IK_25519_ChaChaPoly_SHA256`, ChaCha20-Poly1305 transport, DPAPI / Android Keystore).

## 1. Assets

1. **Xbox 360 virtual input stream (PC host)**: Ability to plug a ViGEmBus pad and inject `PadState` (`buttons`, sticks, triggers) into active Windows games/desktop.
2. **Long-term identity keypairs (`X25519` static keys)**:
   - Host `HostIdentityKeyPair` protected at rest by Windows DPAPI (`CurrentUser`, `WindowsTrustedStore` / `DpapiDataProtector`).
   - Phone `IdentityKeyPair` wrapped at rest by Android Keystore AES-GCM (`AndroidKeyStore` / `KeyWrapper`).
3. **Trust databases**: Host `TrustedDeviceRecord` list (`DeviceId`, `PublicKey`, `Revoked`) and phone `PairedHostRecord` list (`hostId`, `publicKey`, `revoked`, `lastAddress`).
4. **Active session keys & counters**: Ephemeral Noise `Split()` send/receive `CipherState` keys, `sessionId`, and monotonic 64-bit frame counters/nonces.
5. **Host availability & bounded resources**: Single UDP socket (`45821`), bounded memory/CPU on hot paths (512-byte max frame, 0-alloc `STATE` and encrypted receive paths).

## 2. Attackers & Threat Scenarios

1. **Same-network stranger**: Any host on the shared Wi-Fi LAN or subnet able to send UDP datagrams to port `45821` or sniff unencrypted broadcast/discovery traffic.
2. **Malicious hotspot client**: Another client joined to the phone's Wi-Fi hotspot (same `/24` local subnet) able to send arbitrary UDP packets, flood handshakes, or attempt active MITM during pairing.
3. **Replay / reorder attacker**: On-path or off-path attacker capturing valid `HS_MSG` or encrypted `STATE`/`ACK`/`BYE`/`LAYOUT` frames and re-sending them later or out of order.
4. **Spoofed discovery**: Rogue responder sending forged `DISCOVER_RESP` frames or an attacker probing `DISCOVER_REQ` to map hosts or amplify traffic.
5. **Rogue pairing request**: Unsolicited `HS_MSG(XX)` sent while pairing is closed, concurrently while a legitimate user is pairing, or from an active MITM terminating two separate `XX` sessions.

## 3. What We Defend

- **Unauthorized input injection**: Only peers holding a trusted static X25519 private key in `ITrustedStore` / `IKeyStore` (non-revoked) can complete `Noise_IK` reconnect; plaintext and unauthenticated frames are silently dropped.
- **Session tampering & forgery**: Every post-handshake frame uses ChaCha20-Poly1305 with the 17-byte plaintext header bound as AAD; any header, flag, counter, ciphertext, or tag modification fails AEAD verification (`AuthFailed`) without advancing the replay window.
- **Packet replay & counter wrap**: Strictly increasing 64-bit per-direction counters (`0` and `2^64 - 1` rejected) with a 64-entry sliding anti-replay window that only marks counters after AEAD authentication succeeds.
- **Pairing MITM & rogue pairing floods**:
  - `Noise_XX` derives a 6-digit visual comparison code from the 32-byte `handshakeHash` (`u32_le(h[0..3]) % 1_000_000`) verified out-of-band by the user on both screens before either side persists keys.
  - Pairing only succeeds when explicitly opened by the host user (`120 s` expiry, `3`-attempt failure lockout, single active request with `Busy` rejection for concurrent callers).
- **Discovery spoofing & amplification**:
  - `DISCOVER_RESP` echoes a per-probe random `probeTag`, and `DISCOVER_RESP` alone never establishes trust or triggers auto-connect — `Noise_IK` still authenticates the host's pinned `publicKey` (`TrustedStore` / `IKeyStore`).
  - Host discovery replies are rate-limited (`1/s` per source, `10/s` global); version-mismatch `ERROR` replies are fixed 29-byte one-shot per source (`1/s` bounded cache); handshake attempts are limited (`3/s` per source, `10/s` global) before Noise crypto runs.
- **Parser crashes, hangs, and memory exhaustion**: Strict 512-byte max UDP/stream frame ceiling enforced before allocation; non-throwing `TryRead*` parsers and `SecureSession.TryDecrypt` reject truncated, oversized, malformed, and random/mutated inputs in bounded time and bounded memory.
- **Plaintext dev-link in production**: `Release` builds exclude `DevLinkHost`, refuse `--dev-link`, and reject `HELLO` (`0x40`) / `HELLO_ACK` (`0x41`) as `UnknownType`.
- **Key theft at rest (local disk)**: Private keys are sealed with Windows DPAPI (`CurrentUser`) on PC and Android Keystore AES-GCM on phone, with atomic writes and corruption recovery; keys, pairing codes, and full packets are never logged.

## 4. What We Do Not Defend

- **Compromised endpoint OS / root / admin malware**: Local malware running under the same Windows user (DPAPI scope) or root on Android can read process memory or unwrap stored keys.
- **User approving a mismatched 6-digit pairing code**: If a user ignores a code mismatch during `Noise_XX` and confirms both devices anyway, an active MITM succeeds.
- **Volumetric L2/L3 DoS**: Floods saturating the Wi-Fi channel or OS UDP receive queue before packets reach `UdpTransport` cannot be mitigated in user space.
- **Traffic analysis / timing side channels**: Packet sizes (e.g. fixed-rate `STATE` frames) and timing are visible on the wireless medium.
- **Online anti-cheat compatibility**: Documented out-of-scope (D-013); PhantomPad makes no attempt to bypass kernel anti-cheat systems.
- **Unauthenticated Bluetooth RFCOMM socket connect**: Underlying `createInsecureRfcommSocketToServiceRecord` permits unbonded RFCOMM socket connection, so security relies on running the same `Noise_IK` + `IKeyStore` authentication above the stream transport (D-021).

## 5. Security Checklist (Build-Book Section 5) Mapped to Tests

| # | Checklist Item | Host Tests (`.NET`) | Android Tests (`:core` / `:app`) |
| --- | --- | --- | --- |
| 1 | `Noise_XX` pairing derives matching `handshakeHash` & 6-digit code; both sides must confirm before persisting keys | `SecureSessionTests.Handshake_XX_PairingSuccess_DerivesMatchingHashAnd6DigitCode_AndEncryptsBidirectionally`, `PairingTests.Accept_BothConfirm_PersistsPeerAndMatchesComparisonCode` | `SecureSessionTests.handshake_XX_pairingSuccess_derivesMatchingHashAnd6DigitCode_andEncryptsBidirectionally`, `PairingClientTests.accept_bothConfirm_persistsHostAndMatchesComparisonCode` |
| 2 | Pairing MITM detection (mismatched 6-digit codes) and user decline/cancel abort without persisting | `PairingTests.MismatchedCodes_SimulatedMitm_FailsWithoutPersisting`, `PairingTests.DeclineByHost_FailsWithoutPersisting`, `PairingTests.DeclineByPhone_FailsWithoutPersisting` | `PairingClientTests.mismatchedCodes_simulatedMitm_failsWithoutPersisting`, `PairingClientTests.declineOnHost_failsWithoutPersisting`, `PairingClientTests.declineOnPhone_failsWithoutPersisting` |
| 3 | Rogue pairing window bounds: `120 s` expiry, `3`-attempt lockout, single active request (`Busy`) | `PairingTests.Timeout120Seconds_ClosesWindowAndAbortsActiveRequest`, `PairingTests.ThreeAttemptLimit_ClosesWindowAfterThreeFailedOrDeclinedAttempts`, `PairingTests.ConcurrentSecondPairingRequest_IsRejectedWithoutDisruptingActiveRequest` | `PairingClientTests.timeout120Seconds_closesWindowAndFailsActiveRequest`, `PairingClientTests.threeAttemptLimit_closesWindowAfterThreeDeclines`, `PairingClientTests.concurrentSecondPairingRequest_isRejectedWithoutDisruptingActiveRequest` |
| 4 | `Noise_IK` trusted reconnect authenticates both static keys silently without pairing code | `SecureSessionTests.Handshake_IK_ReconnectSuccess_CarriesSessionIdAndEncryptsBidirectionally`, `SecureLinkHostTests.NoiseIK_TrustedDevice_ReconnectsWithoutCode_AndEncryptsStateAckPingBye` | `SecureSessionTests.handshake_IK_reconnectSuccess_carriesSessionIdAndEncryptsBidirectionally`, `ReconnectClientTests.reconnect_ik_trustedHost_succeedsWithoutCode_andEncryptsStateAndAck` |
| 5 | Deterministic cross-platform Noise XX/IK & ChaCha20-Poly1305 vectors match | `SecureSessionTests.NoiseHandshakeVector_ReproducesXxAndIkAndTransportBytesExactly` | `SecureSessionTests.noiseHandshakeVector_reproducesXxAndIkAndTransportBytesExactly` |
| 6 | Wrong static key, unknown key, and revoked peer rejected (silent drop on host; local block on phone) | `SecureSessionTests.WrongKey_RejectedInHandshakeAndTransport`, `SecureLinkHostTests.RevokedKey_And_UnknownKey_GetSilentDrops` | `SecureSessionTests.wrongKey_rejectedInHandshakeAndTransport`, `ReconnectClientTests.revokedHost_failsLocallyWithoutSendingPacket` |
| 7 | Unauthenticated & plaintext frames silently dropped while established or idle | `SecureLinkHostTests.UnauthenticatedAndPlaintextFrames_DroppedSilently_ExceptRateLimitedDiscoveryAndOneShotVersionMismatch` | `ReconnectClientTests.reconnect_ik_trustedHost_succeedsWithoutCode_andEncryptsStateAndAck` |
| 8 | Header AAD & payload AEAD authentication; tampered frames do not poison replay window | `SecureSessionTests.TamperedHeaderOrPayload_RejectedWithAuthFailed_WithoutAdvancingReplayWindow` | `SecureSessionTests.tamperedHeaderOrPayload_rejectedWithAuthFailed_withoutAdvancingReplayWindow` |
| 9 | Replay rejection, 64-entry reorder window, counter `0` / `2^64-1` exhaustion guard | `SecureSessionTests.Replay_RejectedWithReplayDetected`, `SecureSessionTests.ReorderWithin64EntryWindow_Accepted_OutsideWindow_Rejected`, `SecureSessionTests.CounterExhaustion_HandledCleanlyOnSendAndReceive` | `SecureSessionTests.replay_rejectedWithReplayDetected`, `SecureSessionTests.reorderWithin64EntryWindow_accepted_outsideWindow_rejected`, `SecureSessionTests.counterExhaustion_handledCleanlyOnSendAndReceive` |
| 10 | Version negotiation overlap & mismatched-version one-shot `ERROR` rate-limit | `SecureSessionTests.Handshake_IK_VersionNegotiation_SelectsHighestOverlap_AndRejectsMismatch`, `SecureLinkHostTests.VersionMismatch_InsideHandshake_SurfacesClearErrorAndOneShotReply` | `SecureSessionTests.handshake_IK_versionNegotiation_selectsHighestOverlap_andRejectsMismatch`, `ReconnectClientTests.versionMismatch_errorAndHandshake_surfacesClearError` |
| 11 | Pre-crypto handshake (`3/s` per source, `10/s` global) & discovery (`1/s` per source) rate limiting | `SecureLinkHostTests.HandshakeRateLimit_EnforcesPerSource3PerSec_AndGlobal10PerSec_BeforeCrypto`, `SecureLinkHostTests.UnauthenticatedAndPlaintextFrames_DroppedSilently_ExceptRateLimitedDiscoveryAndOneShotVersionMismatch` | — (host-enforced) |
| 12 | `Release` builds refuse `--dev-link` / `HELLO` / `HELLO_ACK` | `SecureLinkHostTests.ReleaseBuild_RefusesHelloAndExcludesDevLinkHost`, `ProgramArgsTests.ReleaseBuild_RefusesDevLinkFlag` | `ReconnectClientTests.devLinkDisabledByDefault_refusesPlaintextHelloFrames`, `ProtocolVectorTests.devLinkDisabledByDefault_refusesHelloAndHelloAck` |
| 13 | Encrypted keys at rest, revocation/forget, and corruption recovery | `WindowsTrustedStoreTests.HostIdentity_GetOrCreateAndSave_PersistsValidX25519KeyPair`, `WindowsTrustedStoreTests.RevokeAndForgetDevice_UpdateAndRemovePersistedRecords`, `WindowsTrustedStoreTests.CorruptDevicesFile_IsBackedUp_RaisesWarning_AndRecoversEmpty` | `AndroidKeyStoreTests.identityKeyPair_getOrCreateSaveLoadAndDelete_wrapsPrivateKey`, `AndroidKeyStoreTests.pairedHosts_saveLoadAndUpsert_roundTripsAllFields` |
| 14 | Non-throwing parsers, bounds checks, and zero/bounded allocation under fuzzing (`FrameReader`, `HS_MSG`, `TryDecrypt`) | `FrameFuzzAndRoundTripTests.RandomBuffers_TenThousandUpToTwoKilobytes_NeverThrowAndNeverReadOutOfBounds`, `FrameFuzzAndRoundTripTests.MutatedValidFramesAndHsMsg_BoundedTimeAndAllocation_NeverThrow`, `SecureSessionFuzzTests.HandshakeMessageParsing_RandomAndMutated_NeverThrowsHangsOrOverAllocates`, `SecureSessionFuzzTests.TryDecrypt_BothSides_RandomAndMutated_NeverThrowsHangsOrOverAllocates` | `FrameFuzzAndRoundTripTests.randomBuffers_tenThousandUpToTwoKilobytes_neverThrowAndNeverReadOutOfBounds`, `FrameFuzzAndRoundTripTests.mutatedValidFramesAndHsMsg_boundedTimeAndAllocation_neverThrow`, `SecureSessionFuzzTests.handshakeMessageParsing_randomAndMutated_neverThrowsHangsOrOverAllocates`, `SecureSessionFuzzTests.tryDecrypt_bothSides_randomAndMutated_neverThrowsHangsOrOverAllocates` |
| 15 | Zero-allocation encrypted `STATE` hot path | `SecureSessionTests.StateEncryptAndDecrypt_AllocatesZeroBytes`, `SecureLinkHostTests.EncryptedStateHotPath_ZeroAllocation` | `FrameFuzzAndRoundTripTests.stateEncodeAndDecode_allocateZeroBytes` |
