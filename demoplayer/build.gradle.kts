// A pretend music player for testing AOD Lyrics on an emulator (tools/screens.py). Never published.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.aodlyrics.demoplayer"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.aodlyrics.demoplayer"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
