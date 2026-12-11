# AGENTS.md: PhantomPad rules

Project: Android (Kotlin) phone controller + Windows (C#/.NET 10) host exposing a virtual Xbox 360 pad. Open source, GPL-3.0-or-later. No internet, no telemetry, no accounts.

## Token discipline (most important)
1. Read CODEMAP.md first. Open only files named in the prompt or needed from CODEMAP entries. Never list or grep the whole repo.
2. Plan in at most 8 lines, then act. Do not restate the prompt.
3. Run only the commands in the prompt's Verify line, once per change set. If one fails: fix and re-run at most 2 more times, then STOP and report (suspected cause, 10 lines max).
4. Truncate command output (tail -n 40, or Select-Object -Last 40). Never paste full logs.
5. No refactors, renames, reformatting or 'improvements' outside the prompt. No new dependencies unless the prompt names them. No extra README, docs or comment blocks beyond what the prompt asks.
6. Do not re-read files you just wrote. No self-review passes. No extra builds or test runs 'to be sure'.
7. Do not run git commands. The human commits.
8. If a device, driver, admin rights or a human action is needed: STOP and print exactly what the human must do.
9. If ambiguous, choose the simplest option consistent with docs/DECISIONS.md and note it in the report. Ask only if blocked.

## Final report (always, max 8 lines)
Done: ... | Files: ... | Tests: command -> result | Open issues: ... | CODEMAP updated: yes/no | Next: ...
Before reporting, update CODEMAP.md (one line per file you added or changed).

## Code rules
- Pure logic separate from I/O. Interfaces at seams: ITransport, ISession, IVirtualPad, IClock, IKeyStore, ILayoutStore. Inject time; never call DateTime.Now or System.currentTimeMillis in logic.
- Hot paths (frame encode/decode, send/receive loops, input to state): no allocation, no locks across I/O, no logging, no polling when idle.
- Files under about 300 lines. Small functions. Plain data types.
- Every feature ships with tests; pure logic first. Driver tests are Category=Device (host) or androidTest (phone) and run only when the prompt says so.
- Never log keys, pairing codes or full packets. No hard-coded secrets. No network calls except the local link. No telemetry.
- Parsers never throw on bad input; they return failure. Enforce size limits before allocating.

## Commands
- Host (from host/): dotnet build -c Release | dotnet test --filter 'Category!=Device' | dotnet test --filter 'Category=Device' (only when told)
- Android (from android/): ./gradlew :core:test | ./gradlew :app:testDebugUnitTest | ./gradlew :app:assembleDebug | ./gradlew :app:installDebug (device attached)
- Small logcat: adb logcat -d -s PhantomPad:V | tail -n 60

## Layout
android/{app,core}  host/src/{PhantomPad.Core,PhantomPad.Windows,PhantomPad.App}  host/tests/*  tools/*  protocol/{vectors,scenarios}  docs/  scripts/  installer/

## Read only when the prompt says so
docs/ARCHITECTURE.md, docs/DECISIONS.md, docs/PROTOCOL.md, docs/THREAT_MODEL.md, docs/LAYOUT_FORMAT.md

## Orchestrator rules
- Planner: write the plan in at most 10 lines, then hand over. Executor: follow the prompt's steps in order; do not re-plan.
- At most one hand-back to the planner per prompt. If the second attempt also fails, stop and report.
- Review means reading the files you changed once. Do not run extra builds for review.