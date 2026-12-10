plugins {
    id("java")
    kotlin("jvm") version "2.2.10"
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

sourceSets {
    create("emeraldpay") {
        java.srcDir("src/emeraldpay/java")
    }
}

dependencies {
    implementation("com.stonygrey:torann:0.3.2")
    implementation("com.goterl:lazysodium-java:5.1.0")
    implementation(sourceSets["emeraldpay"].output)

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation(sourceSets["emeraldpay"].output)
}

tasks.test {
    useJUnit()
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(25))
    })
    systemProperty(
        "vectorsFile",
        rootProject.projectDir.parentFile.resolve("vectors/xx_ik_25519_chachapoly_sha256.json").absolutePath,
    )
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
