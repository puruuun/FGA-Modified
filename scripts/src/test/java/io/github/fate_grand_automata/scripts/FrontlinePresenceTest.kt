package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.BattleScreenLocations
import io.github.fate_grand_automata.scripts.locations.MasterLocations
import io.github.fate_grand_automata.scripts.locations.ScriptAreaTransforms
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.OrderChangeMember
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.modules.ServantTracker
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.RealScale
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration

class FrontlinePresenceTest {
    private class Fixture(server: GameServer) : AutoCloseable {
        private val api = mockk<IFgoAutomataApi>(relaxed = true)
        private val area = FgoGameAreaManager(Size(3040, 1904)) { Location() }
        private val images = mutableMapOf<Images, Pattern>()
        private var frame: Any? = null
        private var rightFrame: Any? = null
        var right = "ABC"
        var left = ""
        val reads = mutableListOf<String>()
        val tracker: ServantTracker

        init {
            every { api.prefs.gameServer } returns server
            every { api.images[any(), any()] } answers { images.getOrPut(firstArg()) { mockk(relaxed = true) } }
            val transforms = ScriptAreaTransforms(api.prefs, RealScale(area), area, mockk(relaxed = true))
            val loc = BattleScreenLocations(transforms, MasterLocations(transforms, api.images, api, api.messages))
            every { api.locations.battle } returns loc
            every { api.useSameSnapIn<Any?>(any()) } answers {
                check(frame == null)
                frame = Any()
                try {
                    firstArg<() -> Any?>().invoke()
                } finally {
                    frame = null
                }
            }
            every { with(api) { any<Region>().getPattern(any()) } } answers { mockk(relaxed = true) }
            every { with(api) { any<Region>().contains(any<Pattern>()) } } answers {
                secondArg<Pattern>() != images[Images.ServantCheckSupport]
            }
            every { with(api) { any<Region>().exists(any(), any(), any()) } } answers {
                assertEquals(Duration.ZERO.inWholeNanoseconds, arg<Long>(2))
                assertEquals(0.70, arg<Double>(3))
                val region = firstArg<Region>()
                when (secondArg<Pattern>()) {
                    images[Images.ServantExist] -> {
                        rightFrame = frame
                        val slot = "ABC"[FieldSlot.list.indexOfFirst { loc.servantPresentRegion(it) == region }]
                        reads += "R$slot"
                        slot in right
                    }

                    images[Images.ServantHpLeft] -> {
                        check(frame != null && frame === rightFrame)
                        val slot = "ABC"[FieldSlot.list.indexOfFirst { loc.servantHpLeft(it) == region }]
                        reads += "L$slot"
                        slot in left
                    }

                    else -> error("Unexpected read $region")
                }
            }
            tracker = ServantTracker(api, FaceCardCheckPolicyTest.config())
        }

        override fun close() = tracker.close()
    }

    @Test
    fun onlyTheMissedSlotGetsALeftCheckOnTheSameFrame() {
        for (server in listOf(GameServer.Kr, GameServer.Jp.Original)) {
            Fixture(server).use { f ->
                f.right = "AC"
                f.left = "B"
                f.tracker.beginTurn()
                assertEquals(listOf("RA", "RB", "LB", "RC"), f.reads)
                assertEquals(TeamSlot.B, f.tracker.deployed[FieldSlot.B])

                f.reads.clear()
                f.tracker.orderChanged(OrderChangeMember.Starting.B, OrderChangeMember.Sub.C)
                assertEquals(listOf("RB", "LB"), f.reads)
                assertEquals(TeamSlot.F, f.tracker.deployed[FieldSlot.B])
            }
        }
    }

    @Test
    fun twoMissesKeepOriginalRemovalAndClearTheBackline() = Fixture(GameServer.Kr).use { f ->
        f.right = "AC"
        f.tracker.beginTurn()
        assertEquals(listOf("RA", "RB", "LB", "RC"), f.reads)
        assertEquals(setOf(FieldSlot.A, FieldSlot.C), f.tracker.deployed.keys)

        f.reads.clear()
        f.right = "ABC"
        f.tracker.orderChanged(OrderChangeMember.Starting.A, OrderChangeMember.Sub.A)
        f.tracker.beginTurn()
        assertEquals(listOf("RA", "RB", "RC"), f.reads)
        assertEquals(mapOf(FieldSlot.A to TeamSlot.A, FieldSlot.C to TeamSlot.C), f.tracker.deployed)
    }

    @Test
    fun otherServersKeepTheOriginalRightOnlyCheck() {
        for (server in listOf(
            GameServer.En.Original,
            GameServer.En.BetterFGO,
            GameServer.Jp.BetterFGO,
            GameServer.Cn,
            GameServer.Tw,
        )) {
            Fixture(server).use { f ->
                f.right = "BC"
                f.left = "A"
                f.tracker.beginTurn()
                assertEquals(listOf("RA", "RB", "RC"), f.reads)
                assertEquals(setOf(FieldSlot.B, FieldSlot.C), f.tracker.deployed.keys)
            }
        }
    }
}
