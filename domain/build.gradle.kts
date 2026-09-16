// Pure Kotlin module: product models and contracts only.
// No Android dependency, so the domain stays unit-testable on the JVM
// (README §46 rule 4 — keep Android-specific logic isolated).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

kotlin {
    jvmToolchain(17)
}
