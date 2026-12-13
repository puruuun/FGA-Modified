package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.CapturedBond
import io.github.fate_grand_automata.scripts.capture.ICaptureFeed
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.enums.MaterialEnum
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.BondReader
import io.github.fate_grand_automata.scripts.modules.BondTracker
import io.github.fate_grand_automata.scripts.modules.CaptureBattleTracker
import io.github.fate_grand_automata.scripts.modules.MaterialsTracker
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.mockk.Called
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class CaptureBattleTrackingTest {
    private class Feed : ICaptureFeed {
        var collecting = true
        var starting = false
        var sequence = 7L
        var response: CapturedBattle? = CapturedBattle(mapOf(6516L to 3L, 6503L to 2L, 6510L to 99L), emptyList())
        val tokens = mutableListOf<Long>()
        override fun isCollecting() = collecting
        override fun isStarting() = starting
        override fun battleToken() = sequence
        override fun awaitBattle(token: Long, timeout: Duration): CapturedBattle? {
            assertEquals(3.seconds, timeout)
            tokens += token
            return response
        }
    }

    private class Fixture(server: GameServer = GameServer.Kr, collecting: Boolean = true) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val config = mockk<IBattleConfig>(relaxed = true)
        val state = BattleState()
        val feed = Feed().apply { this.collecting = collecting }
        var limiting = false
        var limit = 10
        val capture: CaptureBattleTracker
        val materials: MaterialsTracker
        val reader = mockk<BondReader>(relaxed = true)
        val bonds: BondTracker
        init {
            every { api.prefs.gameServer } returns server
            every { api.prefs.bondTrackingFeatureEnabled } returns true
            every { config.materials } returns setOf(MaterialEnum.Bone, MaterialEnum.Proof)
            every { config.bondMaxIgnoredCharacters } returns emptySet()
            every { api.prefs.selectedServerConfigPref.shouldLimitMats } answers { limiting }
            every { api.prefs.selectedServerConfigPref.shouldLimitMats = any() } answers { limiting = firstArg() }
            every { api.prefs.selectedServerConfigPref.limitMats } answers { limit }
            every { api.prefs.selectedServerConfigPref.limitMats = any() } answers { limit = firstArg() }
            capture = CaptureBattleTracker(api, state, config, feed)
            materials = MaterialsTracker(api, config, state)
            bonds = BondTracker(api, reader, state, config, capture = capture)
        }
        fun stop(action: () -> Unit) = assertFailsWith<AutoBattle.BattleExitException>(block = action).reason
    }

    @Test fun `only KR and official JP enable capture while collecting and keep the start decision`() {
        for (server in GameServers.values) {
            for (collecting in listOf(false, true)) {
                val expected = collecting && (server == GameServer.Kr || server == GameServer.Jp.Original)
                val f = Fixture(server, collecting)
                every { f.config.trackBond } returns true
                f.capture.start()
                assertEquals(expected, f.capture.enabled, "$server collecting=$collecting")
                assertEquals(!expected && (server is GameServer.Kr || server is GameServer.Jp), f.bonds.enabled)
                f.feed.collecting = !collecting
                f.capture.start()
                assertEquals(expected, f.capture.enabled)
                verify(exactly = 1) {
                    f.api.messages.log(match { it is ScriptLog.CaptureMode && it.enabled == expected })
                }
            }
        }
    }

    @Test fun `VPN fallback waits up to three seconds with unscaled cancellable waits`() {
        for (server in listOf(GameServer.Kr, GameServer.Jp.Original)) {
            val f = Fixture(server, collecting = false)
            f.feed.starting = true
            var waits = 0
            every { with(f.api) { 100.milliseconds.wait(false) } } answers {
                waits++
                if (waits == 2) f.feed.collecting = true
            }
            f.capture.start()
            assertTrue(f.capture.enabled)
            assertEquals(2, waits)
            val timeout = Fixture(server, collecting = false)
            timeout.feed.starting = true
            timeout.capture.start()
            assertFalse(timeout.capture.enabled)
            verify(exactly = 30) { with(timeout.api) { 100.milliseconds.wait(false) } }
            val off = Fixture(server, collecting = false)
            off.capture.start()
            verify(exactly = 0) { with(off.api) { 100.milliseconds.wait(any()) } }
        }
        for (server in GameServers.values.filter { it != GameServer.Kr && it != GameServer.Jp.Original }) {
            val other = Fixture(server, false)
            other.feed.starting = true
            other.capture.start()
            assertFalse(other.capture.enabled)
            verify(exactly = 0) { with(other.api) { 100.milliseconds.wait(any()) } }
        }
    }

    @Test fun `with capture enabled and captured drops material count comes from screen match`() {
        checkScreenMaterialsWithCapture(GameServer.Kr)
    }

    @Test fun `official JP with capture enabled reads materials from screen match`() {
        checkScreenMaterialsWithCapture(GameServer.Jp.Original)
    }

    private fun checkScreenMaterialsWithCapture(server: GameServer) {
        val f = Fixture(server)
        f.capture.start()
        assertTrue(f.capture.enabled)
        assertNotNull(f.feed.response?.drops)

        val bonePattern = mockk<Pattern>()
        val proofPattern = mockk<Pattern>()
        val match = Match(mockk(), 0.95)
        every { f.api.images.loadMaterial(MaterialEnum.Bone) } returns bonePattern
        every { f.api.images.loadMaterial(MaterialEnum.Proof) } returns proofPattern
        every { with(f.api) { f.api.locations.scriptArea.findAll(bonePattern, any()) } } returns listOf(match)
        every { with(f.api) { f.api.locations.scriptArea.findAll(proofPattern, any()) } } returns emptyList()

        f.materials.parseMaterials()
        assertEquals(mapOf(MaterialEnum.Bone to 1), f.materials.farmed)
        verify(exactly = 2) { f.api.images.loadMaterial(any()) }
        assertTrue(f.feed.tokens.isEmpty())
    }

    @Test fun `with capture enabled and no captured result material limit still reads screen and stops script`() {
        val f = Fixture()
        f.limiting = true
        f.limit = 2
        f.feed.response = null
        f.capture.start()
        assertTrue(f.capture.enabled)

        val bonePattern = mockk<Pattern>()
        val proofPattern = mockk<Pattern>()
        val match = Match(mockk(), 0.95)
        every { f.api.images.loadMaterial(MaterialEnum.Bone) } returns bonePattern
        every { f.api.images.loadMaterial(MaterialEnum.Proof) } returns proofPattern
        every { with(f.api) { f.api.locations.scriptArea.findAll(bonePattern, any()) } } returns listOf(match, match)
        every { with(f.api) { f.api.locations.scriptArea.findAll(proofPattern, any()) } } returns emptyList()

        val reason = f.stop { f.materials.parseMaterials() } as AutoBattle.ExitReason.LimitMaterials
        assertEquals(2, reason.count)
        assertEquals(1, f.state.runs)
        f.materials.autoDecrement()
        assertEquals(1, f.limit)
        assertFalse(f.limiting)
        assertTrue(f.feed.tokens.isEmpty())

        val remaining = Fixture()
        remaining.limiting = true
        remaining.feed.response = null
        remaining.capture.start()
        every { remaining.api.images.loadMaterial(MaterialEnum.Bone) } returns bonePattern
        every { remaining.api.images.loadMaterial(MaterialEnum.Proof) } returns proofPattern
        every { with(remaining.api) { remaining.api.locations.scriptArea.findAll(any(), any()) } } returns emptyList()
        remaining.materials.parseMaterials()
        remaining.materials.autoDecrement()
        assertEquals(10, remaining.limit)
        assertTrue(remaining.limiting)
    }

    @Test fun `outside capture mode materials still use template matching`() {
        val f = Fixture(collecting = false)
        f.capture.start()
        f.materials.parseMaterials()
        verify(exactly = 2) { f.api.images.loadMaterial(any()) }
        assertTrue(f.feed.tokens.isEmpty())
    }

    @Test fun `with capture on the bond stop comes from OCR and never from the captured result`() {
        checkOcrBondStop(GameServer.Kr)
    }

    @Test fun `official JP stops on OCR MAX while capture supplies the numbers`() {
        checkOcrBondStop(GameServer.Jp.Original)
    }

    private fun checkOcrBondStop(server: GameServer) {
        val max = BondFrame.Normal(List(5) { if (it == 1) BondValue.Max else BondValue.Unknown })
        val captured = Fixture(server)
        every { captured.config.trackBond } returns true
        every { captured.config.stopOnBondMax } returns true
        captured.feed.response = CapturedBattle(emptyMap(), listOf(CapturedBond(2, 901, 9, 10, 11, 100)))
        val logs = mutableListOf<ScriptLog>()
        every { captured.api.messages.log(capture(logs)) } just Runs
        captured.capture.start()
        captured.bonds.beginBattle()
        assertTrue(captured.bonds.enabled)
        assertNull(captured.bonds.summary())
        captured.bonds.finishResult()
        captured.bonds.finishResult()
        assertEquals(0, captured.state.runs)
        assertEquals(listOf(7L), captured.feed.tokens)
        verify { captured.api.messages.log(match { it is ScriptLog.Bond && it.message.contains("2:svt=901") }) }
        assertEquals(1, logs.count { it is ScriptLog.Bond && it.message.contains("comparison only)=[2]") })
        verify { captured.reader wasNot Called }

        val f = Fixture(server)
        every { f.config.trackBond } returns true
        every { f.config.stopOnBondMax } returns true
        every { f.reader.read(false) } returns max
        f.capture.start()
        f.bonds.beginBattle()
        val reason = f.stop { f.bonds.process() } as AutoBattle.ExitReason.BondMax
        assertEquals(listOf(2), reason.positions)
        assertEquals(1, f.state.runs)
        verify { f.reader.read(false) }
        verify(exactly = 0) { f.reader.read(true) }
        assertNull(f.bonds.summary())

        val ignored = Fixture(server)
        every { ignored.config.stopOnBondMax } returns true
        every { ignored.config.bondMaxIgnoredCharacters } returns setOf(2)
        every { ignored.reader.read(false) } returns max
        ignored.capture.start()
        assertEquals(max, ignored.bonds.process())
        assertEquals(0, ignored.state.runs)

        val levelUp = Fixture(server)
        every { levelUp.config.stopOnBondMax } returns true
        every { levelUp.reader.read(false) } returns BondFrame.LevelUp(10, null, true)
        levelUp.capture.start()
        levelUp.stop { levelUp.bonds.process() } as AutoBattle.ExitReason.BondMax
        assertEquals(1, levelUp.state.runs)
        verify(exactly = 0) { levelUp.reader.read(true) }
    }

    @Test fun `capture on with only bond tracking leaves the bond tracker off and the reader unused`() {
        val f = Fixture()
        every { f.config.trackBond } returns true
        every { f.config.stopOnBondMax } returns false
        f.feed.response = CapturedBattle(emptyMap(), listOf(CapturedBond(2, 901, 9, 10, 11, 100)))
        f.capture.start()
        f.bonds.beginBattle()
        assertFalse(f.bonds.enabled)
        assertFalse(f.bonds.isScreen())
        assertNull(f.bonds.summary())
        assertEquals(BondFrame.Other, f.bonds.process())
        f.bonds.finishResult()
        assertEquals(0, f.state.runs)
        verify { f.reader wasNot Called }
    }

    @Test fun `ignored captured MAX continues and single wait is reached from bond path`() {
        val f = Fixture()
        every { f.config.stopOnBondMax } returns true
        every { f.config.bondMaxIgnoredCharacters } returns setOf(2)
        f.feed.response = CapturedBattle(emptyMap(), listOf(CapturedBond(2, 901, 12, 12, 12, 0)))
        f.capture.start()
        f.bonds.finishResult()
        f.bonds.finishResult()
        f.materials.parseMaterials()
        assertEquals(0, f.state.runs)
        assertEquals(listOf(7L), f.feed.tokens)
        verify(exactly = 2) { f.api.images.loadMaterial(any()) }
    }

    @Test fun `missing response never stops bond and does not fall back to bond OCR`() {
        for (bond in listOf(false, true)) {
            val f = Fixture()
            every { f.config.stopOnBondMax } returns bond
            f.feed.response = null
            f.capture.start()
            f.bonds.finishResult()
            f.materials.parseMaterials()
            f.bonds.finishResult()
            assertEquals(0, f.state.runs)
            assertTrue(f.materials.farmed.isEmpty())
            verify(atLeast = 2) { f.api.images.loadMaterial(any()) }
            verify { f.reader wasNot Called }
            assertEquals(listOf(7L), f.feed.tokens)
        }
    }

    @Test fun `checkBond never throws, awaits once per battle and logs what the captured data would decide`() {
        val f = Fixture()
        every { f.config.stopOnBondMax } returns true
        val logs = mutableListOf<ScriptLog>()
        every { f.api.messages.log(capture(logs)) } just Runs
        fun decisions() = logs.filterIsInstance<ScriptLog.Bond>().map { it.message }
            .filter { it.contains("comparison only") }
        f.feed.response = CapturedBattle(null, null)
        f.capture.start()
        f.capture.checkBond()
        f.capture.checkBond()
        f.materials.parseMaterials()
        assertEquals(0, f.state.runs)
        assertEquals(listOf("capture stop decision (comparison only)=undecided"), decisions())
        f.feed.sequence = 8
        f.feed.response = CapturedBattle(emptyMap(), listOf(CapturedBond(1, 901, 10, 10, 10, 0)))
        f.capture.beginBattle()
        f.capture.checkBond()
        f.capture.checkBond()
        assertEquals(0, f.state.runs)
        assertEquals(2, decisions().size)
        assertEquals("capture stop decision (comparison only)=[1]", decisions().last())
        assertEquals(listOf(7L, 8L), f.feed.tokens)
    }

    @Test fun `master bond switch off means no wait and no slot log`() {
        val disabled = Fixture()
        every { disabled.api.prefs.bondTrackingFeatureEnabled } returns false
        every { disabled.config.stopOnBondMax } returns true
        disabled.feed.response = null
        disabled.capture.start()
        disabled.capture.checkBond()
        assertEquals(0, disabled.state.runs)
        assertTrue(disabled.feed.tokens.isEmpty())
    }

    @Test fun `slot log lists deck order and initPos order once per battle even without a bond stop`() {
        val f = Fixture()
        every { f.config.stopOnBondMax } returns false
        f.feed.response = CapturedBattle(
            emptyMap(),
            listOf(CapturedBond(1, 901, 9, 10, 10, 50, initPos = 3), CapturedBond(2, 902, 5, 5, 10, 7, initPos = 1)),
        )
        val logs = mutableListOf<ScriptLog>()
        every { f.api.messages.log(capture(logs)) } just Runs
        f.capture.start()
        f.capture.checkBond()
        f.capture.checkBond()
        f.materials.parseMaterials()
        assertEquals(1, logs.count { it is ScriptLog.Bond && it.message.contains("initPosOrder=[902, 901]") })
        assertEquals(0, f.state.runs)
    }

    @Test fun `slot log content`() {
        val text = CaptureBattleTracker.slotLog(
            CapturedBattle(
                emptyMap(),
                listOf(
                    CapturedBond(1, 901, 9, 10, 10, 50, initPos = 3),
                    CapturedBond(2, 902, 5, 5, 10, 7, initPos = 1),
                ),
            ),
        )
        assertEquals(
            "capture bond slots=1:svt=901 r=9->10 cap=10 +50 | 2:svt=902 r=5->5 cap=10 +7 | initPosOrder=[902, 901]",
            text,
        )
        assertEquals("capture bond slots=none", CaptureBattleTracker.slotLog(CapturedBattle(null, null)))
    }
}
