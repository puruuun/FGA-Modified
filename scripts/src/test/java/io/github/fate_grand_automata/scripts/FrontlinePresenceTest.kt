package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.AttackScreenLocations
import io.github.fate_grand_automata.scripts.locations.BattleScreenLocations
import io.github.fate_grand_automata.scripts.locations.MasterLocations
import io.github.fate_grand_automata.scripts.locations.ScriptAreaTransforms
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.OrderChangeMember
import io.github.fate_grand_automata.scripts.models.ServantTarget
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.CardParser
import io.github.fate_grand_automata.scripts.modules.Caster
import io.github.fate_grand_automata.scripts.modules.ServantTracker
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.RealScale
import io.github.lib_automata.RealTransformer
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.github.lib_automata.Size
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class FrontlinePresenceTest {
    private class Frame(val right: String = "ABC", val left: String = "", val attack: Boolean = true)

    private class Fixture(server: GameServer = GameServer.Kr) : AutoCloseable {
        private val api = mockk<IFgoAutomataApi>(relaxed = true)
        private val area = FgoGameAreaManager(Size(3040, 1904)) { Location() }
        private val scale = RealScale(area)
        private val transform = RealTransformer(area, scale)
        private val images = mutableMapOf<Images, Pattern>()
        private var reading = false
        private var current = Frame()
        private val state = BattleState()
        var retry: Frame? = null
        var waits = 0
        val reads = mutableListOf<String>()
        val taps = mutableListOf<Int>()
        var freshRequests = 0
        val tracker: ServantTracker

        init {
            every { api.prefs.gameServer } returns server
            every { api.images[any(), any()] } answers { images.getOrPut(firstArg()) { mockk(relaxed = true) } }
            val transforms = ScriptAreaTransforms(api.prefs, scale, area, mockk(relaxed = true))
            every { api.locations.attack } returns AttackScreenLocations(transforms)
            val loc = BattleScreenLocations(transforms, MasterLocations(transforms, api.images, api, api.messages))
            every { api.locations.battle } returns loc
            every { api.useSameSnapIn<Any?>(any()) } answers { snapshot(firstArg()) }
            every { api.useFreshSnapIn<Any?>(any()) } answers {
                freshRequests++
                retry?.let {
                    current = it
                    snapshot(firstArg())
                }
            }
            every { with(api) { 200.milliseconds.wait(true) } } answers {
                check(!reading)
                waits++
            }
            every { with(api) { any<Location>().click(any()) } } answers {
                check(!reading)
                taps += transform.toScreen(firstArg<Location>()).x
            }
            every { with(api) { any<Region>().getPattern(any()) } } answers { mockk(relaxed = true) }
            every { with(api) { any<Region>().contains(any<Pattern>()) } } answers {
                secondArg<Pattern>() != images[Images.ServantCheckSupport]
            }
            every { with(api) { any<Region>().exists(any(), any(), any()) } } answers {
                val region = firstArg<Region>()
                val image = secondArg<Pattern>()
                val slot = FieldSlot.list.indexOfFirst { loc.servantPresentRegion(it) == region }
                if (slot >= 0) {
                    assertEquals(images[Images.ServantExist], image)
                    return@answers "ABC"[slot] in current.right
                }
                check(reading)
                when (image) {
                    images[Images.BattleScreen] -> {
                        assertEquals(loc.screenCheckRegion, region)
                        current.attack
                    }

                    images[Images.ServantExist] -> {
                        assertEquals(0.70, arg<Double>(3))
                        val index = FieldSlot.list.indexOfFirst { loc.servantHpRight(it) == region }
                        reads += "R$index"
                        "ABC"[index] in current.right
                    }

                    images[Images.ServantHpLeft] -> {
                        assertEquals(0.70, arg<Double>(3))
                        val index = FieldSlot.list.indexOfFirst { loc.servantHpLeft(it) == region }
                        reads += "L$index"
                        "ABC"[index] in current.left
                    }

                    else -> error("Unexpected read $region")
                }
            }
            tracker = ServantTracker(api, FaceCardCheckPolicyTest.config())
        }

        private fun snapshot(read: () -> Any?): Any? {
            check(!reading)
            reading = true
            return try {
                read()
            } finally {
                reading = false
            }
        }

        fun turn(first: Frame, second: Frame? = null) {
            current = first
            retry = second
            tracker.beginTurn()
        }

        fun targetA() = Caster(api, state, tracker).selectSkillTarget(ServantTarget.A)

        fun cancelDuringRetry() {
            every { with(api) { 200.milliseconds.wait(true) } } throws ScriptAbortException()
        }

        fun unassignedCards() = CardParser(api, tracker, mockk(relaxed = true), mockk()).parse()

        fun swap(first: Frame = Frame(), second: Frame? = null) {
            current = first
            retry = second
            tracker.orderChanged(OrderChangeMember.Starting.A, OrderChangeMember.Sub.A)
        }

        override fun close() {
            tracker.close()
            state.close()
        }
    }

    @Test
    fun normalTurnUsesOnlyRightMarkers() = Fixture().use { f ->
        f.turn(Frame())
        f.targetA()
        assertEquals(listOf(831), f.taps)
        assertEquals(0, f.waits)
        assertEquals(listOf("R0", "R1", "R2"), f.reads)
        assertEquals(0, f.freshRequests)
    }

    @Test
    fun sameTurnRecoveryPreservesBacklineAndBothTargetTaps() {
        for (server in listOf(GameServer.Kr, GameServer.Jp.Original)) {
            Fixture(server).use { f ->
                f.turn(Frame("AC"), Frame())
                f.targetA()
                f.targetA()
                assertEquals(listOf(831, 831), f.taps)
                assertEquals(listOf("R0", "R1", "R2", "L1", "R1"), f.reads)
                assertEquals(1, f.waits)
                assertEquals(1, f.freshRequests)
                assertEquals(TeamSlot.B, f.tracker.deployed[FieldSlot.B])
                f.swap()
                assertEquals(TeamSlot.D, f.tracker.deployed[FieldSlot.A])
            }
        }
    }

    @Test
    fun leftOnFirstFrameRestoresThreeWithoutWaiting() = Fixture().use { f ->
        f.turn(Frame("AC", "B"))
        assertEquals(listOf("R0", "R1", "R2", "L1"), f.reads)
        assertEquals(0, f.waits)
        assertEquals(0, f.freshRequests)
        assertEquals(TeamSlot.B, f.tracker.deployed[FieldSlot.B])
    }

    @Test
    fun retryOnlyChecksUnresolvedSlotsAndAcceptsEitherEdge() = Fixture().use { f ->
        f.turn(Frame("A", "B"), Frame("", "C"))
        assertEquals(listOf("R0", "R1", "R2", "L1", "L2", "R2", "L2"), f.reads)
        assertEquals(1, f.waits)
        assertEquals(1, f.freshRequests)
        assertEquals(FieldSlot.list.toSet(), f.tracker.deployed.keys)
    }

    @Test
    fun aSingleOccupiedSlotUsesTheMiddleTarget() = Fixture().use { f ->
        f.turn(Frame("C"), Frame("C"))
        f.targetA()
        assertEquals(listOf(1520), f.taps)
        assertEquals(setOf(FieldSlot.C), f.tracker.deployed.keys)
    }

    @Test
    fun confirmedGapChangesTargetsButCanRecoverNextWaveWithoutInventingIdentity() =
        Fixture(GameServer.Jp.Original).use { f ->
            f.turn(Frame("AC"), Frame("AC"))
            f.targetA()
            assertEquals(setOf(FieldSlot.A, FieldSlot.C), f.tracker.deployed.keys)
            f.turn(Frame())
            f.targetA()
            assertEquals(listOf(1176, 831), f.taps)
            assertEquals(TeamSlot.Unknown, f.tracker.deployed[FieldSlot.B])
            assertEquals(FieldSlot.A, f.tracker.cardOwnerSlot(TeamSlot.A))
            assertEquals(FieldSlot.C, f.tracker.cardOwnerSlot(TeamSlot.C))
            val cards = f.unassignedCards()
            assertEquals(5, cards.size)
            assertTrue(cards.all { it.servant == TeamSlot.Unknown })
            assertEquals(List<FieldSlot?>(5) { null }, cards.map { it.fieldSlot })
            f.tracker.nextRun()
            assertEquals(TeamSlot.B, f.tracker.deployed[FieldSlot.B])
        }

    @Test
    fun noFreshFrameOrMissingAttackUsesOnlyTheFirstReading() {
        for (retry in listOf(null, Frame(attack = false))) {
            Fixture().use { f ->
                f.turn(Frame("A", "C"), retry)
                assertEquals(listOf("R0", "R1", "R2", "L1", "L2"), f.reads)
                assertEquals(setOf(FieldSlot.A, FieldSlot.C), f.tracker.deployed.keys)
                assertEquals(1, f.freshRequests)
                f.targetA()
                f.turn(Frame())
                f.targetA()
                assertEquals(listOf(1176, 831), f.taps)
            }
        }
    }

    @Test
    fun missingSlotDuringTransformationDoesNotInterruptTargetSelection() = Fixture().use { f ->
        f.turn(Frame("AC"))
        f.tracker.servantTransformed(FieldSlot.B)
        f.targetA()
        assertEquals(listOf(1176), f.taps)
    }

    @Test
    fun emptyFieldIsNotAScriptExit() = Fixture().use { f ->
        f.turn(Frame(""), Frame(""))
        assertTrue(f.tracker.deployed.isEmpty())
        assertEquals(1, f.freshRequests)
        f.turn(Frame())
        assertEquals(3, f.tracker.deployed.size)
    }

    @Test
    fun manualAbortDuringRetryStillStopsTheTurn() = Fixture().use { f ->
        f.cancelDuringRetry()
        assertFailsWith<ScriptAbortException> { f.turn(Frame("AC"), Frame()) }
        assertEquals(0, f.freshRequests)
        assertTrue(f.tracker.checkImages.isEmpty())
        assertTrue(f.taps.isEmpty())
    }

    @Test
    fun framesWithoutAttackDoNotChangeTheLineup() = Fixture().use { f ->
        f.turn(Frame("C"), Frame("C"))
        f.turn(Frame(attack = false), Frame(attack = false))
        assertEquals(setOf(FieldSlot.C), f.tracker.deployed.keys)
        f.turn(Frame(attack = false), Frame("AC", "B"))
        assertEquals(3, f.tracker.deployed.size)
    }

    @Test
    fun orderChangeOnlyChecksTheSwappedSlot() = Fixture().use { f ->
        f.turn(Frame())
        f.reads.clear()
        f.swap(Frame("", "A"))
        assertEquals(listOf("R0", "L0"), f.reads)
        assertEquals(0, f.waits)
        assertEquals(TeamSlot.D, f.tracker.deployed[FieldSlot.A])
        assertEquals(TeamSlot.B, f.tracker.deployed[FieldSlot.B])
    }

    @Test
    fun upstreamServersUseOriginalCheck() {
        for (server in listOf(
            GameServer.En.Original,
            GameServer.En.BetterFGO,
            GameServer.Jp.BetterFGO,
            GameServer.Cn,
            GameServer.Tw,
        )) {
            Fixture(server).use { f ->
                f.turn(Frame("AC"))
                assertEquals(2, f.tracker.deployed.size)
                assertEquals(0, f.freshRequests)
                assertTrue(f.reads.isEmpty())
            }
        }
    }
}
