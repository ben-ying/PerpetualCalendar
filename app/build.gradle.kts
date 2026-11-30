import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Keep signing credentials outside version control; reuse the same key for future updates.
val releaseSigningFile = rootProject.file(".signing/release.properties")
val releaseSigning = Properties().apply {
    if (releaseSigningFile.isFile) releaseSigningFile.inputStream().use { load(it) }
}

android {
    namespace = "com.ben.perpetualcalendar"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.ben.perpetualcalendar"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "com.ben.perpetualcalendar.CalendarInstrumentation"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
    if (releaseSigningFile.isFile) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(".signing/${releaseSigning.getProperty("storeFile")}")
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
}

dependencies {
    constraints {
        // Kotlin 1.8+ moved these classes into stdlib; align legacy AndroidX shim dependencies to one version.
        implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.20")
        implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.20")
    }
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    // pin the upstream MIT release for reproducible offline calendar calculations.
    implementation(files("libs/lunar-1.7.8.jar"))
    androidTestImplementation("androidx.collection:collection:1.4.4")
}
