package uz.jarvis.core.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService

/**
 * Keeps the wake word alive while the user wants it (README §36).
 *
 * A foreground service with a visible notification is the only honest way to
 * hold a microphone on modern Android — and it is also what tells the user that
 * JARVIS is listening (README §55). Nothing else runs in the background:
 * when wake-word listening is off, this service stops.
 */
class JarvisAssistantService : LifecycleService() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return when (intent?.action) {
            ACTION_STOP -> {
                controller(build = false)?.stopWakeWordListening()
                stopSelf()
                START_NOT_STICKY
            }

            else -> {
                startForegroundWithNotification()
                controller(build = true)?.startWakeWordListening()
                START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onDestroy() {
        controller(build = false)?.stopWakeWordListening()
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        createChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.jarvis_listening_title))
            .setContentText(getString(R.string.jarvis_listening_text))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentIntent())
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.jarvis_listening_stop),
                stopIntent(),
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun contentIntent(): PendingIntent? {
        val intent = AssistantLauncher.intentFactory?.invoke(this) ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun stopIntent(): PendingIntent = PendingIntent.getService(
        this,
        1,
        Intent(this, JarvisAssistantService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return

        // A notification channel is created once and then owned by the system:
        // lowering its importance, or silencing it, does nothing to a channel
        // that already exists. The first version of this channel was
        // IMPORTANCE_LOW and audible, so every restart of this service made a
        // sound on any phone that had ever run that build — and the fix that
        // was supposed to silence it changed nothing at all. The only way to
        // apply new settings is a new channel, so the old one is deleted and
        // the id carries a version.
        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        // The quietest a foreground service is allowed to be. Android will not
        // let an app hold the microphone without telling the user, and it should
        // not — but "telling" does not have to mean a status-bar icon, a sound
        // and a badge every time the service restarts. IMPORTANCE_MIN keeps the
        // entry in the shade, where someone looking for it finds it, and out of
        // the way of someone who is not.
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.jarvis_listening_channel),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = getString(R.string.jarvis_listening_text)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_listening_silent"

        /** The audible channel shipped earlier. Deleted on sight. */
        private const val LEGACY_CHANNEL_ID = "jarvis_listening"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "uz.jarvis.action.STOP_LISTENING"

        /**
         * Builds the controller on demand. Set once at wiring time, because the
         * service is started by the OS and cannot be constructed with its
         * dependencies.
         *
         * A provider rather than an instance: resolving it builds the app's
         * whole dependency graph, and doing that at process start delayed the
         * accessibility service's connection badly enough for the phone to call
         * it broken. Only a service that is actually starting needs it.
         */
        @Volatile
        var controllerProvider: (() -> VoiceSessionController)? = null

        /** The controller, once anything has needed one. */
        @Volatile
        private var resolved: VoiceSessionController? = null

        /**
         * @param build whether to construct the controller when none exists
         *   yet. False on the stopping paths: building the graph to switch off
         *   something that was never switched on is pure cost, and it happens
         *   on exactly the process starts this indirection exists to keep cheap.
         */
        private fun controller(build: Boolean): VoiceSessionController? {
            resolved?.let { return it }
            if (!build) return null
            return controllerProvider?.invoke()?.also { resolved = it }
        }

        /**
         * Asks the wake-word service to run. Returns false when Android would
         * not allow it right now.
         *
         * Since Android 12 a foreground service may not be started from the
         * background, and the process that hosts JARVIS is usually started *by*
         * the system rather than by the user — when it binds the accessibility
         * service, delivers a notification, or restores the assistant role. An
         * escaping [android.app.ForegroundServiceStartNotAllowedException] then
         * kills that process before the accessibility service ever connects,
         * which the phone reports as "the service is not working correctly"
         * while its switch still reads as on. Wake-word listening is a
         * convenience; the eyes and hands of JARVIS are not, so this refuses
         * quietly and the caller tries again from the foreground.
         *
         * The catch is deliberately wide: vendor builds raise their own
         * subclasses here, and no failure to start listening is worth the
         * process.
         */
        fun start(context: Context): Boolean = try {
            val intent = Intent(context, JarvisAssistantService::class.java)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
            true
        } catch (error: Exception) {
            false
        }

        /**
         * Stops listening.
         *
         * This goes through stopService rather than an ACTION_STOP command,
         * because starting a service is what the background restriction covers
         * — stopping one is always permitted, and [onDestroy] releases the
         * microphone either way. The notification's stop button still uses the
         * action, since by then the service is already running.
         */
        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, JarvisAssistantService::class.java))
            } catch (error: Exception) {
                // Nothing to stop, or the platform refused. Either way the
                // microphone is not held, and this must not kill the process.
            }
        }
    }
}
