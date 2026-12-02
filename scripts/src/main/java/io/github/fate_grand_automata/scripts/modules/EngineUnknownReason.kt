package io.github.fate_grand_automata.scripts.modules

/**
 * How the log reads that the engine alone answers (bond, NP change turns, gift box count; issue #811 step 3b)
 * write an unknown: the engine's reason, the text it recognised when there is one, and what went wrong for an engine
 * error. A read whose engine was not asked is [unavailable], with the engine's own reason.
 */
internal object EngineUnknownReason {
    fun unavailable(why: String) = "Unavailable: $why"

    fun refused(reason: Enum<*>, text: String, detail: String?): String = buildString {
        append(reason.name)
        if (text.isNotEmpty()) append(" text='").append(text).append('\'')
        if (detail != null) append(": ").append(detail)
    }
}
