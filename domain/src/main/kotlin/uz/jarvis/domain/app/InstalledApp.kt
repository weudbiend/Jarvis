package uz.jarvis.domain.app

/** A launchable application (README §16). */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean = false,
)

/**
 * Resolves a spoken app name to a package. Keeping this behind an interface is
 * what stops package names from being hardcoded across the codebase
 * (README §16 — "Maintain an application resolver abstraction").
 */
interface AppResolver {
    suspend fun installedApps(): List<InstalledApp>

    /** Fuzzy-matches a spoken name; returns candidates ordered by confidence. */
    suspend fun resolve(spokenName: String): List<InstalledApp>
}
