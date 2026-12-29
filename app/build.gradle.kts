plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.sinat.osrsbubbletool"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.sinat.osrsbubbletool"
        minSdk = 26
        targetSdk = 37
        versionCode = 18   // (the GitHub build gets one less, see androidComponents below)
        versionName = "1.3.2"

        // True only in the Play build below: it has no GitHub update check (UpdateChecker) and no Ko-fi link
        // (MainActivity.mainLinks)
        buildConfigField("boolean", "PLAY_STORE", "false")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        // The build for GitHub: Build > Generate Signed App Bundle or APK > APK > "release"
        release {
            optimization {
                enable = false
            }
        }
        // The build for Google Play: Build > Generate Signed App Bundle or APK > Android App Bundle > "play".
        // The same as release, but without the GitHub update check (an app from Google Play may only be updated by
        // Google Play) and with a GitHub link in place of Ko-fi (Google Play doesn't allow links to outside payments).
        create("play") {
            initWith(getByName("release"))
            buildConfigField("boolean", "PLAY_STORE", "true")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    // The PC tests run up to four test classes at the same time (fewer on a computer with few processors)
    testOptions {
        unitTests.all { it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4) }
    }
}

// The GitHub build ("release") has a version code one lower than the Google Play build of the same version: Google Play
// only offers its version to someone who has the GitHub one when its number is higher.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { it.versionCode.set(android.defaultConfig.versionCode!! - 1) }
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    // Account Sync's QR scanner: the camera (CameraX) and the QR code reader (ZXing), both Apache 2.0
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)   // the real JSON reader, for PC tests only (Android's own isn't there)
}