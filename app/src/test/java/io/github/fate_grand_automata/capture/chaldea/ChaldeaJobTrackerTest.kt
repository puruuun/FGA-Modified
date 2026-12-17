package io.github.fate_grand_automata.capture.chaldea

import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncSession
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChaldeaJobTrackerTest {
    private var closes = 0

    private fun session(): ChaldeaSyncSession = Proxy.newProxyInstance(
        javaClass.classLoader,
        arrayOf(ChaldeaSyncSession::class.java),
    ) { _, method, _ ->
        if (method.name == "close") closes++
        null
    } as ChaldeaSyncSession

    @BeforeTest fun reset() = ChaldeaJobTracker.resetForTest()

    @AfterTest fun clean() = ChaldeaJobTracker.resetForTest()

    @Test fun `an open Chaldea session counts as a running sync job until it is closed`() {
        val first = ChaldeaJobTracker.track(session())!!
        val second = ChaldeaJobTracker.track(session())!!
        assertTrue(ChaldeaJobTracker.active.value)
        first.close()
        assertTrue(ChaldeaJobTracker.active.value)
        second.close()
        assertFalse(ChaldeaJobTracker.active.value)
        assertEquals(2, closes)
    }

    @Test fun `closing a session twice does not end another job`() {
        val first = ChaldeaJobTracker.track(session())!!
        ChaldeaJobTracker.track(session())!!
        first.close()
        first.close()
        assertTrue(ChaldeaJobTracker.active.value)
    }

    @Test fun `a session that could not open is no job`() {
        assertNull(ChaldeaJobTracker.track(null))
        assertFalse(ChaldeaJobTracker.active.value)
    }
}
