import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// The production NexaCorePort over com.nexacore.Engine. This module exists only in a build that asks for NexaCore
// (-PvoipBackend=nexacore, see settings.gradle.kts): the default build never includes it and so never needs the NexaCore AAR.
android {
    namespace = "com.yeyofone.core.voip.nexacore.android"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // Stopgap: the SDK AAR is built with Kotlin 2.4 (metadata 2.4.0), this project with Kotlin 2.2, which reads up to 2.3.
        // Only this module sees SDK classes. The fix is an engine-side apiVersion/languageVersion pin or a Kotlin upgrade here;
        // see docs/nexacore-sdk.md.
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

dependencies {
    api(project(":core:voip-nexacore"))
    // The SDK AAR, from the directory settings.gradle.kts verified against nexacore/nexacore-aar.sha256. A flat-dir AAR has no
    // POM, so what the SDK declares for itself (platforms/android/nexacore/build.gradle.kts) is repeated here.
    // implementation, not api: the app compiles against the port only, never against SDK classes.
    implementation(":nexacore-release@aar")
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.core:core-telecom:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation(kotlin("test"))
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation(kotlin("test"))
}
