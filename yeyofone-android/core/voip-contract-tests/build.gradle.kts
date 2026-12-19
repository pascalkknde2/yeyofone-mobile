plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

// Shared scenarios that every SIP backend must pass. They are plain suspend functions (no test
// annotations) so a JUnit 4 Android module and a JUnit 5 JVM module can both run them.
dependencies {
    api(project(":core:model"))
    api(project(":core:voip-api"))
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api(kotlin("test"))
}
