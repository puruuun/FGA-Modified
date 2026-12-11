package io.github.fate_grand_automata

import android.util.Log
import io.github.fate_grand_automata.util.FP_SELL_TAG
import io.github.fate_grand_automata.util.SKILL_LEVEL_TAG
import io.github.fate_grand_automata.util.WEEKLY_ROUTE_TAG
import io.github.fate_grand_automata.util.isFgaLoggable
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SkillLevelLogPolicyTest {
    @Test fun `skill level info is loggable in the non debug CI and beta policy`() {
        assertFalse(BuildConfig.DEBUG)
        assertTrue(isFgaLoggable(SKILL_LEVEL_TAG, Log.INFO, debug = false))
        assertFalse(isFgaLoggable(SKILL_LEVEL_TAG, Log.DEBUG, debug = false))
    }

    @Test fun `weekly route info is loggable in the non debug policy`() {
        assertTrue(isFgaLoggable(WEEKLY_ROUTE_TAG, Log.INFO, debug = false))
        assertFalse(isFgaLoggable(WEEKLY_ROUTE_TAG, Log.DEBUG, debug = false))
    }

    @Test fun `direct cards fallback info survives non debug beta logging without enabling debug noise`() {
        assertFalse(BuildConfig.DEBUG)
        for (beta in listOf(false, true)) {
            assertTrue(isFgaLoggable("FGA.DirectCards", Log.INFO, debug = false, beta = beta))
            assertFalse(isFgaLoggable("FGA.DirectCards", Log.DEBUG, debug = false, beta = beta))
            assertFalse(isFgaLoggable("Other", Log.INFO, debug = false, beta = beta))
        }
    }

    @Test fun `the existing tag allowlist and warning policy remain unchanged`() {
        assertTrue(isFgaLoggable(FP_SELL_TAG, Log.INFO, debug = false))
        assertTrue(isFgaLoggable("FGA.SupportScore", Log.INFO, debug = false))
        assertFalse(isFgaLoggable("Other", Log.INFO, debug = false))
        assertFalse(isFgaLoggable(null, Log.INFO, debug = false))
        assertTrue(isFgaLoggable("Other", Log.WARN, debug = false))
    }

    @Test fun `debug builds retain all logs`() {
        assertTrue(isFgaLoggable("Other", Log.DEBUG, debug = true))
    }
}
