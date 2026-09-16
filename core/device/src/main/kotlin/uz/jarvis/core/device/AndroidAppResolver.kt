package uz.jarvis.core.device

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uz.jarvis.core.common.Text
import uz.jarvis.domain.app.AppResolver
import uz.jarvis.domain.app.InstalledApp

/**
 * Turns "open telegram" into a package name (README §16).
 *
 * Package names are never hardcoded at call sites: everything goes through this
 * resolver, which matches on the user-visible label and tolerates the spelling
 * that speech recognition produces.
 */
class AndroidAppResolver(private val context: Context) : AppResolver {

    private val packageManager: PackageManager get() = context.packageManager

    @Volatile
    private var cache: List<InstalledApp>? = null

    override suspend fun installedApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        cache ?: loadLaunchableApps().also { cache = it }
    }

    override suspend fun resolve(spokenName: String): List<InstalledApp> {
        val query = spokenName.trim()
        if (query.isEmpty()) return emptyList()
        return installedApps()
            .map { app -> app to Text.similarity(app.label, query) }
            .filter { (_, score) -> score >= MIN_SCORE }
            .sortedByDescending { (_, score) -> score }
            .take(MAX_CANDIDATES)
            .map { (app, _) -> app }
    }

    /** Call when apps are installed or removed. */
    fun invalidate() {
        cache = null
    }

    private fun loadLaunchableApps(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = packageManager.queryIntentActivities(intent, 0)
        return resolved
            .mapNotNull { info ->
                val activityInfo = info.activityInfo ?: return@mapNotNull null
                InstalledApp(
                    packageName = activityInfo.packageName,
                    label = info.loadLabel(packageManager).toString(),
                    isSystemApp = (activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0,
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label }
    }

    fun labelFor(packageName: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (error: PackageManager.NameNotFoundException) {
        null
    }

    private companion object {
        const val MIN_SCORE = 0.6
        const val MAX_CANDIDATES = 4
    }
}
