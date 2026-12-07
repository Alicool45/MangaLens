plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.livetranslate.mangalens"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.livetranslate.mangalens"
        minSdk = 26
        targetSdk = 35
        // Each cloud build gets a higher number so new versions install over old ones.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        // Real phones only (Samsung and other Android phones); skips emulator-only code.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // One fixed key, so every build can update the app already on the phone.
    signingConfigs {
        create("shared") {
            storeFile = file("shared.keystore")
            storePassword = "android"
            keyAlias = "mangalens"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // Reads Japanese text from the screen, on the phone (model is bundled in the app).
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    // Translates on the phone after a one-time language pack download.
    implementation("com.google.mlkit:translate:17.0.3")
}
