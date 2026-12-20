import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

val uploadStoreFile = providers.environmentVariable("YEYOFONE_UPLOAD_STORE_FILE").orNull
val uploadStorePassword = providers.environmentVariable("YEYOFONE_UPLOAD_STORE_PASSWORD").orNull
val uploadKeyAlias = providers.environmentVariable("YEYOFONE_UPLOAD_KEY_ALIAS").orNull
val uploadKeyPassword = providers.environmentVariable("YEYOFONE_UPLOAD_KEY_PASSWORD").orNull
val uploadSigningValues = listOf(uploadStoreFile, uploadStorePassword, uploadKeyAlias, uploadKeyPassword)
val hasUploadSigning = uploadSigningValues.all { !it.isNullOrBlank() }

require(hasUploadSigning || uploadSigningValues.all { it.isNullOrBlank() }) {
    "Set all four YEYOFONE_UPLOAD_* environment variables to sign a release, or leave all unset."
}

android {
    namespace = "com.yeyofone.app"
    compileSdk = 36
    // BUILD-03: pinned so CI and every dev machine resolve the identical build-tools release
    // instead of whatever AGP picks from what's locally installed.
    buildToolsVersion = "35.0.0"

    if (hasUploadSigning) {
        signingConfigs {
            create("playUpload") {
                storeFile = file(uploadStoreFile!!)
                storePassword = uploadStorePassword!!
                keyAlias = uploadKeyAlias!!
                keyPassword = uploadKeyPassword!!
            }
        }
    }

    defaultConfig {
        applicationId = "com.yeyofone.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // Push-relay v2 base URL (see yeyofone-push-relay, a separate project - this repo stays
        // client-only per MAIN-IDEA.md). Must be HTTPS. Empty by default so a normal build never
        // depends on it; set via -PpushRelayUrl=... or gradle.properties. Not a secret: each
        // device authenticates with its own operator-issued credential, imported per account.
        // Which SIP stack this build asks for: "pjsip" (default) or "nexacore". Anything else, and nexacore while the
        // build has no NexaCore port, runs PJSIP. See VoipBackendSelection; set with -PvoipBackend=nexacore.
        buildConfigField("String", "VOIP_BACKEND", "\"${project.findProperty("voipBackend") ?: "pjsip"}\"")
        buildConfigField("String", "PUSH_RELAY_URL", "\"${project.findProperty("pushRelayUrl") ?: ""}\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true; buildConfig = true }

    // BUILD-06: R8 code/resource shrinking for release. JNI-callback classes (PJSUA2) and
    // anything else with reflection/JNI needs are preserved via consumer-rules.pro in their own
    // modules plus app/proguard-rules.pro for this module's own code.
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasUploadSigning) signingConfig = signingConfigs.getByName("playUpload")
        }
    }

}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// PJSIP is the default. NexaCore is compiled in only with -PvoipBackend=nexacore (which also needs -PnexacoreAar, see
// settings.gradle.kts and docs/nexacore-sdk.md); every other build has no NexaCore AAR and its NexaCoreBackend has no port.
val withNexaCore = project.findProperty("voipBackend") == "nexacore"
android.sourceSets.getByName("main").java.srcDir(if (withNexaCore) "src/backendNexacore/kotlin" else "src/backendPjsip/kotlin")

dependencies {
    if (withNexaCore) implementation(project(":core:voip-nexacore-android"))
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("io.livekit:livekit-android:2.32.0")
    implementation(project(":core:account-data"))
    implementation(project(":core:model"))
    implementation(project(":core:registration"))
    implementation(project(":core:calling"))
    implementation(project(":core:voip-api"))
    implementation(project(":core:voip-pjsip"))
    implementation(project(":core:voip-nexacore"))
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    // Real org.json for JVM unit tests; the Android stub returns defaults.
    testImplementation("org.json:json:20260814")
    // Push-wake skeleton (see YeyoFoneFirebaseMessagingService). Now backed by a real Firebase
    // project (app/google-services.json, project "yeyofone") - FCM can route messages here.
    // The PBX side still needs to trigger a push on an unanswered INVITE; see HANDOFF.md.
    implementation(platform("com.google.firebase:firebase-bom:34.19.0"))
    implementation("com.google.firebase:firebase-messaging")
    // Keep Compose's bundled lint checks compatible with the Kotlin 2.2 toolchain.
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Offline speech-to-text for the AI assistant's call notes (see ai/CallNotesProcessor).
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.75")
    // Team room camera preview.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
