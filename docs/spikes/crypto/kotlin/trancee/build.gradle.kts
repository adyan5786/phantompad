plugins {
    kotlin("jvm") version "2.2.10"
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21
    }
}

dependencies {
    implementation("ch.trancee:noise-protocol:2.0.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

tasks.test {
    useJUnit()
    systemProperty(
        "vectorsFile",
        rootProject.projectDir.parentFile.resolve("vectors/xx_ik_25519_chachapoly_sha256.json").absolutePath,
    )
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
