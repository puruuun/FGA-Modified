package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.CommonRelease
import io.github.fate_grand_automata.scripts.event.CommonReleaseRow
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.Rel
import io.github.fate_grand_automata.scripts.event.StepNote
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommonReleaseTest {
    private fun row(group: Int, type: String = "questClear", id: Int = 1, num: Long = 0) =
        CommonReleaseRow(group, type, id, num)

    private fun eval(rows: List<CommonReleaseRow>, vararg results: Rel): Rel {
        val byRow = rows.zip(results).toMap()
        return CommonRelease.evaluate(rows) { byRow.getValue(it) }
    }

    private val a = row(0, id = 1)
    private val b = row(0, id = 2)
    private val c = row(1, id = 3)
    private val d = row(1, id = 4)

    @Test fun `rows of one group are ANDed`() {
        assertEquals(Rel.Met, eval(listOf(a, b), Rel.Met, Rel.Met))
        assertEquals(Rel.Unmet, eval(listOf(a, b), Rel.Met, Rel.Unmet))
        assertEquals(Rel.Unmet, eval(listOf(a, b), Rel.Unknown, Rel.Unmet))
        assertEquals(Rel.Unknown, eval(listOf(a, b), Rel.Met, Rel.Unknown))
    }

    @Test fun `groups are ORed`() {
        assertEquals(Rel.Met, eval(listOf(a, c), Rel.Unmet, Rel.Met))
        assertEquals(Rel.Met, eval(listOf(a, c), Rel.Met, Rel.Unmet))
        assertEquals(Rel.Unmet, eval(listOf(a, c), Rel.Unmet, Rel.Unmet))
        assertEquals(Rel.Unknown, eval(listOf(a, c), Rel.Unmet, Rel.Unknown))
        assertEquals(Rel.Met, eval(listOf(a, c), Rel.Unknown, Rel.Met))
    }

    @Test fun `a group meets only when all its rows meet and groups combine after that`() {
        val rows = listOf(a, b, c, d)
        assertEquals(Rel.Met, eval(rows, Rel.Met, Rel.Met, Rel.Unmet, Rel.Unmet))
        assertEquals(Rel.Unmet, eval(rows, Rel.Met, Rel.Unmet, Rel.Unmet, Rel.Met))
        assertEquals(Rel.Met, eval(rows, Rel.Met, Rel.Unmet, Rel.Met, Rel.Met))
        assertEquals(Rel.Unknown, eval(rows, Rel.Met, Rel.Unmet, Rel.Met, Rel.Unknown))
    }

    @Test fun `no rows evaluate to unknown`() {
        assertEquals(Rel.Unknown, CommonRelease.evaluate(emptyList()) { Rel.Met })
    }

    @Test fun `parse reads the rows of a common release file`() {
        val rows = checkNotNull(CommonRelease.parse(WalkFixtures.text("common-release-kr-94097711.json")))
        assertEquals(
            listOf(
                CommonReleaseRow(0, "questClear", 94097602, 0),
                CommonReleaseRow(0, "notQuestClearPhase", 94097624, 3),
                CommonReleaseRow(1, "questClear", 94097625, 0),
            ),
            rows,
        )
    }

    @Test fun `parse refuses an empty list and broken text`() {
        assertNull(CommonRelease.parse("[]"))
        assertNull(CommonRelease.parse("{"))
        assertNull(CommonRelease.parse("{\"a\":1}"))
    }

    private val input = WalkFixtures.input80476Common
    private val late = input.eventEnd - 1
    private val sections = input.war.free.filter { q -> q.releases.any { it.type == "commonRelease" } }
        .associate { q ->
            val rows = input.commonReleases.getValue(q.releases.first { it.type == "commonRelease" }.targetId)
            q.quest.id to rows.first { it.group == 0 && it.type == "questClear" }.condId
        }

    private fun clears(vararg ids: Int) = EventProgress(questClears = ids.associateWith { 1 })

    private fun open(progress: EventProgress?, i: WalkthroughInput = input) =
        WalkFixtures.openFree(i, progress, late).map { it.id }.toSet()

    private val allSections = input.war.oneTime.map { it.id }.filter { it != 94097624 && it != 94097625 }.toIntArray()

    @Test fun `thirteen free quests wait for a common release`() {
        assertEquals(13, sections.size)
        assertEquals(11, input.commonReleases.size)
    }

    @Test fun `a free quest is closed before its story section and open after it`() {
        for ((quest, section) in sections) {
            assertFalse(quest in open(clears()), "$quest before $section")
            assertTrue(quest in open(clears(section)), "$quest after $section")
        }
    }

    @Test fun `all thirteen are closed once section 17 reaches phase 3 and open again after the encore`() {
        val before = open(clears(*allSections, 94097624))
        sections.keys.forEach { assertFalse(it in before, "$it closed") }
        val after = open(clears(*allSections, 94097624, 94097625))
        sections.keys.forEach { assertTrue(it in after, "$it reopened") }
    }

    @Test fun `the account phase closes the quests from phase 3 of section 17`() {
        val base = allSections.associateWith { 1 }
        val two = open(EventProgress(questClears = base, questPhases = mapOf(94097624 to 2)))
        sections.keys.forEach { assertTrue(it in two, "$it at phase 2") }
        val three = open(EventProgress(questClears = base, questPhases = mapOf(94097624 to 3)))
        sections.keys.forEach { assertFalse(it in three, "$it at phase 3") }
    }

    private fun commonNotes(steps: List<WalkthroughStep>) = steps.flatMap { s ->
        when (s) {
            is WalkthroughStep.StoryClear -> s.notes
            is WalkthroughStep.FreeRuns -> s.notes
            is WalkthroughStep.AfterStory -> s.notes
            else -> emptyList()
        }
    }.filter { it == StepNote.CheckCondition("commonRelease") }

    @Test fun `the chart has no check condition mark when the files are present`() {
        val steps = Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkFixtures.fresh(input))
        assertTrue(commonNotes(steps).isEmpty())
    }

    @Test fun `the chart keeps the check condition mark when the files are missing`() {
        val bare = WalkFixtures.input80476
        val steps = Walkthrough.chart(bare, WalkthroughMode.TopFirst, WalkFixtures.fresh(bare))
        assertTrue(commonNotes(steps).isNotEmpty())
        val partial = input.copy(commonReleases = input.commonReleases - 94097720)
        val some = Walkthrough.chart(partial, WalkthroughMode.TopFirst, WalkFixtures.fresh(partial))
        assertTrue(commonNotes(some).isNotEmpty())
    }

    @Test fun `unverified quests are listed only while a file is missing`() {
        val progress = EventProgress()
        val done = Walkthrough.current(input, WalkthroughMode.TopFirst, progress, input.eventStart)
        assertTrue(done.unverified.isEmpty())
        val bare = Walkthrough.current(
            WalkFixtures.input80476,
            WalkthroughMode.TopFirst,
            progress,
            WalkFixtures.input80476.eventStart,
        )
        assertTrue(bare.unverified.isNotEmpty())
    }

    @Test fun `an unknown row type leaves the common release unknown, open and marked`() {
        val rows = listOf(row(0, "someNewType", 5))
        val odd = input.copy(commonReleases = input.commonReleases.mapValues { rows })
        assertTrue(sections.keys.all { it in open(clears(), odd) })
        val steps = Walkthrough.chart(odd, WalkthroughMode.TopFirst, WalkFixtures.fresh(odd))
        assertTrue(commonNotes(steps).isNotEmpty())
    }

    @Test fun `without account data the encore and section rows are judged from the simulation`() {
        val steps = Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkFixtures.fresh(input))
        val firstSeen = HashMap<Int, Int>()
        val storyAt = HashMap<Int, Int>()
        steps.forEachIndexed { i, s ->
            when (s) {
                is WalkthroughStep.StoryClear -> s.quests.forEach { storyAt.putIfAbsent(it.id, i) }
                is WalkthroughStep.FirstClears -> s.quests.forEach { firstSeen.putIfAbsent(it.id, i) }
                is WalkthroughStep.FreeRuns -> s.items.forEach { firstSeen.putIfAbsent(it.quest.id, i) }
                is WalkthroughStep.AfterStory -> s.items.forEach { firstSeen.putIfAbsent(it.quest.id, i) }
                else -> Unit
            }
        }
        for ((quest, section) in sections) {
            val seen = firstSeen[quest] ?: continue
            assertTrue(
                seen > storyAt.getValue(section),
                "$quest first used at $seen, section $section cleared at ${storyAt[section]}",
            )
        }
    }
}
