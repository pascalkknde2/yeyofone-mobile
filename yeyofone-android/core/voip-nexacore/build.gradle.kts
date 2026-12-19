plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

// Pure JVM on purpose: the adapter talks to NexaCore through [NexaCorePort], so it is unit-tested
// without the native library and carries no dependency on the NexaCore AAR. The production port that
// wraps com.nexacore.Engine is a separate, Android-only step (see NexaCorePort).
dependencies {
    api(project(":core:model"))
    api(project(":core:voip-api"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")

    testImplementation(kotlin("test"))
    testImplementation(project(":core:voip-contract-tests"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

tasks.test {
    useJUnitPlatform()
}
