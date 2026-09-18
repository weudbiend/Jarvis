// Backend client, local persistence and repository implementations (README §31).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "uz.jarvis.data"
    compileSdk = 34

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// The Room Gradle plugin owns the schema export, rather than a raw KSP argument.
// With org.gradle.parallel=true the debug and release KSP tasks run at the same
// time, and a bare room.schemaLocation points both at one file: one task reads
// what the other is halfway through writing and the build dies on "Empty schema
// file". The plugin gives each variant its own directory and declares the
// directory as a task output, so Gradle also stops treating it as untracked.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(project(":domain"))
    implementation(project(":core:common"))
    implementation(project(":core:security"))
    implementation(project(":core:ai"))
    implementation(project(":core:memory"))
    implementation(project(":core:tools"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)

    // api, not implementation: JarvisDatabase extends RoomDatabase, so anything
    // holding one needs Room's types to resolve its members.
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
