package io.github.fate_grand_automata.util

import android.util.Log
import io.github.fate_grand_automata.scripts.ScriptLog
import timber.log.Timber
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Issue #811: the NP level condition line, with the reason of a row without a level, reaches beta and release logs. */
class SupportLogPolicyTest {
    private class Capture : Timber.Tree() {
        val lines = mutableListOf<Triple<Int, String?, String>>()
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            lines += Triple(priority, tag, message)
        }
    }

    private val capture = Capture().also { Timber.plant(it) }

    @AfterTest fun uproot() = Timber.uproot(capture)

    @Test fun `the NP level line is kept at INFO in every build, with its reason`() {
        logSupportNpLevel(ScriptLog.SupportNpLevel(3, null, false, "fast=LowConfidence recovery=Format"))
        val (priority, tag, message) = capture.lines.single()
        assertEquals(Log.INFO, priority)
        assertEquals(SUPPORT_SCORE_TAG, tag)
        assertEquals("Support NP: unreadable, minimum: 3, matched: false, unknown: fast=LowConfidence recovery=Format", message)
        for (beta in listOf(false, true)) assertTrue(isFgaLoggable(tag, priority, debug = false, beta = beta))
    }
}
