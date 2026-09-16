package uz.jarvis.app

import android.app.Application
import android.content.Context
import android.content.Intent
import uz.jarvis.core.voice.AssistantLauncher
import uz.jarvis.core.voice.JarvisAssistantService

/**
 * Application entry point.
 *
 * It builds the dependency graph and hands the OS-owned services the few
 * references they cannot construct themselves.
 */
class JarvisApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // Android instantiates these services itself, so they are given their
        // collaborators here rather than through a constructor.
        JarvisAssistantService.controller = container.voiceSession
        AssistantLauncher.intentFactory = { context: Context ->
            Intent(context, MainActivity::class.java)
        }

        container.observeWakeWordPreference()
    }
}
