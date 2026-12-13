package io.github.fate_grand_automata.util

import android.util.Log
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BondLogPolicyTest {
    @Test fun `Grand CE evidence is emitted only in beta and deviceTest`() {
        for (debug in listOf(false, true)) {
            assertFalse(isFgaLoggable(SUPPORT_CE_TAG, Log.INFO, debug, beta = false))
            assertFalse(isFgaLoggable(SUPPORT_CE_TAG, Log.WARN, debug, beta = false))
            assertFalse(isFgaLoggable(SUPPORT_CE_TAG, Log.DEBUG, debug, beta = true))
            assertTrue(isFgaLoggable(SUPPORT_CE_TAG, Log.INFO, debug, beta = true))
        }
    }

    @Test fun `face card grouping evidence is emitted only in beta at INFO or higher`() {
        for (debug in listOf(false, true)) {
            assertFalse(isFgaLoggable(FACE_CARDS_TAG, Log.INFO, debug, beta = false))
            assertFalse(isFgaLoggable(FACE_CARDS_TAG, Log.DEBUG, debug, beta = true))
            assertTrue(isFgaLoggable(FACE_CARDS_TAG, Log.INFO, debug, beta = true))
        }
    }

    @Test fun `an NP card type read that matched nothing is a face card WARN that every build logs`() {
        for (debug in listOf(false, true)) {
            for (beta in listOf(false, true)) {
                assertTrue(isFgaLoggable(FACE_CARDS_TAG, Log.WARN, debug, beta), "debug=$debug beta=$beta")
                assertTrue(isFgaLoggable(FACE_CARDS_TAG, Log.ERROR, debug, beta), "debug=$debug beta=$beta")
            }
        }
    }

    @Test fun `a skipped gift box card is logged at INFO in every build`() {
        for (debug in listOf(false, true)) {
            for (beta in listOf(false, true)) {
                assertTrue(isFgaLoggable(GIFT_BOX_TAG, Log.INFO, debug, beta), "debug=$debug beta=$beta")
            }
        }
        assertFalse(isFgaLoggable(GIFT_BOX_TAG, Log.DEBUG, debug = false, beta = true))
    }

    @Test fun `bond evidence is emitted only in beta at INFO or higher`() {
        for (debug in listOf(false, true)) {
            assertFalse(isFgaLoggable(BOND_TAG, Log.INFO, debug, beta = false))
            assertFalse(isFgaLoggable(BOND_TAG, Log.WARN, debug, beta = false))
            assertFalse(isFgaLoggable(BOND_TAG, Log.DEBUG, debug, beta = true))
            assertTrue(isFgaLoggable(BOND_TAG, Log.INFO, debug, beta = true))
        }
    }
}
