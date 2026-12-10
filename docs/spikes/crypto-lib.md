# Noise Protocol Crypto Library Spike (P4.1)

**Date:** 2026-12-11
**Goal:** Select the Noise Protocol Framework (revision 34) library for Windows (`PhantomPad.Core`, .NET 10) and Android (`android/core`, Kotlin/JVM 17, `minSdk 31` target) supporting `Noise_XX_25519_ChaChaPoly_SHA256` (pairing) and `Noise_IK_25519_ChaChaPoly_SHA256` (reconnect), with explicit per-message nonce control or raw transport key export for out-of-order UDP datagrams.
**Throwaway code:** [docs/spikes/crypto/](crypto/) (`dotnet/` .NET 10 console app, `kotlin/` Gradle JVM 17 + `:trancee` JVM 21 test suite, `vectors/cacophony.txt`; unreferenced by `host/` or `android/`).

---

## 1. Candidate Evaluation Matrix

| Candidate | Platform / Artifact | Rev 34 XX & IK (`25519/ChaChaPoly/SHA256`) | Official `cacophony.txt` Vectors | Explicit Nonce / Key Export (UDP Reorder) | Active (<= 12 mo) | License (GPL-3.0+ compat) | Android `minSdk` / JVM | Footprint | Verdict |
|---|---|---|---|---|---|---|---|---|---|
| **Torann (C#)** | Windows / `Torann` `0.3.2` (NuGet) | Yes | **PASS** (XX + IK, 6 msgs + `h`) | **Yes**: `SetSendNonce(ulong)` / `SetReceiveNonce(ulong)` (tested `10, drop 11, 13, 12`) | **Yes** (`2026-11-21`) | **MIT** (Yes) | `.NET 9+` (runs on `.NET 10`, AOT-compat) | `Torann.dll` `37 KB` + `BouncyCastle.Cryptography.dll` `5,034.9 KB` (managed IL) | **PICK (Windows)** |
| **Torann (Kotlin)** | Android / `com.stonygrey:torann:0.3.2` (Maven Central) | Yes | **PASS** (XX + IK, 6 msgs + `h`) | **Yes**: `setSendNonce(ULong)` / `setReceiveNonce(ULong)` (tested `10, drop 11, 13, 12`) | **Yes** (`2026-11-21`) | **MIT** (Yes) | **JVM 11** (`:core` JVM 17 OK). Docs/tests target **API 33**, actual calls need **API 28+** (`:app` builds at `minSdk 31`) | `torann-0.3.2.jar` `69.9 KB` + `bcprov-jdk18on-1.86.jar` `7,054.7 KB` (shrinkable via R8) | **PICK (Android)** |
| **emeraldpay `noise-java`** | Android / GitHub source only (Bintray defunct) | Rev 32/33-era fork (`rweather`) | **PASS** (XX + IK via downloaded source) | `CipherState.setNonce(long)` works (`10, 13, 12`), no raw key export | **No** (`2020-06-23`) | **MIT** (Yes) | Java 9 source, **API 19+** (`AEADBadTagException`) | ~25 Java classes, 0 deps | Reject (abandoned, dead Maven repo, Java-only) |
| **`ch.trancee:noise-protocol`** | Android / `ch.trancee:noise-protocol:2.0.2` (Maven Central) | Yes | **PASS** (XX + IK on JVM 21+) | **Yes**: `CipherState.setNonce(Long)` (tested `10, drop 11, 13, 12`) | **Yes** (`2026-03-23`) | **The Unlicense** (Yes) | **Fails**: requires **JVM 21** (CI is Java 17) and **API 33** (`XDH`/`XECPublicKeySpec`) | `noise-protocol-2.0.2.jar` `57.4 KB` + `blake-hash-1.1.0.jar` `43.7 KB` | Reject (requires JVM 21 + API 33, no C# side) |
| **`Noise.NET`** | Windows / `Noise.NET` `1.0.0` (NuGet) | **No** (Rev 33) | Live XX/IK only | **No**: `Transport` has no `SetNonce` or key export (`CipherState` is `internal`) | **No** (`2020-12-26`) | **MIT** (Yes) | `.NET Standard 1.3` | `Noise.dll` `50 KB` | Reject (rev 33, abandoned, no explicit nonce) |
| **libsodium (`NSec` / `lazysodium`)** | Fallback / `NSec.Cryptography` `26.4.0` (NuGet), `lazysodium-android` `5.2.0` / `-java` `5.1.0` | **No** (primitives only, no Noise state machine) | N/A (primitives tested: X25519 + SHA256 + ChaCha20Poly1305) | **Yes**: explicit 12-byte nonce parameter on AEAD encrypt/decrypt | `NSec` **Yes** (`2026-04-30`), `lazysodium` **No** (`2025-05-31`) | `NSec`: **MIT**, `libsodium`: **ISC**, `lazysodium-android`: **MPL-2.0** (compat) | `lazysodium-android`: **API 21** AAR (cannot live in `:core`); `-java:5.2.0` needs JVM 21 | `NSec` `108.5 KB` + `libsodium.dll` `452 KB`; `lazysodium-android` AAR `778.8 KB` + JNA (`1,689 KB` JVM) | Fallback only (requires custom Noise XX/IK implementation) |

---

## 2. Decision & Rationale

- **Windows host (`PhantomPad.Core`):** **`Torann` (`0.3.2`)** via NuGet.
- **Android phone (`android/core`):** **`com.stonygrey:torann:0.3.2`** via Maven Central.

### Why Torann wins
1. **Single shared implementation family:** Both packages live in `stonygrey/torann`, follow Noise Revision 34 identically, and passed a live cross-platform interop test (`Kotlin initiator <-> C# responder` running XX pairing -> pinned static key -> IK reconnect -> out-of-order UDP transport messages with nonces `10, 13, 12` after dropping `11`).
2. **UDP reordering without custom crypto:** `Transport.SetSendNonce(ulong)` / `SetReceiveNonce(ulong)` (C#) and `setSendNonce(ULong)` / `setReceiveNonce(ULong)` (Kotlin) exist specifically for Noise §11.4 out-of-order transport; PhantomPad supplies its own 64-bit packet counter from the frame header and enforces replay protection via a sliding window.
3. **Hot-path performance on Windows:** C# `Torann` uses `ReadOnlySpan<byte>` / `Span<byte>` buffers and delegates `ChaChaPoly` to .NET's `System.Security.Cryptography.ChaCha20Poly1305` (`BclKey`) with `stackalloc` 12-byte nonces — zero heap allocations per `STATE` packet.
4. **Java 17 & CI compatibility:** `com.stonygrey:torann:0.3.2` targets JVM 11 with Kotlin 2.1 metadata, compiling cleanly in `android/core` (JVM 17, Kotlin 2.2.10, Temurin Java 17 CI). By contrast, `ch.trancee:noise-protocol:2.0.2` compiles for JVM 21 (cannot be resolved on Java 17).

### `minSdk` Assessment (Does `minSdk` Need to Rise to 33?)
- **No — `minSdk` can stay at `31`.**
- Although Torann's README and `kotlin/android-tests/build.gradle.kts` target Android 13 (API 33), `com.stonygrey:torann:0.3.2` is published as a pure `java-library` JAR without a `<uses-sdk>` manifest requirement. Inspecting its Kotlin source shows it uses:
  - `javax.crypto.Cipher.getInstance("ChaCha20/Poly1305/NoPadding")` with `IvParameterSpec` (**Android API 28+**)
  - `java.security.MessageDigest("SHA-256")` and `javax.crypto.Mac("HmacSHA256")` (**API 1+**)
  - `java.nio.ByteBuffer.putLong(index, value)` (**API 1+**)
  - `org.bouncycastle:bcprov-jdk18on:1.86` for X25519 (Java 8 bytecode, **API 21+**)
- Adding `com.stonygrey:torann:0.3.2` to `android/core` and running `./gradlew :core:test :app:assembleDebug` with `minSdk = 31` succeeded without errors. (Unlike `ch.trancee:noise-protocol`, which uses JCA `XDH`/`NamedParameterSpec.X25519`/`XECPublicKeySpec` and genuinely requires API 33.)
- **Footprint caveat for P4.2+:** `bcprov-jdk18on-1.86.jar` is `7.05 MB` unshrunk. When release optimization is configured later, adding `org.bouncycastle.**` to R8's optimization scope in `android/app/build.gradle.kts` will strip unused algorithms.

---

## 3. Throwaway Verification Runs

1. **C# (`dotnet run --project docs/spikes/crypto/dotnet/CryptoSpike.csproj -c Release`):**
   - `Torann 0.3.2`: passed `Noise_IK_25519_ChaChaPoly_SHA256` (6 msgs) and `Noise_XX_25519_ChaChaPoly_SHA256` (6 msgs) from `cacophony.txt` (via `FixedEphemeral` reflection), live XX -> IK key pinning, and out-of-order `SetSendNonce`/`SetReceiveNonce` (`10`, drop `11`, decrypt `13`, `12`).
   - `Noise.NET 1.0.0`: confirmed rev 33 and verified `Noise.Transport` lacks `SetNonce` or raw key export.
   - `NSec.Cryptography 26.4.0`: verified libsodium `X25519` + `HKDF-SHA256` + `ChaCha20Poly1305` explicit nonce primitives (no Noise state machine).
2. **Kotlin/JVM (`android/gradlew.bat -p docs/spikes/crypto/kotlin test`):**
   - `com.stonygrey:torann:0.3.2`: passed `cacophony.txt` IK and XX vectors, live XX + IK + out-of-order `setSendNonce`/`setReceiveNonce` (`10`, drop `11`, `13`, `12`), and live Kotlin initiator <-> C# responder (`CryptoSpike.dll --interop`) XX + IK + out-of-order transport test.
   - `ch.trancee:noise-protocol:2.0.2` (`:trancee:test` on JVM 21+): passed `cacophony.txt` IK and XX vectors + out-of-order `CipherState.setNonce`; rejected on JVM 17 consumers.
   - `emeraldpay/noise-java` (compiled from `master` source on JVM 17): passed `cacophony.txt` IK and XX vectors + out-of-order `CipherState.setNonce`.
   - `com.goterl:lazysodium-java:5.1.0` (using native `libsodium.dll`; `5.2.0` requires JVM 21): passed `X25519` + `SHA256` + `ChaCha20Poly1305-IETF` explicit nonce primitives.
