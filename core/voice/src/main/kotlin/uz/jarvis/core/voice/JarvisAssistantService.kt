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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import uz.jarvis.core.audio.WakeWordModelStore

/**
 * Keeps the wake word alive while the user wants it (README §36).
 *
 * A foreground service with a visible notification is the only honest way to
 * hold a microphone on modern Android — and it is also what tells the user that
 * JARVIS is listening (README §55). Nothing else runs in the background:
 * when wake-word listening is off, this service stops.
 */
class JarvisAssistantService : LifecycleService() {

    /**
     * The panel JARVIS answers in when it is not the app in front.
     *
     * Lives here because this service is what is running when the user calls
     * JARVIS from somewhere else — there is no activity to hang it on, which is
     * the entire point of it.
     */
    private val overlay by lazy { AssistantOverlay(this) }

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
                controller(build = true)?.let { session ->
                    session.startWakeWordListening()
                    followTurns(session)
                }
                followModel()
                START_STICKY
            }
        }
    }

    /**
     * Shows the panel while a turn is running and takes it away afterwards.
     *
     * Collected once per start; a repeated start command must not stack another
     * collector on the same state.
     */
    private fun followTurns(session: VoiceSessionController) {
        if (following) return
        following = true

        val copy = OverlayCopy(
            ready = getString(R.string.overlay_ready),
            listening = getString(R.string.overlay_listening),
            thinking = getString(R.string.overlay_thinking),
            acting = getString(R.string.overlay_acting),
            hint = getString(R.string.overlay_hint),
            speak = getString(R.string.overlay_speak),
            send = getString(R.string.overlay_send),
            close = getString(R.string.overlay_close),
        )

        lifecycleScope.launch {
            session.state.collect { state ->
                val busy = state.isBusy || state.isListening || state.pendingConfirmation != null
                if (busy) {
                    // A new turn cancels any pending dismissal: the panel must
                    // not disappear halfway through being useful.
                    dismissal?.cancel()
                    dismissal = null
                    if (!overlay.isShowing) {
                        overlay.show(
                            onSubmit = session::submitText,
                            onMicrophone = session::startListening,
                            onDismiss = {
                                session.cancelCurrentTurn()
                                overlay.hide()
                            },
                            messages = copy,
                        )
                    }
                } else if (overlay.isShowing && dismissal == null) {
                    // The turn is over. The answer stays up long enough to read,
                    // and then the panel gets out of the way on its own — an
                    // overlay nobody dismissed is worse than no overlay.
                    dismissal = lifecycleScope.launch {
                        var wait = DISMISS_AFTER_MILLIS
                        // Somebody typing into the panel is using it. The
                        // countdown starts again when they stop, and a field
                        // they have just emptied still gets a moment in case
                        // they were only rewriting the sentence.
                        while (true) {
                            delay(wait)
                            if (!overlay.isEngaged) break
                            wait = WHILE_TYPING_MILLIS
                        }
                        overlay.hide()
                        dismissal = null
                    }
                }
                overlay.render(state, copy)
            }
        }
    }

    /**
     * Keeps the notification honest about which wake word is running.
     *
     * The difference between the two is the difference between a phone that is
     * silent and a phone that chimes, and from the outside they look identical —
     * so the one place the user is guaranteed to see says which it is, and how
     * far along the one-off download has got. It was only in the diagnostics
     * export before, which is no use to somebody holding a phone that is still
     * making a noise.
     */
    private fun followModel() {
        if (watchingModel) return
        val status = runCatching { modelStatusProvider?.invoke() }.getOrNull() ?: return
        watchingModel = true
        lifecycleScope.launch {
            status.collect { current -> updateNotification(describe(current)) }
        }
    }

    private fun describe(status: WakeWordModelStore.Status): String = when (status) {
        is WakeWordModelStore.Status.Ready -> getString(R.string.jarvis_listening_silent)
        is WakeWordModelStore.Status.Downloading ->
            getString(R.string.jarvis_listening_preparing, status.percent)
        is WakeWordModelStore.Status.Failed ->
            getString(R.string.jarvis_listening_noisy, status.reason)
        WakeWordModelStore.Status.Absent -> getString(R.string.jarvis_listening_text)
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onDestroy() {
        controller(build = false)?.stopWakeWordListening()
        dismissal?.cancel()
        overlay.hide()
        following = false
        watchingModel = false
        super.onDestroy()
    }

    /** Whether the state collector is already running. */
    private var following = false

    /** Whether the model-status collector is already running. */
    private var watchingModel = false

    /** Pending "take the panel away" job, cancelled by any new turn. */
    private var dismissal: Job? = null

    private fun startForegroundWithNotification() {
        createChannel()
        val notification = notification(getString(R.string.jarvis_listening_text))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /** Replaces the text of the notification already showing. */
    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIFICATION_ID, notification(text)) }
    }

    /**
     * The notification's title, with the build in it.
     *
     * Two rounds of this project were spent on "it is not fixed" against a
     * phone running the build from before the fix, with no way for either side
     * to tell. The number is now in the shade, always, next to the state.
     */
    private fun title(): String {
        val build = buildLabel ?: return getString(R.string.jarvis_listening_title)
        return "${getString(R.string.jarvis_listening_title)} · $build"
    }

    private fun notification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title())
            .setContentText(text)
            // Without this the text is one truncated line, and every one of
            // these messages is longer than that.
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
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
        /** How long an answer stays on screen after the turn ends. */
        private const val DISMISS_AFTER_MILLIS = 6_000L

        /** How often to look again while the user is still typing. */
        private const val WHILE_TYPING_MILLIS = 3_000L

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

        /**
         * Where the offline wake-word model has got to, set at wiring time.
         *
         * Null until something has wired it, and the notification then says only
         * what it said before.
         */
        @Volatile
        var modelStatusProvider: (() -> StateFlow<WakeWordModelStore.Status>)? = null

        /** Which build this is, shown in the notification. Set at wiring time. */
        @Volatile
        var buildLabel: String? = null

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
