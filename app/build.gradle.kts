// Composition root. The app module wires modules together and owns the
// Android manifest; product logic lives in :core, :feature, :data and :domain.
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * Release signing material is never committed (README §44). It is read from,
 * in order of precedence:
 *   1. environment variables (used by GitHub Actions, see §43),
 *   2. a local, git-ignored `keystore.properties`.
 * When neither is present the release build falls back to the debug key so
 * that `./gradlew assembleRelease` still works for local smoke tests.
 */
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) load(FileInputStream(keystorePropertiesFile))
}

fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName) ?: keystoreProperties.getProperty(propName)

val releaseStoreFile: String? = signingValue("KEYSTORE_FILE", "storeFile")
val releaseStorePassword: String? = signingValue("KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias: String? = signingValue("KEY_ALIAS", "keyAlias")
val releaseKeyPassword: String? = signingValue("KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = listOf(
    releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword,
).all { !it.isNullOrBlank() }

/**
 * The CI run number, which is what makes one build distinguishable from another.
 * Zero-padded to 1 locally, because versionCode must be a positive integer and a
 * developer build should never look newer than a published one.
 */
val buildNumber: Int = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0).coerceAtLeast(1)

android {
    namespace = "uz.jarvis.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "uz.jarvis"
        minSdk = 26
        targetSdk = 34

        // README §41 — semantic versioning, with the build number in it.
        //
        // Both of these were constants, and that made every APK look identical
        // to the phone and to the person holding it. Android compares
        // versionCode to decide whether an install is an upgrade, so a fresh
        // build carried the same 1 as the one already installed; and the
        // version shown in App info never changed, so "did the new APK actually
        // install?" had no answer. It cost a whole round of debugging a build
        // that was, in fact, the old one.
        //
        // A local build stays at 1 on purpose. It is not a release, and it must
        // not out-rank a CI build already on the phone.
        versionCode = buildNumber
        versionName = "0.1.0-alpha.$buildNumber"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        /*
         * Which processors the APK carries native code for.
         *
         * The offline wake word (core:audio) brings a native speech library with
         * a build for four architectures, two of which no phone sold this decade
         * uses. Shipping all four would put around twelve megabytes of x86 into
         * an APK installed on ARM phones. Emulators are x86; a developer who
         * needs one can drop this block.
         */
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        // The APK carries only the backend URL. AI provider keys live on the
        // server and never in the APK (README §30).
        buildConfigField(
            "String",
            "BACKEND_BASE_URL",
            "\"${System.getenv("JARVIS_BACKEND_URL") ?: "https://api.jarvis.uz/"}\"",
        )
        buildConfigField("String", "BUILD_IDENTIFIER", "\"${System.getenv("GITHUB_RUN_NUMBER") ?: "local"}\"")

        /*
         * Which network security policy the APK ships with.
         *
         * Default: HTTPS with publicly trusted certificates only — what you want
         * with a domain name.
         *
         * JARVIS_ALLOW_USER_CA=true additionally accepts CAs installed on the
         * phone by its owner, which is what makes a domain-less backend (an IP
         * address with your own certificate) work. Still HTTPS; see
         * res/xml/network_security_config_user_ca.xml for the trade-off.
         */
        val allowUserCa = System.getenv("JARVIS_ALLOW_USER_CA")?.toBoolean() ?: false
        manifestPlaceholders["networkSecurityConfig"] = if (allowUserCa) {
            "network_security_config_user_ca"
        } else {
            "network_security_config"
        }
        if (allowUserCa) {
            logger.lifecycle("JARVIS: building with user-installed CAs trusted (domain-less backend mode)")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("No release signing material found — falling back to the debug key.")
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":data"))

    implementation(project(":core:common"))
    implementation(project(":core:ui"))
    implementation(project(":core:ai"))
    implementation(project(":core:audio"))
    implementation(project(":core:tools"))
    implementation(project(":core:voice"))
    implementation(project(":core:memory"))
    implementation(project(":core:security"))
    implementation(project(":core:permissions"))
    implementation(project(":core:accessibility"))
    implementation(project(":core:device"))
    implementation(project(":core:notifications"))

    implementation(project(":feature:assistant"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:memory"))
    implementation(project(":feature:permissions"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    /*
     * WorkManager is deliberately absent.
     *
     * It was declared and never used by a single line of code — but a
     * dependency is not inert: WorkManager ships a content provider, and
     * Android runs every content provider in the app BEFORE Application
     * .onCreate, on the main thread, at every cold start of the process. That
     * provider opens a database and stands up its thread pools. The system
     * starts this process to bind the accessibility service, gives it a
     * limited time to answer, and marks the service as not working correctly
     * when it does not — which is the message people kept seeing with the
     * switch still on. This app already goes to some trouble to keep process
     * start empty (see JarvisApplication); paying for somebody else's database
     * on the way in undoes that, for a library nothing calls.
     */
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
