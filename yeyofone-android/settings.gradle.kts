pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}

// NexaCore is opt-in: -PvoipBackend=nexacore -PnexacoreAar=/path/to/nexacore-release.aar. Without the flag nothing below runs, the
// NexaCore Android module is not part of the build and no AAR is needed. See docs/nexacore-sdk.md.
val withNexaCore = providers.gradleProperty("voipBackend").orNull == "nexacore"
val nexacoreAar: File? = if (!withNexaCore) null else {
    val path = providers.gradleProperty("nexacoreAar").orNull
        ?: throw GradleException("-PvoipBackend=nexacore needs -PnexacoreAar=<path to nexacore-release.aar> (see docs/nexacore-sdk.md)")
    val file = File(path).absoluteFile
    if (file.name != "nexacore-release.aar" || !file.isFile) throw GradleException("-PnexacoreAar must be an existing file named nexacore-release.aar")
    // The committed pin, plus an optional untracked nexacore/nexacore-aar.local.sha256 for an AAR built on this machine.
    val pins = listOf("nexacore-aar.sha256", "nexacore-aar.local.sha256").map { File(settingsDir, "nexacore/$it") }.filter { it.isFile }
        .flatMap { it.readLines() }
        .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.substringBefore(' ') }
    val actual = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    if (actual !in pins) throw GradleException("nexacore-release.aar is not pinned in nexacore/nexacore-aar.sha256 (sha256 $actual)")
    file
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Only LiveKit's audio switch library is published here.
        maven("https://jitpack.io") { content { includeGroup("com.github.davidliu") } }
        if (nexacoreAar != null) flatDir { dirs(nexacoreAar.parentFile) }
    }
}

rootProject.name = "yeyofone-android"

include(":app")
include(":core:model")
include(":core:account-data")
include(":core:registration")
include(":core:calling")
include(":core:voip-api")
include(":core:voip-pjsip")
include(":core:voip-nexacore")
if (withNexaCore) include(":core:voip-nexacore-android")
include(":core:voip-contract-tests")
