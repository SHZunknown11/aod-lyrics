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
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.aodlyrics"
        minSdk = 26
        targetSdk = 36
        versionCode = versionProps.getProperty("VERSION_CODE").toInt()
        versionName = versionProps.getProperty("VERSION_NAME")
    }

    buildFeatures { buildConfig = true }

    // The same app for two places. "github" is the direct download with everything in it. "play" is
    // for the Play Store, whose rules don't allow some of it: downloading its own updates, sending
    // the location to the developer, YouTube's private lyrics API, and two special permissions.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            isDefault = true
            buildConfigField("boolean", "PLAY", "false")
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "PLAY", "true")
        }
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
