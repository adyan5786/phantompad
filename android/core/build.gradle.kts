plugins {
    id("java-library")
    alias(libs.plugins.jetbrains.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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

dependencies {
    implementation(libs.torann)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

tasks.withType<Test>().configureEach {
    systemProperty(
        "phantompad.vectorsDir",
        rootProject.projectDir.parentFile.resolve("protocol/vectors").absolutePath,
    )
    systemProperty(
        "phantompad.scenariosDir",
        rootProject.projectDir.parentFile.resolve("protocol/scenarios").absolutePath,
    )
}
