import java.io.StringReader
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val appVersion = rootProject.file("../VERSION").readText().trim()
val versionCore = appVersion.substringBefore('-')
val versionParts = versionCore.split('.')
require(versionParts.size == 3) { "Invalid VERSION '$appVersion': expected major.minor.patch[-prerelease]" }
val derivedVersionCode =
    versionParts[0].toInt() * 10000 + versionParts[1].toInt() * 100 + versionParts[2].toInt()

val keystorePropsText = providers
    .fileContents(rootProject.layout.projectDirectory.file("keystore.properties"))
    .asText
    .orNull
val keystoreProps = Properties().apply {
    if (keystorePropsText != null) {
        load(StringReader(keystorePropsText))
    }
}

fun resolveSigningValue(propKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.environmentVariable(envKey).orNull?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFilePath = resolveSigningValue("storeFile", "PHANTOMPAD_STORE_FILE")
val releaseStorePassword = resolveSigningValue("storePassword", "PHANTOMPAD_STORE_PASSWORD")
val releaseKeyAlias = resolveSigningValue("keyAlias", "PHANTOMPAD_KEY_ALIAS")
val releaseKeyPassword = resolveSigningValue("keyPassword", "PHANTOMPAD_KEY_PASSWORD")
val requireReleaseSigning =
    providers.gradleProperty("requireReleaseSigning").orNull.equals("true", ignoreCase = true)

val releaseStoreFile = releaseStoreFilePath?.let { path ->
    val candidate = file(path)
    if (candidate.isAbsolute) candidate else rootProject.layout.projectDirectory.file(path).asFile
}
val missingSigningItems = buildList {
    if (releaseStoreFilePath == null) add("storeFile / PHANTOMPAD_STORE_FILE")
    if (releaseStorePassword == null) add("storePassword / PHANTOMPAD_STORE_PASSWORD")
    if (releaseKeyAlias == null) add("keyAlias / PHANTOMPAD_KEY_ALIAS")
    if (releaseKeyPassword == null) add("keyPassword / PHANTOMPAD_KEY_PASSWORD")
    if (releaseStoreFile != null && !releaseStoreFile.isFile) {
        add("keystore file not found at '${releaseStoreFile.path}'")
    }
}
val hasReleaseSigning = missingSigningItems.isEmpty()

if (requireReleaseSigning && !hasReleaseSigning) {
    throw GradleException(
        "Release signing is required (-PrequireReleaseSigning=true), but missing: ${missingSigningItems.joinToString(", ")}",
    )
}
if (!hasReleaseSigning) {
    logger.lifecycle("PhantomPad: release APK will be UNSIGNED (no complete keystore.properties or PHANTOMPAD_* env vars found).")
}

android {
    namespace = "io.github.adyan5786.phantompad"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "io.github.adyan5786.phantompad"
        minSdk = 31
        targetSdk = 36
        versionCode = derivedVersionCode
        versionName = appVersion

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}