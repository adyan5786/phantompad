plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.adyan5786.phantompad.btspike"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.adyan5786.phantompad.btspike"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
