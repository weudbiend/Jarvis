package uz.jarvis.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uz.jarvis.core.ui.JarvisTheme
import uz.jarvis.domain.permission.PermissionStatus

/**
 * The single activity. Everything else is Compose (README §37).
 */
class MainActivity : ComponentActivity() {

    private val container by lazy { (application as JarvisApplication).container }

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        // Whatever the user chose, re-read the real state instead of assuming.
        container.permissionManager.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JarvisTheme {
                val permissions by container.permissionState.collectAsStateWithLifecycle()
                JarvisApp(
                    container = container,
                    permissions = permissions,
                    onRequestPermission = ::requestPermission,
                    onOpenSettingsFor = ::openSystemSettings,
                    onShareDiagnostics = ::shareDiagnostics,
                    onShareText = ::shareText,
                    // Recording works by getting out of the way; coming back
                    // is what ends it.
                    onMinimise = { moveTaskToBack(true) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Special access and the assistant role are toggled outside the app.
        container.permissionManager.refresh()
        // Android only allows a foreground service to start while the app is
        // in front, so an attempt made earlier from a system-started process
        // was refused. Here it succeeds.
        container.syncWakeWordService()
    }

    private fun requestPermission(status: PermissionStatus) {
        val permissions = status.requirement.androidPermissions
        val permanentlyDenied = container.permissionManager.isPermanentlyDenied(this, status.requirement)
        if (permissions.isEmpty() || permanentlyDenied) {
            // The system dialog will not appear again, so send the user to Settings
            // instead of launching a request that silently does nothing.
            openSystemSettings(status)
        } else {
            requestPermissions.launch(permissions.toTypedArray())
        }
    }

    private fun openSystemSettings(status: PermissionStatus) {
        container.permissionManager.settingsIntent(status.requirement)?.let(::startActivity)
    }

    /**
     * Hands the beta tester a diagnostics report to send us (README §40).
     * The report is plain text and is built without secrets.
     */
    /**
     * Hands text to whatever the phone shares text with.
     *
     * The same door the diagnostics report goes out of, because a protocol is
     * sent the same way somebody sends anything else: into a chat, an email,
     * a note. No account, no server, nobody's permission.
     */
    private fun shareText(text: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, text)
        }
        startActivity(android.content.Intent.createChooser(intent, getString(R.string.protocols_share_title)))
    }

    private fun shareDiagnostics(report: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, getString(R.string.diagnostics_share_subject))
            putExtra(android.content.Intent.EXTRA_TEXT, report)
        }
        startActivity(
            android.content.Intent.createChooser(intent, getString(R.string.diagnostics_share_title)),
        )
    }
}
