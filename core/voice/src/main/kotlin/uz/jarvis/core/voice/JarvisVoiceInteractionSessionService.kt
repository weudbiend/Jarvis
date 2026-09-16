package uz.jarvis.core.voice

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/** Hosts the assistant session Android starts when the user summons JARVIS. */
class JarvisVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        JarvisVoiceInteractionSession(this)
}

/**
 * The assistant session.
 *
 * It does not draw its own UI: JARVIS opens its own assistant surface, which
 * keeps one implementation of the conversation instead of two.
 */
class JarvisVoiceInteractionSession(
    service: JarvisVoiceInteractionSessionService,
) : VoiceInteractionSession(service) {

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        AssistantLauncher.launch(context)
        hide()
    }
}

/**
 * How the voice session brings JARVIS to the front.
 *
 * The app module supplies the intent, so :core:voice does not need to know
 * about the UI layer.
 */
object AssistantLauncher {
    @Volatile
    var intentFactory: ((android.content.Context) -> android.content.Intent)? = null

    fun launch(context: android.content.Context) {
        val intent = intentFactory?.invoke(context) ?: return
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
