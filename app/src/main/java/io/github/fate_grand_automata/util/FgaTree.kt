package io.github.fate_grand_automata.util

import io.github.fate_grand_automata.BuildConfig
import timber.log.Timber

class FgaTree : Timber.DebugTree() {
    override fun isLoggable(tag: String?, priority: Int): Boolean = isFgaLoggable(
        tag,
        priority,
        BuildConfig.DEBUG,
        BuildConfig.BUILD_TYPE in setOf("beta", "deviceTest"),
    )
}
