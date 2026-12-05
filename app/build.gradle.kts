import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing: create keystore.properties (never commit it) with storeFile, storePassword, keyAlias, keyPassword.
// See docs/play-store-release.md. Without it, release builds are produced unsigned.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// Optional server for consented usage data, e.g. ./gradlew bundleRelease -PanalyticsUrl=https://example.com/collect
val analyticsUrl = (findProperty("analyticsUrl") as String?).orEmpty()
require(analyticsUrl.isEmpty() || analyticsUrl.startsWith("https://")) { "analyticsUrl must use https://" }
// GitHub repository ("owner/repo") whose Releases provide updates for the "github" flavor; set in gradle.properties.
val githubRepo = (findProperty("githubRepo") as String?).orEmpty().trim()
require(githubRepo.isEmpty() || githubRepo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) { "githubRepo must look like owner/repo" }
// AdMob IDs for the "play" flavor, set in gradle.properties (admobAppId, admobBannerId). Defaults are Google's
// public TEST ids: they show "Test Ad" banners and earn nothing; replace them before publishing on Play.
val admobTestAppId = "ca-app-pub-3940256099942544~3347511713"
val admobAppId = (findProperty("admobAppId") as String?)?.trim().takeUnless { it.isNullOrEmpty() } ?: admobTestAppId
val admobBannerId = (findProperty("admobBannerId") as String?)?.trim().takeUnless { it.isNullOrEmpty() } ?: "ca-app-pub-3940256099942544/9214589741"
require(admobAppId.matches(Regex("""ca-app-pub-\d+~\d+"""))) { "admobAppId must look like ca-app-pub-XXXX~YYYY" }
require(admobBannerId.matches(Regex("""ca-app-pub-\d+/\d+"""))) { "admobBannerId must look like ca-app-pub-XXXX/YYYY" }
if (admobAppId == admobTestAppId) logger.warn("PrintScan Pro: play flavor uses AdMob TEST ids (set admobAppId/admobBannerId in gradle.properties)")

android {
    namespace = "app.uprint.android"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.uprint.android"
        minSdk = 26; targetSdk = 36
        versionCode = 8; versionName = "1.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Ship only the languages the app is actually translated into (libraries bring 80+).
        resourceConfigurations += listOf("en", "ur")
        buildConfigField("String", "ANALYTICS_URL", "\"$analyticsUrl\"")
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
    }
    // github: sideloaded APK that updates itself from GitHub Releases.
    // play:   Google Play build; Play forbids self-updating, so the updater and install permission are absent.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
            buildConfigField("boolean", "ADS_ENABLED", "false") // no ads, no purchases outside Play
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
            // Free with a banner ad; one-time "remove_ads" purchase removes it (all features stay free).
            buildConfigField("boolean", "ADS_ENABLED", "true")
            buildConfigField("String", "ADMOB_BANNER_ID", "\"$admobBannerId\"")
            manifestPlaceholders["admobAppId"] = admobAppId
        }
    }
    signingConfigs {
        if (keystoreProps.containsKey("storeFile")) create("release") {
            storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        // Debug builds always show Google's TEST banner: viewing/clicking your own live ads breaks AdMob policy.
        debug { buildConfigField("String", "ADMOB_BANNER_ID", "\"ca-app-pub-3940256099942544/9214589741\"") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
}
dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // CamScanner-style document scanning (edge detection, crop, filters) via Google Play services, on-device.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // Google Drive backup of scans: Google sign-in/consent (drive.file scope) + background uploads.
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Google Play in-app updates: only in the Play build.
    "playImplementation"("com.google.android.play:app-update:2.1.0")
    // app-update pulls an old Fragment; 1.3.0+ is required for correct activity results.
    "playImplementation"("androidx.fragment:fragment:1.8.5")
    // Play build only: banner ads + Google consent form (UMP) + one-time "remove ads" purchase.
    "playImplementation"("com.google.android.gms:play-services-ads:25.5.0")
    "playImplementation"("com.google.android.ump:user-messaging-platform:3.2.0")
    "playImplementation"("com.android.billingclient:billing:8.3.0")
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
