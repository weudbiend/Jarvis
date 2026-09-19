package uz.jarvis.core.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uz.jarvis.core.ai.AgentLoop
import uz.jarvis.core.ai.InterruptionParser
import uz.jarvis.core.tools.ConfirmationParser
import uz.jarvis.core.audio.MicrophoneState
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.domain.assistant.AgentEvent
import uz.jarvis.domain.assistant.AgentStopReason
import uz.jarvis.domain.assistant.AssistantMessage
import uz.jarvis.domain.assistant.AssistantMessageRenderer
import uz.jarvis.domain.assistant.AssistantRequest
import uz.jarvis.domain.assistant.InputChannel
import uz.jarvis.domain.assistant.LocalMessageId
import uz.jarvis.domain.assistant.PendingConfirmation
import uz.jarvis.domain.audio.SpeechError
import uz.jarvis.domain.audio.SpeechEvent
import uz.jarvis.domain.audio.SpeechRecognizer
import uz.jarvis.domain.audio.TextToSpeechEngine
import uz.jarvis.domain.audio.WakeWordDetection
import uz.jarvis.domain.audio.WakeWordDetector
import uz.jarvis.domain.settings.AssistantSettings

/**
 * Wake word -> speech recognition -> AI reasoning -> tool execution -> speech.
 *
 * README §8 requires these to be independent modules; this controller is the
 * only thing that knows the order they run in, and it holds the state the UI
 * shows (README §12 — the user must always know when the mic is live).
 */
