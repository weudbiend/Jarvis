package uz.jarvis.domain.assistant

/**
 * Model routing tiers (README §32). Not every request deserves the most
 * expensive model; the router picks the cheapest tier that can do the job.
 */
enum class ModelTier {
    /** Handled on-device, no network call at all. */
    LOCAL,

    /** Cheap, fast model for short commands and small tool decisions. */
    FAST,

    /** Full reasoning model for planning and multi-step work. */
    REASONING,

    /** Vision-capable model, used only when a screenshot is involved. */
    VISION,
}
