package io.github.fate_grand_automata.ui.prefs

import android.content.res.Resources
import java.util.Locale

fun resolveApplicationLanguage(locale: Locale): String = when (locale.language) {
    "ko", "ja", "vi" -> locale.language

    "zh" -> when (locale.script) {
        "Hans" -> "zh-CN"

        "Hant" -> "zh-TW"

        else -> when (locale.country) {
            "CN", "SG" -> "zh-CN"
            "TW", "HK", "MO" -> "zh-TW"
            else -> "en"
        }
    }

    else -> "en"
}

fun systemApplicationLanguage(): String =
    Resources.getSystem().configuration.locales[0]?.let(::resolveApplicationLanguage) ?: "en"
