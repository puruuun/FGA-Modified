package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IScriptMessages
import io.github.fate_grand_automata.scripts.ScriptNotify
import io.github.fate_grand_automata.scripts.enums.SupportClass
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class SupportScreenRefresherTest {
    /** A loaded support list whose refresh icon answers from [availability], the last answer repeating. */
    private class PollingScreen(private val availability: List<Boolean>) : SupportScreen {
        val events = mutableListOf<String>()
        val delays = mutableListOf<Duration>()
        var refreshedAt: TimeSource.Monotonic.ValueTimeMark? = null
        private var checks = 0

        override fun refreshAvailable(): Boolean {
            events += "check"
            return availability[minOf(checks++, availability.lastIndex)]
        }

        override fun delay(duration: Duration) {
            events += "delay"
            delays += duration
            Thread.sleep(duration.inWholeMilliseconds)
        }

        override fun refresh() {
            events += "refresh"
            refreshedAt = TimeSource.Monotonic.markNow()
        }

        override fun scrollDown() = Unit
        override fun scrollToTop() = Unit
        override fun click(supportClass: SupportClass) = Unit
        override fun isAnyDialogOpen() = false
        override fun noSupportsPresent() = false
        override fun someSupportsPresent() = true
        override fun isListLoaded() = true
    }

    private val notifications = mutableListOf<ScriptNotify>()
    private val messages = mockk<IScriptMessages>().apply {
        every { notify(any()) } answers { notifications += firstArg<ScriptNotify>() }
    }

    private fun refresher(screen: SupportScreen): SupportScreenRefresher {
        val connectionRetry = mockk<ConnectionRetry>()
        every { connectionRetry.needsToRetry() } returns false
        val prefs = mockk<ISupportPreferences>()
        every { prefs.supportClass } returns SupportClass.None
        return SupportScreenRefresher(screen, messages, connectionRetry, SupportClassPicker(screen, prefs))
    }

    @Test
    fun `first refresh of a run does not wait for the icon`() {
        val screen = PollingScreen(listOf(false))

        refresher(screen).refreshSupportList()

        assertEquals("refresh", screen.events.first())
        assertTrue(notifications.isEmpty())
    }

    @Test
    fun `refreshes at once when the icon is already shown`() {
        val screen = PollingScreen(listOf(true))
        val refresher = refresher(screen)
        refresher.waitForSupportScreenToLoad()

        refresher.refreshSupportList()

        assertEquals(listOf("check", "refresh"), screen.events)
        assertTrue(notifications.isEmpty())
    }

    @Test
    fun `polls every half second until the icon shows`() {
        val screen = PollingScreen(listOf(false, false, false, true))
        val refresher = refresher(screen)
        refresher.waitForSupportScreenToLoad()

        refresher.refreshSupportList()

        assertEquals(
            listOf("check", "check", "delay", "check", "delay", "check", "refresh"),
            screen.events
        )
        assertEquals(List(2) { 0.5.seconds }, screen.delays)
        val notice = notifications.single() as ScriptNotify.SupportListUpdatingIn
        assertTrue(notice.time > 9.seconds && notice.time <= 10.seconds, "${notice.time}")
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    fun `refreshes after the ten second bound when the icon never shows`() {
        val screen = PollingScreen(listOf(false))
        val refresher = refresher(screen)
        refresher.waitForSupportScreenToLoad()
        val loaded = TimeSource.Monotonic.markNow()

        refresher.refreshSupportList()

        val waited = screen.refreshedAt!! - loaded
        assertTrue(waited >= 9.9.seconds && waited < 12.seconds, "$waited")
        assertEquals(1, screen.events.count { it == "refresh" })
        assertTrue(screen.delays.all { it == 0.5.seconds })
    }
}
