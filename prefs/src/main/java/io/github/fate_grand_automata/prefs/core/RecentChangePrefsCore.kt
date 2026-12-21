package io.github.fate_grand_automata.prefs.core

class RecentChangePrefsCore(maker: PrefMaker) {
    val periodDays = maker.int("home_recent_change_days", DEFAULT)
    val items = maker.string("home_recent_change_items", "")
    val eventServer = maker.string("home_events_server", EVENT_SERVER_DEFAULT)

    companion object {
        const val DEFAULT = 7
        val choices = listOf(1, 7, 30)
        fun normalize(value: Int) = value.takeIf { it in choices } ?: DEFAULT

        const val EVENT_SERVER_KR = "KR"
        const val EVENT_SERVER_JP = "JP"
        const val EVENT_SERVER_BOTH = "BOTH"
        const val EVENT_SERVER_DEFAULT = EVENT_SERVER_KR
        val eventServerChoices = listOf(EVENT_SERVER_KR, EVENT_SERVER_JP, EVENT_SERVER_BOTH)
        fun normalizeEventServer(value: String) = value.takeIf { it in eventServerChoices } ?: EVENT_SERVER_DEFAULT
        fun eventServers(value: String): List<String> = when (normalizeEventServer(value)) {
            EVENT_SERVER_JP -> listOf(EVENT_SERVER_JP)
            EVENT_SERVER_BOTH -> listOf(EVENT_SERVER_KR, EVENT_SERVER_JP)
            else -> listOf(EVENT_SERVER_KR)
        }

        private const val EMPTY_MARK = "-"

        fun decodeItems(raw: String): List<String>? = when {
            raw.isBlank() -> null
            raw == EMPTY_MARK -> emptyList()
            else -> raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }

        fun encodeItems(keys: List<String>): String = keys.distinct().joinToString(",").ifEmpty { EMPTY_MARK }
    }
}
