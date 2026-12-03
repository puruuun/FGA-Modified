package io.github.fate_grand_automata.runner

import io.github.fate_grand_automata.scripts.supportSelection.NoSupportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests the [RunEngines] helper on its own. [ScriptManager]'s call sites (which paths call
 * `releaseEngines` and when) are not covered here.
 */
class RunEnginesTest {
    /** [closeGate] stands for the engine's close waiting for a read that is still running. */
    private class FakeEngine(
        val log: MutableList<String>,
        val name: String,
        val throwOnClose: Boolean = false,
        val closeGate: CountDownLatch? = null,
    ) : SupportScoreEngine by NoSupportScoreEngine {
        val closing = CountDownLatch(1)

        override fun close() {
            log += "engine $name closed"
            closing.countDown()
            closeGate?.await(10, TimeUnit.SECONDS)
            if (throwOnClose) error("close failed")
        }
    }

    private val log: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val engines = RunEngines()

    private fun start(name: String, failing: Boolean = false) =
        engines.attach(FakeEngine(log, name, failing))

    @Test fun `releasing twice closes the engine once`() {
        start("a")
        engines.release()
        engines.release()
        assertEquals(listOf("engine a closed"), log)
    }

    @Test fun `a new run releases what the last one left`() {
        start("a")
        start("b")
        assertEquals(listOf("engine a closed"), log)
        engines.release()
        assertEquals(listOf("engine a closed", "engine b closed"), log)
    }

    @Test fun `a failing close is logged and does not stop the next run`() {
        start("a", failing = true)
        engines.release()
        start("b")
        engines.release()
        assertEquals(listOf("engine a closed", "engine b closed"), log)
    }

    @Test fun `a close that blocks does not hold up another release or attach`() {
        val gate = CountDownLatch(1)
        val slow = FakeEngine(log, "a", closeGate = gate)
        engines.attach(slow)
        val first = thread { engines.release() }
        assertTrue(slow.closing.await(10, TimeUnit.SECONDS))

        val second = thread { engines.release() }
        second.join(5_000)
        assertFalse(second.isAlive, "a second release waited for the first one's close")
        val attach = thread { engines.attach(FakeEngine(log, "b")) }
        attach.join(5_000)
        assertFalse(attach.isAlive, "an attach waited for the first release's close")
        assertTrue(first.isAlive)

        gate.countDown()
        first.join(10_000)
        assertFalse(first.isAlive)
        engines.release()
        assertEquals(1, log.count { it == "engine a closed" })
        assertEquals(1, log.count { it == "engine b closed" })
    }
}