class VoiceSessionController(
    private val scope: CoroutineScope,
    private val wakeWordDetector: WakeWordDetector,
    private val speechRecognizer: SpeechRecognizer,
    private val textToSpeech: TextToSpeechEngine,
    private val agentLoop: AgentLoop,
    /** Renders the agent's structured messages in the user's language (§42). */
    private val messages: AssistantMessageRenderer,
    private val settingsProvider: suspend () -> AssistantSettings,
    private val onTurnFinished: suspend (AssistantRequest, String) -> Unit = { _, _ -> },
    /**
     * Called the moment a turn begins, before the panel or the microphone.
     *
     * This is when the screen still belongs to whatever the user is doing. A
     * request is nearly always about that screen — "нажми отправить", "что это"
     * — and by the time the model is asked, the panel is up and the only window
     * anybody can read may be ours. See [uz.jarvis.core.ai.InvocationScreen].
     */
    private val onTurnBeginning: suspend () -> Unit = {},
    /**
     * Whether the user can see that JARVIS is listening.
     *
     * When the panel is available it appears the moment the microphone opens
     * and says so, which is the whole answer to "was I heard?" — and it arrives
     * instantly, where a spoken greeting does not. Without the panel there is
     * nothing to see, and the greeting has to be said out loud instead.
     */
    private val hasVisibleFeedback: () -> Boolean = { false },
    private val logger: Logger = NoOpLogger,
) {

    private val _state = MutableStateFlow(VoiceSessionState())
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    private var wakeWordJob: Job? = null

    /**
     * Sentences waiting to be spoken, in order.
     *
     * Speaking suspends until the words are out, and the agent loop must not
     * wait for that — so the loop drops sentences here and a single consumer
     * says them one after another. One consumer is what keeps the order.
     */
    private val speechQueue = Channel<String>(Channel.UNLIMITED)

    /** What has already been handed to the queue during this turn. */
    private val spoken = StringBuilder()

    /** Received from the model but not yet a whole sentence. */
    private val unspoken = StringBuilder()

    /**
     * Whether the user wants the wake word at all, as opposed to it being off
     * right now because a turn is using the microphone.
     *
     * The device has one recogniser. While the wake-word gate holds it, opening
     * it again for a command fails with "the recogniser is busy", and the gate
     * left running keeps firing on its own afterwards — which looks like the
     * assistant waking up by itself minutes later.
     */
    private var wakeWordWanted = false
    private var turnJob: Job? = null
    private var listenJob: Job? = null

    /** Speaking the answer to the wake word, before the microphone opens. */
    private var greetJob: Job? = null

    init {
        scope.launch {
            for (text in speechQueue) {
                val settings = settingsProvider()
                textToSpeech.prepare(settings.language.tag)
                textToSpeech.setSpeechRate(settings.voice.speechRate)
                textToSpeech.setPitch(settings.voice.pitch)
                textToSpeech.selectVoice(settings.voice.voiceName)
                textToSpeech.speak(text, flush = false)
            }
        }
    }

    /** Starts the local wake-word gate. Safe to call repeatedly. */
    fun startWakeWordListening() {
        wakeWordWanted = true
        if (wakeWordJob?.isActive == true) return
        if (!wakeWordDetector.isAvailable) {
            _state.value = _state.value.copy(
                microphone = MicrophoneState.IDLE,
                error = "Microphone permission is needed for the wake word",
            )
            return
        }
        wakeWordJob = scope.launch {
            _state.value = _state.value.copy(microphone = MicrophoneState.WAKE_WORD, error = null)
            wakeWordDetector.detections().collectLatest { detection ->
                logger.debug(TAG, "Wake word detected")
                beginTurnFrom(detection)
            }
            // The detector only ends its flow when it has given up — the
            // microphone is gone, or recognition failed too many times in a row.
            // Leaving the state on WAKE_WORD would show a listening indicator
            // for a gate that is no longer there, and the user would go on
            // saying a name nobody is listening for.
            if (_state.value.microphone == MicrophoneState.WAKE_WORD) {
                wakeWordWanted = false
                _state.value = _state.value.copy(
                    microphone = MicrophoneState.IDLE,
                    error = messages.render(AssistantMessage.local(LocalMessageId.WAKE_WORD_STOPPED)),
                )
            }
        }
    }

    /**
     * Acts on a wake word.
     *
     * When the detector heard the request in the same breath as the name —
     * "Jarvis, open Telegram" — that request is the turn, and nothing is asked
     * twice. Only a bare wake word opens the microphone.
     *
     * Pausing before submitting is safe although this runs inside the job being
     * paused: cancellation takes effect at the next suspension point, and
     * neither call suspends. The turn itself runs in the shared scope, so it
     * outlives the gate.
     */
    private fun beginTurnFrom(detection: WakeWordDetection) {
        scope.launch { onTurnBeginning() }
        val command = detection.command.trim()
        if (command.isEmpty()) {
            answerAndListen()
            return
        }
        pauseWakeWordListening()
        _state.value = _state.value.copy(microphone = MicrophoneState.IDLE, partialTranscript = "")
        submit(command, InputChannel.VOICE)
    }

    /**
     * Opens the microphone for the request, answering out loud only if there is
     * nothing to look at.
     *
     * Six seconds passed between hearing the name and opening the microphone on
     * the phone that found this: the greeting had to be spoken to the end first,
     * because a microphone opened while JARVIS is talking transcribes JARVIS.
     * The user, who expects what every other assistant does, says the command
     * into those six seconds — and the recogniser, when it finally starts,
     * hears the end of a sentence or nothing at all. That is the whole of
     * "activation works but it never understands the command".
     *
     * So when the panel is there, it does the answering. It appears as the
     * microphone opens, it says "Слушаю", and it costs nothing to show. Being
     * called by name and getting silence is still not acceptable — it is just
     * that a panel is a faster way to say "go on" than a sentence is.
     */
    private fun answerAndListen() {
        pauseWakeWordListening()
        greetJob?.cancel()

        if (hasVisibleFeedback()) {
            startListening(chances = CHANCES_AFTER_WAKE_WORD)
            return
        }

        // Deliberately not listenJob: startListening() returns early when that
        // job is alive, and the greeting runs inside it, so the microphone
        // would never open.
        greetJob = scope.launch {
            val settings = settingsProvider()
            val greeting = messages.render(AssistantMessage.local(LocalMessageId.WAKE_ACKNOWLEDGED))
            _state.value = _state.value.copy(
                phase = VoicePhase.SPEAKING,
                lastReply = greeting,
                microphone = MicrophoneState.IDLE,
                error = null,
            )
            speak(greeting, settings)
            _state.value = _state.value.copy(phase = VoicePhase.IDLE)
            // Two chances: this is the one place where JARVIS has just spoken
            // and the user is waiting for it to stop before they start.
            if (scope.isActive) startListening(chances = CHANCES_AFTER_WAKE_WORD)
        }
    }

    /** Turns the gate off until the user asks for it again. */
    fun stopWakeWordListening() {
        wakeWordWanted = false
        pauseWakeWordListening()
    }

    /** Frees the microphone without forgetting that the gate is wanted. */
    private fun pauseWakeWordListening() {
        wakeWordJob?.cancel()
        wakeWordJob = null
        if (_state.value.microphone == MicrophoneState.WAKE_WORD) {
            _state.value = _state.value.copy(microphone = MicrophoneState.IDLE)
        }
    }

    private fun resumeWakeWordIfWanted() {
        if (wakeWordWanted &&
            listenJob?.isActive != true &&
            turnJob?.isActive != true &&
            greetJob?.isActive != true
        ) {
            startWakeWordListening()
        }
    }

    /**
     * Opens the microphone for one command.
     *
     * @param chances how many times to open it when nothing is said. More than
     *   one only after the wake word: JARVIS answers its name out loud, the user
     *   waits for it to finish and draws breath, and the recogniser has already
     *   decided nobody is there. Giving them the microphone a second time costs
     *   a few seconds; not giving it to them costs the request.
     */
    fun startListening(chances: Int = 1) {
        if (listenJob?.isActive == true) return
        val releasing = wakeWordJob
        pauseWakeWordListening()

        listenJob = scope.launch {
            // Before anything of ours is in front of anything of theirs.
            onTurnBeginning()
            /*
             * Wait for the wake word to let go of the microphone.
             *
             * It reads the microphone directly, and cancelling it only takes
             * effect at the end of the frame it is in the middle of reading.
             * Starting the platform recogniser inside that window hands it a
             * microphone another part of this same app is still holding, and
             * what comes back is silence — reported as "I didn't catch that",
             * every time, which reads as speech recognition being broken.
             *
             * Joining a cancelled job is a few hundred milliseconds at most,
             * and it is the difference between hearing the user and not.
             */
            runCatching { releasing?.join() }

            val settings = settingsProvider()
            // The user talking wins over JARVIS talking, unless they asked
            // otherwise (README §11).
            if (settings.voice.interruptOnUserSpeech) textToSpeech.stop()

            var left = chances.coerceAtLeast(1)
            while (left > 0 && isActive) {
                left--
                val outcome = listenOnce(settings)
                if (outcome is Heard) return@launch
                val failure = (outcome as Ended).error
                val silence = failure.reason == SpeechError.NO_MATCH ||
                    failure.reason == SpeechError.SPEECH_TIMEOUT
                if (left > 0 && silence) {
                    // Not worth telling the user about: they are about to get
                    // the microphone again, and an error that appears and
                    // disappears reads as a fault rather than a second chance.
                    logger.debug(TAG, "Nothing was said; opening the microphone once more")
                    delay(BETWEEN_CHANCES_MILLIS)
                    continue
                }
                _state.value = _state.value.copy(error = failure.message)
                if (failure.reason == SpeechError.PERMISSION_DENIED) stopWakeWordListening()
                resumeWakeWordIfWanted()
                return@launch
            }
        }
    }

    /**
     * One recognition session.
     *
     * @return null when something was said and submitted, or the error that
     *   ended the session.
     */
    private suspend fun listenOnce(settings: AssistantSettings): ListenOutcome {
        _state.value = _state.value.copy(
            microphone = MicrophoneState.LISTENING,
            partialTranscript = "",
            error = null,
        )
        var outcome: ListenOutcome? = null
        /*
         * The last thing the recogniser thought it heard.
         *
         * A session can end with ERROR_NO_MATCH after having reported perfectly
         * good words along the way: the recogniser keeps listening, hears the
         * silence at the end, and decides it never had a result — throwing away
         * a sentence it had already shown on screen. The user then watches
         * their own command appear in the panel and be answered with "I didn't
         * catch that", which is the most infuriating way to lose a request.
         */
        var lastPartial = ""
        speechRecognizer.listen(settings.language.tag).collect { event ->
            when (event) {
                is SpeechEvent.ReadyForSpeech -> Unit
                is SpeechEvent.RmsChanged ->
                    _state.value = _state.value.copy(inputLevel = event.rms)

                is SpeechEvent.PartialTranscript -> {
                    lastPartial = event.text
                    _state.value = _state.value.copy(partialTranscript = event.text)
                }

                is SpeechEvent.FinalTranscript -> {
                    outcome = Heard
                    _state.value = _state.value.copy(
                        microphone = MicrophoneState.IDLE,
                        partialTranscript = "",
                    )
                    submit(event.text, InputChannel.VOICE, event.alternatives)
                }

                is SpeechEvent.Error -> {
                    val heard = lastPartial.trim()
                    val silence = event.reason == SpeechError.NO_MATCH ||
                        event.reason == SpeechError.SPEECH_TIMEOUT
                    if (silence && heard.length >= MIN_RESCUED_LENGTH) {
                        // Words were heard; the recogniser simply would not
                        // commit to them. They are a better answer than "I
                        // didn't catch that" to somebody who just watched them
                        // appear on screen.
                        logger.debug(TAG, "Rescuing what was heard before the recogniser gave up")
                        outcome = Heard
                        _state.value = _state.value.copy(
                            microphone = MicrophoneState.IDLE,
                            partialTranscript = "",
                        )
                        submit(heard, InputChannel.VOICE)
                    } else {
                        // What to tell the user is the caller's decision: it is
                        // the one that knows whether another attempt is coming.
                        outcome = Ended(event)
                        _state.value = _state.value.copy(
                            microphone = MicrophoneState.IDLE,
                            partialTranscript = "",
                        )
                    }
                }
            }
        }
        /*
         * A session that ends with neither a transcript nor an error.
         *
         * It happens — the recogniser's stream simply closes — and it used to
         * read as "something was said and submitted", so the turn ended having
         * heard nothing, said nothing and recorded nothing. From the outside
         * that is a command that vanished. It counts as silence now, which
         * means the second chance still happens and the user is told.
         */
        return outcome ?: Ended(
            SpeechEvent.Error(SpeechError.NO_MATCH, messages.render(AssistantMessage.local(LocalMessageId.NOT_UNDERSTOOD))),
        )
    }

    /** What one recognition session came to. */
    private sealed interface ListenOutcome

    /** Something was said, and has already been submitted. */
    private data object Heard : ListenOutcome

    /** Nothing usable was heard, for this reason. */
    private data class Ended(val error: SpeechEvent.Error) : ListenOutcome

    fun stopListening() {
        listenJob?.cancel()
        listenJob = null
        if (_state.value.microphone == MicrophoneState.LISTENING) {
            _state.value = _state.value.copy(microphone = MicrophoneState.IDLE, partialTranscript = "")
        }
        resumeWakeWordIfWanted()
    }

    /** Text input path — the same agent, without the microphone (README §37). */
    fun submitText(text: String) = submit(text, InputChannel.TEXT)

    /** The user tapped "Confirm" on a pending sensitive action (§29). */
    fun confirmPending() = submit(ConfirmationParser.CANONICAL_YES, InputChannel.TEXT)

    /** The user tapped "Cancel". */
    fun declinePending() = submit(ConfirmationParser.CANONICAL_NO, InputChannel.TEXT)

    /**
     * Stops whatever JARVIS is doing: speech, the agent loop and the microphone
     * (master instruction §67, §68 — cancellation propagates through the layers).
     */
    fun cancelCurrentTurn() {
        turnJob?.cancel()
        turnJob = null
        listenJob?.cancel()
        listenJob = null
        greetJob?.cancel()
        greetJob = null
        textToSpeech.stop()
        while (speechQueue.tryReceive().isSuccess) Unit
        spoken.clear()
        unspoken.clear()
        _state.value = _state.value.copy(
            phase = VoicePhase.IDLE,
            activeTool = null,
            partialTranscript = "",
            microphone = uz.jarvis.core.audio.MicrophoneState.IDLE,
        )
        // Stopping a turn means going back to waiting for the wake word, not
        // switching the assistant off.
        resumeWakeWordIfWanted()
    }

    private fun submit(
        text: String,
        channel: InputChannel,
        alternatives: List<String> = emptyList(),
    ) {
        if (text.isBlank()) return

        // "Stop" is an interruption, not a request: it never reaches the model
        // (master instruction §67).
        if (InterruptionParser.isStopCommand(text) && (_state.value.isBusy || textToSpeech.isSpeaking.value)) {
            cancelCurrentTurn()
            return
        }

        turnJob?.cancel()
        spoken.clear()
        unspoken.clear()
        turnJob = scope.launch {
            onTurnBeginning()
            val settings = settingsProvider()
            val request = AssistantRequest(
                text = text,
                channel = channel,
                conversationId = _state.value.conversationId,
                alternatives = alternatives,
            )
            _state.value = _state.value.copy(
                phase = VoicePhase.THINKING,
                lastUserText = text,
                error = null,
            )

            agentLoop.handle(request, _state.value.pendingConfirmation).collect { event ->
                when (event) {
                    is AgentEvent.Thinking ->
                        _state.value = _state.value.copy(phase = VoicePhase.THINKING, note = event.note)

                    is AgentEvent.ToolStarted ->
                        _state.value = _state.value.copy(
                            phase = VoicePhase.ACTING,
                            activeTool = event.toolName,
                        )

                    is AgentEvent.ToolFinished ->
                        _state.value = _state.value.copy(activeTool = null)

                    is AgentEvent.PartialReply -> {
                        if (channel != InputChannel.VOICE) return@collect
                        unspoken.append(event.text)
                        // A sentence is the smallest thing worth saying: shorter
                        // pieces would be read as separate utterances and sound
                        // chopped.
                        while (true) {
                            val end = endOfSentence(unspoken) ?: break
                            val sentence = unspoken.substring(0, end).trim()
                            unspoken.delete(0, end)
                            if (sentence.isNotEmpty()) {
                                spoken.append(sentence).append(' ')
                                speechQueue.trySend(sentence)
                            }
                        }
                    }

                    is AgentEvent.Speaking -> Unit

                    is AgentEvent.Finished -> {
                        val outcome = event.outcome
                        val reply = messages.render(outcome.reply)
                        _state.value = _state.value.copy(
                            phase = VoicePhase.SPEAKING,
                            lastReply = reply,
                            pendingConfirmation = outcome.pendingConfirmation,
                            activeTool = null,
                        )
                        onTurnFinished(request, reply)

                        if (channel == InputChannel.VOICE || outcome.pendingConfirmation != null) {
                            val alreadySaid = spoken.toString().trim()
                            val remainder = when {
                                alreadySaid.isEmpty() -> reply
                                reply.startsWith(alreadySaid) -> reply.removePrefix(alreadySaid).trim()
                                // The final message is not what was being
                                // streamed — a local message, or a different
                                // model turn. Say it in full.
                                else -> reply
                            }
                            if (remainder.isNotEmpty()) speak(remainder, settings)
                        }

                        _state.value = _state.value.copy(phase = VoicePhase.IDLE, note = null)

                        // A pending confirmation means the user is expected to
                        // answer right now, so reopen the microphone for them.
                        if (outcome.stopReason == AgentStopReason.NEEDS_CONFIRMATION &&
                            channel == InputChannel.VOICE &&
                            scope.isActive
                        ) {
                            startListening()
                        } else {
                            resumeWakeWordIfWanted()
                        }
                    }
                }
            }
        }
    }

    /**
     * Where the first sentence in [buffer] ends, or null while it is unfinished.
     *
     * A full stop inside a number or an abbreviation would cut a sentence in
     * half, so a boundary counts only when the next character is a space or the
     * end of what has arrived so far.
     */
    private fun endOfSentence(buffer: StringBuilder): Int? {
        for (index in buffer.indices) {
            if (buffer[index] !in SENTENCE_ENDINGS) continue
            val next = buffer.getOrNull(index + 1)
            if (next == null || next.isWhitespace()) return index + 1
        }
        return null
    }

    private suspend fun speak(text: String, settings: AssistantSettings) {
        textToSpeech.prepare(settings.language.tag)
        textToSpeech.setSpeechRate(settings.voice.speechRate)
        textToSpeech.setPitch(settings.voice.pitch)
        textToSpeech.selectVoice(settings.voice.voiceName)
        textToSpeech.speak(text, flush = true)
    }

    fun clearPendingConfirmation() {
        _state.value = _state.value.copy(pendingConfirmation = null)
    }

    fun shutdown() {
        stopWakeWordListening()
        stopListening()
        turnJob?.cancel()
        greetJob?.cancel()
        textToSpeech.stop()
    }

    private companion object {
        val SENTENCE_ENDINGS = charArrayOf('.', '!', '?', '…').concatToString()

        const val TAG = "VoiceSession"

        /** Openings of the microphone after the wake word before giving up. */
        const val CHANCES_AFTER_WAKE_WORD = 2

        /** Long enough for the platform to release the microphone cleanly. */
        const val BETWEEN_CHANCES_MILLIS = 400L

        /**
         * How much must have been heard before a dropped session is rescued.
         *
         * Long enough that a syllable picked out of passing noise is not
         * submitted as a command; short enough that "Телеграм", which is a
         * whole request, survives.
         */
        const val MIN_RESCUED_LENGTH = 4
    }
}

enum class VoicePhase { IDLE, THINKING, ACTING, SPEAKING }

/** Everything the assistant UI needs to render, in one immutable value. */
data class VoiceSessionState(
    val conversationId: String = "default",
    val microphone: MicrophoneState = MicrophoneState.IDLE,
    val phase: VoicePhase = VoicePhase.IDLE,
    val partialTranscript: String = "",
    val lastUserText: String? = null,
    val lastReply: String? = null,
    val activeTool: String? = null,
    val note: String? = null,
    val inputLevel: Float = 0f,
    val pendingConfirmation: PendingConfirmation? = null,
    val error: String? = null,
) {
    val isListening: Boolean get() = microphone == MicrophoneState.LISTENING
    val isBusy: Boolean get() = phase != VoicePhase.IDLE
}
