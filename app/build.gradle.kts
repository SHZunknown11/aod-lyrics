import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

// The release signing key lives outside the project (never on GitHub): a folder named
// AodLyrics-signing next to the project folder. Builds without it (GitHub's) use a temporary key.
val signingProps = rootProject.file("../AodLyrics-signing/keystore.properties").takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }.also { it["dir"] = f.parentFile.path }
}

android {
    namespace = "dev.aodlyrics"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.aodlyrics"
        minSdk = 26
        targetSdk = 35
        versionCode = versionProps.getProperty("VERSION_CODE").toInt()
        versionName = versionProps.getProperty("VERSION_NAME")
    }

    signingConfigs {
        if (signingProps != null) create("release") {
            storeFile = file("${signingProps["dir"]}/${signingProps["storeFile"]}")
            storePassword = signingProps["storePassword"] as String
            keyAlias = signingProps["keyAlias"] as String
            keyPassword = signingProps["keyPassword"] as String
        }
    }

    buildTypes {
        release {
            // Optimized and shrunk: the app runs leaner on the phone than a debug build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // The permanent key when it's on this computer, so every version installs over the last.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    lint {
        // Report every use of an Android feature newer than minSdk (checked before releases).
        checkOnly += setOf("NewApi", "InlinedApi")
        textReport = true
        textOutput = file("build/reports/lint-api.txt")
        abortOnError = false
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// No external libraries in the app: only built-in Android classes, so it stays small.
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's own JSON classes are stubs in unit tests
}
