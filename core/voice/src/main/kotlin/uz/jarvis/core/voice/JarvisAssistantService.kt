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
                controller?.stopWakeWordListening()
                stopSelf()
                START_NOT_STICKY
            }

            else -> {
                startForegroundWithNotification()
                controller?.startWakeWordListening()
                START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onDestroy() {
        controller?.stopWakeWordListening()
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        createChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.jarvis_listening_title))
            .setContentText(getString(R.string.jarvis_listening_text))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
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
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.jarvis_listening_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.jarvis_listening_text)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_listening"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "uz.jarvis.action.STOP_LISTENING"

        /**
         * Set once at wiring time. The service is started by the OS, so it
         * cannot be constructed with its dependencies.
         */
        @Volatile
        var controller: VoiceSessionController? = null

        fun start(context: Context) {
            val intent = Intent(context, JarvisAssistantService::class.java)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, JarvisAssistantService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
