plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.saudi.privatevault"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.saudi.privatevault"
        minSdk = 26
        targetSdk = 35
        // CI numbers every build, so each one is newer than the last and the
        // in-app updater can tell; local builds count as build 0.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = 100 + build
        versionName = "1.$build"
        // Phones, tablets and the Chromecast are ARM: the speech and translation engines ship for ARM only.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Builds are signed with the key from the VAULT_KEYSTORE* environment
    // variables (GitHub secrets in CI). Keeping one key means a newer APK
    // installs over the old one and everything saved in the vault stays.
    // Without them the standard debug key is used.
    val keystorePath = System.getenv("VAULT_KEYSTORE")
    signingConfigs {
        if (keystorePath != null && file(keystorePath).exists()) {
            create("vault") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("VAULT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("VAULT_KEY_ALIAS") ?: "vault"
                keyPassword = System.getenv("VAULT_KEY_PASSWORD") ?: System.getenv("VAULT_KEYSTORE_PASSWORD")
            }
        }
    }
    val vaultSigning = signingConfigs.findByName("vault") ?: signingConfigs.getByName("debug")

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = vaultSigning
        }
        debug {
            signingConfig = vaultSigning
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-transformer:1.4.1")
    implementation("androidx.media3:media3-effect:1.4.1")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // Captions on the device, no cloud AI: speech to text (Vosk, offline) and English to Arabic (ML Kit, on device).
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.google.mlkit:translate:17.0.3")
    // Renders a card's drawing to a picture so the assistant can look at it and correct it.
    implementation("com.caverock:androidsvg-aar:1.4")
    // The checks run on an emulator (check_vault_ui.yml); none of it is in the app itself.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
