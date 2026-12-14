package io.github.fate_grand_automata.scripts.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EventListingTest {
    private val may20 = 1795143600L
    private val dec14 = 1797184800L
    private val day = 86400L

    private fun event(id: Int, started: Long, ended: Long, type: String = "eventQuest", wars: List<Int> = listOf(1)) =
        BasicEvent(id, "e$id", type, started, ended, wars)

    @Test
    fun krAtTheFirstFixedTimeRunsOnly80534() {
        val r = EventListing.running(EventInfoFixtures.list("KR"), may20)
        assertEquals(listOf(80534), r.running.map { it.id })
        assertNull(r.next)
    }

    @Test
    fun jpAtTheFirstFixedTimeRunsOnly80639() {
        val r = EventListing.running(EventInfoFixtures.list("JP"), may20)
        assertEquals(listOf(80639), r.running.map { it.id })
        assertNull(r.next)
    }

    @Test
    fun nothingRunsAtTheSecondFixedTimeAndThereIsNoNextEvent() {
        for (server in listOf("KR", "JP")) {
            val r = EventListing.running(EventInfoFixtures.list(server), dec14)
            assertEquals(emptyList(), r.running, server)
            assertNull(r.next, server)
        }
    }

    @Test
    fun anEventOfAnotherTypeNeverRuns() {
        val r = EventListing.running(listOf(event(1, 0, 100, type = "questCampaign")), 50)
        assertEquals(emptyList(), r.running)
    }

    @Test
    fun anEventWithoutWarsNeverRuns() {
        val r = EventListing.running(listOf(event(1, 0, 100, wars = emptyList())), 50)
        assertEquals(emptyList(), r.running)
    }

    @Test
    fun anEventLongerThanAYearNeverRuns() {
        val r = EventListing.running(listOf(event(1, 0, 365 * day)), 50)
        assertEquals(emptyList(), r.running)
    }

    @Test
    fun anEventShorterThanAYearRuns() {
        val r = EventListing.running(listOf(event(1, 0, 365 * day - 1)), 50)
        assertEquals(listOf(1), r.running.map { it.id })
    }

    @Test
    fun runningIsHalfOpenAtTheEnd() {
        val events = listOf(event(1, 10, 100))
        assertEquals(listOf(1), EventListing.running(events, 10).running.map { it.id })
        assertEquals(emptyList(), EventListing.running(events, 100).running)
    }

    @Test
    fun theNextEventIsTheEarliestUpcomingQualifyingOne() {
        val events = listOf(
            event(1, 500, 600),
            event(2, 300, 400),
            event(3, 200, 250, type = "questCampaign"),
            event(4, 250, 260, wars = emptyList()),
            event(5, 220, 220 + 400 * day),
        )
        assertEquals(2, EventListing.running(events, 100).next?.id)
    }

    @Test
    fun anEventThatHasStartedIsNotTheNextEvent() {
        val events = listOf(event(1, 100, 200))
        assertNull(EventListing.running(events, 100).next)
    }

    @Test
    fun koreanShowsKrFirstAndJapaneseShowsJp() {
        assertEquals(listOf("KR"), EventListing.serversToShow("ko", emptyList()))
        assertEquals(listOf("JP"), EventListing.serversToShow("ja", emptyList()))
    }

    @Test
    fun otherLanguagesShowJp() {
        assertEquals(listOf("JP"), EventListing.serversToShow("en", emptyList()))
        assertEquals(listOf("JP"), EventListing.serversToShow("de", emptyList()))
    }

    @Test
    fun accountServersAreAddedWithoutDuplicates() {
        assertEquals(listOf("KR", "JP"), EventListing.serversToShow("ko", listOf("KR", "JP", "KR")))
        assertEquals(listOf("JP", "KR"), EventListing.serversToShow("en", listOf("KR", "JP")))
    }

    @Test
    fun unsupportedAccountServersAreLeftOut() {
        assertEquals(listOf("KR"), EventListing.serversToShow("ko", listOf("CN", "TW")))
    }

    @Test
    fun unreadableListIsNull() {
        assertNull(EventListing.parse("{}"))
        assertNull(EventListing.parse("not json"))
    }
}
