package uz.jarvis.core.audio

/**
 * What the microphone is doing right now.
 *
 * README §12 requires the app to control and to show these states, so they are
 * modelled explicitly rather than inferred from a pile of booleans.
 */
enum class MicrophoneState {
    /** Microphone closed. */
    IDLE,

    /** Only the local wake-word gate is running. */
    WAKE_WORD,

    /** Actively transcribing a command. */
    LISTENING,

    /** Muted by the user. */
    MUTED,
}
