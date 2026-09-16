pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Jarvis"

// ---------------------------------------------------------------------------
// Module layout — see README §45 "PROJECT STRUCTURE".
// app/ is the thin composition root. Everything else is a library module so
// that Android-specific logic stays isolated (README §46 rule 4).
// ---------------------------------------------------------------------------
include(":app")

include(":domain")
include(":data")

include(":core:common")
include(":core:ui")
include(":core:ai")
include(":core:audio")
include(":core:permissions")
include(":core:tools")
include(":core:accessibility")
include(":core:device")
include(":core:notifications")
include(":core:voice")
include(":core:memory")
include(":core:security")

include(":feature:assistant")
include(":feature:settings")
include(":feature:memory")
include(":feature:permissions")
