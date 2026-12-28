import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("androidx.baselineprofile")
}

// Release signing: environment variables win, then an untracked keystore.properties
// (storeFile, storePassword, keyAlias, keyPassword). Never commit either. See docs/play-store-release.md.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystoreProps.getProperty(prop)?.takeIf { it.isNotBlank() }
val releaseStoreFile = signingValue("RELEASE_STORE_FILE", "storeFile")
val releaseStorePassword = signingValue("RELEASE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("RELEASE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("RELEASE_KEY_PASSWORD", "keyPassword")
run {
    val values = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    require(values.all { it == null } || values.all { it != null }) {
        "Release signing needs all four of RELEASE_STORE_FILE, RELEASE_STORE_PASSWORD, RELEASE_KEY_ALIAS and " +
            "RELEASE_KEY_PASSWORD (or storeFile/storePassword/keyAlias/keyPassword in keystore.properties)."
    }
}
// Optional server for consented usage data, e.g. ./gradlew bundleRelease -PanalyticsUrl=https://example.com/collect
val analyticsUrl = (findProperty("analyticsUrl") as String?).orEmpty()
require(analyticsUrl.isEmpty() || analyticsUrl.startsWith("https://")) { "analyticsUrl must use https://" }
// GitHub repository ("owner/repo") whose Releases provide updates for the "github" flavor; set in gradle.properties.
val githubRepo = (findProperty("githubRepo") as String?).orEmpty().trim()
require(githubRepo.isEmpty() || githubRepo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) { "githubRepo must look like owner/repo" }

android {
    namespace = "app.uprint.android"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.uprint.android"
        minSdk = 26; targetSdk = 36
        versionCode = 25; versionName = "2.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Modern phones are 64-bit; shipping only arm64-v8a keeps the sideloaded APK small
        // (no unused x86/32-bit copies of the OCR, AI and PDF native libraries).
        ndk { abiFilters.add("arm64-v8a") }
        // Ship only the languages the app is actually translated into (libraries bring 80+).
        resourceConfigurations += listOf("en", "ur")
        buildConfigField("String", "ANALYTICS_URL", "\"$analyticsUrl\"")
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
        // Dormant Pro entitlement switch: the app is completely free while this is false.
        buildConfigField("boolean", "PRO_ENABLED", "false")
        // Installs before this instant can keep a legacy Pro feature; 0 = no grandfathering.
        buildConfigField("long", "LEGACY_CUTOFF_EPOCH_MS", "0L")
    }
    // github: sideloaded APK that updates itself from GitHub Releases.
    // play:   Google Play build; Play forbids self-updating, so the updater and install permission are absent.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
            buildConfigField("boolean", "SUPPORT_ENABLED", "false") // no Play Billing outside Google Play
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
            // Free, no ads; an optional "Support" tip through Google Play Billing (unlocks nothing).
            buildConfigField("boolean", "SUPPORT_ENABLED", "true")
        }
    }
    signingConfigs {
        if (releaseStoreFile != null) create("release") {
            storeFile = rootProject.file(releaseStoreFile)
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }
    buildTypes {
        // Debug builds install beside the Play version (own id), so they can be tried on a phone without removing it.
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    lint {
        // This lifecycle detector crashes on LiteRT's newer Kotlin metadata during release lint (lint bug, not the app).
        disable += "NullSafeMutableLiveData"
        // The Compose detectors crash with the Kotlin 2.2 analysis API used by this AGP/lint version
        // (IncompatibleClassChangeError inside the detector, not the app code). Re-enable after an AGP upgrade.
        disable += "RememberInComposition"
        disable += "FrequentlyChangingValue"
        disable += "AutoboxingStateCreation"
    }
}
// Keep the Baseline Profile generation build beside the real app (never replace it).
androidComponents {
    onVariants(selector().withBuildType("nonMinifiedRelease")) { variant ->
        variant.applicationId.set("app.uprint.android.benchmark")
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    // Compose UI tests (the editor screen) + the empty activity they run in.
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    // Installs baseline profiles shipped in the APK (startup performance).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // SAF tree access for encrypted sync to a user-chosen folder.
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // CamScanner-style document scanning (edge detection, crop, filters) via Google Play services, on-device.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // On-device AI image clean-up (Real-ESRGAN x4 super-resolution) through Google's LiteRT, CPU (XNNPACK).
    implementation("com.google.ai.edge.litert:litert:2.4.2")
    // Offline OCR of scanned pages (bundled Latin model, no Play services download at runtime).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Play Services QR / barcode scanner (no CAMERA permission, minimal APK impact).
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // On-device offline translation (models download on demand only when used).
    implementation("com.google.mlkit:translate:17.0.3")
    // Offline Urdu OCR (Tesseract, LSTM model in assets); ML Kit has no Urdu/Arabic-script recognizer.
    implementation("com.github.adaptech-cz.Tesseract4Android:tesseract4android:4.7.0")
    // Invisible Unicode text layer for searchable PDFs (and future lossless page operations).
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Google Drive backup of scans: Google sign-in/consent (drive.file scope) + background uploads.
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Google Play in-app updates: only in the Play build.
    "playImplementation"("com.google.android.play:app-update:2.1.0")
    // app-update pulls an old Fragment; 1.3.0+ is required for correct activity results.
    "playImplementation"("androidx.fragment:fragment:1.8.5")
    // Play build only: optional "Support" tips (consumable in-app products).
    "playImplementation"("com.android.billingclient:billing:8.3.0")
    // Play build only: gentle in-app rating prompt after repeated successful scans/prints.
    "playImplementation"("com.google.android.play:review:2.0.2")
    baselineProfile(project(":baselineprofile"))
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // LiteRT 2.4 is built with a newer Kotlin; its metadata version is ahead of this project's compiler.
        // The API is plain JVM bytecode, so skipping the metadata version check is safe here.
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}
