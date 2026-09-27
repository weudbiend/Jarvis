package uz.jarvis.app

import android.app.Application
import android.content.Context
import android.content.Intent
import uz.jarvis.core.common.CrashLog
import uz.jarvis.core.voice.AssistantLauncher
import uz.jarvis.core.voice.JarvisAssistantService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Application entry point.
 *
 * It hands the OS-owned services the few references they cannot construct
 * themselves, and otherwise does as little as it can get away with.
 *
 * That last part is the whole design of this class. This process is usually
 * started by the system rather than by the user — to bind the accessibility
 * service, to deliver a notification, to restore the assistant role — and
 * `onCreate` runs on the main thread before any of that can proceed. Building
 * the dependency graph here meant unlocking the keystore, opening the database
 * and standing up the HTTP client before the accessibility service was allowed
 * to connect, every single time the system started the process. A service that
 * takes too long to connect is one the phone reports as not working correctly,
 * with its switch still reading as on — which is exactly what people saw.
 *
 * So the graph is built on first use instead: when the activity opens, or when
 * the wake-word service actually starts. Both are moments where a little work
 * is expected and nothing is waiting on a timeout.
 */
class JarvisApplication : Application() {

    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()

        /*
         * Before anything else, and deliberately: this is the one thing that
         * has to be in place if the process is about to die.
         *
         * It writes to a file in the app's own directory and installs an
         * exception handler. No database, no keystore, no network — nothing
         * that would delay the accessibility service connecting, which is the
         * whole point of how little this method does.
         */
        val stamp = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)
        CrashLog.install(filesDir) { stamp.format(Date()) }
        CrashLog.note("app process started (${BuildConfig.VERSION_NAME}/${BuildConfig.BUILD_IDENTIFIER})")

        // Lambdas, not instances: handing the service a controller here would
        // build the entire graph at process start and undo the point of this.
        // The service calls this only when it is genuinely starting up.
        JarvisAssistantService.controllerProvider = { container.voiceSession }
        // Lazily, like the provider above: touching the container here would
        // build the whole graph at process start, which is what delayed the
        // accessibility service badly enough to look broken.
        JarvisAssistantService.modelStatusProvider = { container.wakeWordModelStore.status }
        // A constant, so no graph is built to read it.
        JarvisAssistantService.buildLabel = BuildConfig.VERSION_NAME
        AssistantLauncher.intentFactory = { context: Context ->
            Intent(context, MainActivity::class.java)
        }
    }
}
