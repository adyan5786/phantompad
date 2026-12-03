# CODEMAP.md
One line per file or module: path | purpose | key types | tests. Under 160 characters per line. Update only entries you touched.

## Android core (android/core)
android/core/build.gradle.kts | Pure Kotlin/JVM module build (JVM 17, JUnit) | - | SmokeTest
android/core/src/test/java/io/github/adyan5786/phantompad/core/SmokeTest.kt | Core unit test smoke check | SmokeTest | SmokeTest.instantiatesCoreClass

## Android app (android/app)
android/app/build.gradle.kts | Android app module build (SDK 36, min 31, JVM 17, depends on :core) | - | -

## Host core (host/src/PhantomPad.Core)
host/Directory.Build.props | Shared .NET 10 build properties (Nullable, ImplicitUsings, LangVersion) | - | -
host/PhantomPad.sln | .NET 10 solution for host projects and tests | - | -
host/src/PhantomPad.Core/PhantomPad.Core.csproj | Platform-neutral core class library (net10.0) | - | SmokeTests
host/tests/PhantomPad.Core.Tests/PhantomPad.Core.Tests.csproj | Core xUnit test project | - | -
host/tests/PhantomPad.Core.Tests/SmokeTests.cs | Trivial xUnit smoke test | SmokeTests | SmokeTests.TrueIsTrue

## Host windows (host/src/PhantomPad.Windows)
host/src/PhantomPad.Windows/PhantomPad.Windows.csproj | Windows library (net10.0-windows, references Core) | - | -
host/tests/PhantomPad.Windows.Tests/PhantomPad.Windows.Tests.csproj | Windows xUnit test project | - | -

## Host app (host/src/PhantomPad.App)
host/src/PhantomPad.App/PhantomPad.App.csproj | WinForms host app (net10.0-windows, references Core & Windows) | - | -
host/src/PhantomPad.App/Program.cs | Entry point (starts and exits cleanly) | Program | -

## Tools, protocol, scripts
.github/workflows/ci.yml | GitHub Actions CI for host (.NET 10) and android (JDK 17 / Gradle) | - | -
scripts/dev.ps1 | PowerShell dev helpers: Install-Debug, Open-App, Show-Log | - | -