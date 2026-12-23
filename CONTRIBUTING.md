# Contributing to PhantomPad

Thanks for helping improve PhantomPad. PhantomPad is open source under the **GNU General Public License v3.0 or later** ([LICENSE](LICENSE)).

## Repository Layout

- `android/` — Android app (`:app`, Kotlin + Jetpack Compose) and pure JVM core (`:core`)
- `host/` — Windows host solution (`PhantomPad.slnx`):
  - `host/src/PhantomPad.Core` — platform-neutral protocol, session, motion, stats, and transport logic
  - `host/src/PhantomPad.Windows` — ViGEmBus, DPAPI store, network info/remediation, settings, diagnostics
  - `host/src/PhantomPad.App` — WPF main window + WinForms tray icon
  - `host/src/PhantomPad.Cli` — console host CLI
  - `host/tests/*` — xUnit unit and `Category=Device` tests
- `installer/` — Inno Setup 6 installer script (`phantompad.iss`) and docs
- `scripts/` — PowerShell dev, release, and packaging scripts
- `protocol/` — Golden hex wire vectors (`vectors/`) and fault/timing scenarios (`scenarios/`)
- `tools/` — Helper tools (`PadSmoke`, `FakePhone`, `FaultProxy`, `StabilityLab`, `StatsSummary`)
- `docs/` — Architecture, protocol, layout, DSU, threat model, performance, testing, and release docs

## Prerequisites

- **Windows host**: .NET 10 SDK on Windows 10/11 x64. Inno Setup 6 is only needed to build the installer.
- **Android**: JDK 17 (Temurin 17 used in CI), Android SDK (`compileSdk 36`, `minSdk 31`), and Gradle wrapper (`android/gradlew`).
- **Virtual pad device tests (optional)**: ViGEmBus `1.22.0` installed on Windows.

## Local Build & Test Commands

### Host (run from `host/`)

```powershell
dotnet build -c Release
dotnet test --filter "Category!=Device"
# Only when ViGEmBus is installed and you want hardware/driver tests:
dotnet test --filter "Category=Device"
```

### Android (run from `android/`)

```powershell
./gradlew :core:test
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
# With a phone attached via adb:
./gradlew :app:installDebug
```

## Coding Conventions

These rules follow `AGENTS.md`:

- **Keep pure logic separate from I/O.** Use interfaces at seams (`ITransport`, `ISession`, `IVirtualPad`, `IClock`, `IKeyStore`, `ILayoutStore`). Inject time; never call `DateTime.Now` or `System.currentTimeMillis` inside pure logic.
- **Hot paths stay clean.** Frame encode/decode, send/receive loops, and input-to-state paths must not allocate, take locks across I/O, log, or poll when idle.
- **Small, focused files.** Keep source files under about 300 lines with small functions and plain data types.
- **Tests ship with features.** Pure logic tests first. Driver/hardware tests are marked `Category=Device` (host) or `androidTest` (phone).
- **No secrets in logs or code.** Never log keys, pairing codes, or full packets. No hard-coded secrets, no telemetry, no internet calls.
- **Defensive parsers.** Parsers never throw on bad input — they return failure. Enforce size limits before allocating (512 B for frames, 256 KiB for layouts).
- **No unrequested dependencies or refactors.** Keep PRs narrowly scoped.

## Pull Request Checklist

- [ ] Changes stay focused on the issue or task; no unrelated refactors or formatting churn.
- [ ] Pure logic is separated from I/O and covered by unit tests.
- [ ] Host build and `Category!=Device` tests pass; Android `:core:test` and `:app:testDebugUnitTest` pass (for touched platforms).
- [ ] No keys, pairing codes, full packets, or telemetry added.
- [ ] `CODEMAP.md` updated for any added or changed files (one line per file).
- [ ] Documentation updated if user-facing behavior, protocol, or layout format changed.
- [ ] Security vulnerabilities are **never** filed as public issues or PRs — see [SECURITY.md](SECURITY.md).

## Releasing

For keystore management, `VERSION` bumping, CI secrets, and building signed release artifacts, see [docs/RELEASING.md](docs/RELEASING.md).
