# CODEMAP.md
One line per file or module: path | purpose | key types | tests. Under 160 characters per line. Update only entries you touched.

## Android core (android/core)
android/core/build.gradle.kts | Pure Kotlin/JVM module build (JVM 17, JUnit) | - | SmokeTest
android/core/src/test/java/io/github/adyan5786/phantompad/core/SmokeTest.kt | Core unit test smoke check | SmokeTest | SmokeTest.instantiatesCoreClass

## Android app (android/app)
android/app/build.gradle.kts | Android app module build (SDK 36, min 31, JVM 17, depends on :core) | - | -

## Host core (host/src/PhantomPad.Core)
(none yet)

## Host windows (host/src/PhantomPad.Windows)
(none yet)

## Host app (host/src/PhantomPad.App)
(none yet)

## Tools, protocol, scripts
(none yet)