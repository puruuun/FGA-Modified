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
        val leftReads = mutableListOf<Int>()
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
                        "ABC"[FieldSlot.list.indexOfFirst { loc.servantHpRight(it) == region }] in current.right
                    }

                    images[Images.ServantHpLeft] -> {
                        assertEquals(0.80, arg<Double>(3))
                        val index = FieldSlot.list.indexOfFirst { loc.servantHpLeft(it) == region }
                        leftReads += index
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
        assertTrue(f.leftReads.isEmpty())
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
                assertEquals(listOf(1), f.leftReads)
                assertEquals(1, f.waits)
                assertEquals(1, f.freshRequests)
                assertEquals(TeamSlot.B, f.tracker.deployed[FieldSlot.B])
                f.swap()
                assertEquals(TeamSlot.D, f.tracker.deployed[FieldSlot.A])
            }
        }
    }

    @Test
    fun rightOnRetryOverridesAnObscuredFirstFrame() = Fixture().use { f ->
        f.turn(Frame("AC", "B"), Frame())
        assertEquals(listOf(1), f.leftReads)
        assertEquals(1, f.freshRequests)
        assertEquals(TeamSlot.B, f.tracker.deployed[FieldSlot.B])
    }

    @Test
    fun aSingleOccupiedSlotUsesTheMiddleTarget() = Fixture().use { f ->
        f.turn(Frame("C"), Frame("C"))
        f.targetA()
        assertEquals(listOf(1520), f.taps)
        assertEquals(setOf(FieldSlot.C), f.tracker.deployed.keys)
    }

    @Test
    fun repeatedLeftMarkerProtectsOnlyItsOwnSlot() = Fixture().use { f ->
        f.turn(Frame("A", "B"), Frame("A", "B"))
        assertEquals(listOf(1, 2, 1, 2), f.leftReads)
        assertEquals(setOf(FieldSlot.A, FieldSlot.B), f.tracker.deployed.keys)
        f.targetA()
        assertEquals(listOf(1176), f.taps)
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

    private fun assertContinuesWithInitialSlots(first: Frame, second: Frame?) = Fixture().use { f ->
        val initial = f.tracker.deployed.toMap()
        f.turn(first, second)
        assertEquals(initial, f.tracker.deployed)
        assertTrue(f.tracker.checkImages.isEmpty())
        assertEquals(1, f.waits)
        assertEquals(1, f.freshRequests)
        f.targetA()
        assertEquals(listOf(831), f.taps)
        f.swap()
        assertEquals(TeamSlot.D, f.tracker.deployed[FieldSlot.A])
    }

    @Test
    fun oneSidedOrMovingGapsCannotChangeTheLineup() {
        assertContinuesWithInitialSlots(Frame("AC", "B"), Frame("AC"))
        assertContinuesWithInitialSlots(Frame("AC"), Frame("AC", "B"))
        assertContinuesWithInitialSlots(Frame("AC"), Frame("AB"))
    }

    @Test
    fun attackMustBeVisibleToConfirmAnAbsence() {
        assertContinuesWithInitialSlots(Frame("AC"), Frame(attack = false))
        assertContinuesWithInitialSlots(Frame("AC", attack = false), Frame("AC"))
        assertContinuesWithInitialSlots(Frame(attack = false), Frame(attack = false))
    }

    @Test
    fun missingRetryCannotCountAsConfirmation() = assertContinuesWithInitialSlots(Frame("AC"), null)

    @Test
    fun twoObscuredFramesCannotConfirmAnEmptyField() = assertContinuesWithInitialSlots(Frame(""), Frame(""))

    @Test
    fun lastConfirmedTargetsSurviveAmbiguousTurnsUntilTheFieldIsReadableAgain() {
        for (server in listOf(GameServer.Kr, GameServer.Jp.Original)) {
            Fixture(server).use { f ->
                f.turn(Frame("AC"), Frame("AC"))
                f.turn(Frame("AC"), Frame("AC", "B"))
                f.targetA()
                f.turn(Frame("AC"))
                f.targetA()
                assertEquals(setOf(FieldSlot.A, FieldSlot.C), f.tracker.deployed.keys)
                f.turn(Frame("C"), Frame("C"))
                f.turn(Frame(""), Frame(""))
                f.targetA()
                f.turn(Frame())
                f.targetA()
                assertEquals(listOf(1176, 1176, 1520, 831), f.taps)
                assertEquals(TeamSlot.C, f.tracker.deployed[FieldSlot.C])
                assertEquals(TeamSlot.Unknown, f.tracker.deployed[FieldSlot.B])
            }
        }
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
    fun invalidInitialAttackCanRecoverOnlyWithAllThreeRightMarkers() = Fixture().use { f ->
        f.turn(Frame(attack = false), Frame())
        assertEquals(1, f.freshRequests)
        assertEquals(3, f.tracker.deployed.size)
    }

    @Test
    fun uncertainOrderChangeCannotConsumeReserve() = Fixture().use { f ->
        f.turn(Frame())
        f.swap(Frame("BC"), Frame("BC", "A"))
        assertEquals(TeamSlot.A, f.tracker.deployed[FieldSlot.A])
        f.targetA()
        f.swap(Frame("BC"), Frame("BC"))
        assertEquals(TeamSlot.A, f.tracker.deployed[FieldSlot.A])
        f.targetA()
        assertEquals(listOf(831, 831), f.taps)
        f.swap(Frame("BC"), Frame())
        assertEquals(TeamSlot.D, f.tracker.deployed[FieldSlot.A])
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
                assertTrue(f.leftReads.isEmpty())
            }
        }
    }
}
