package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.SupportImageKind
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.SupportScreenLocations
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.fate_grand_automata.scripts.supportSelection.CESelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionGrandChecker
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionStarChecker
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CESelectionTest {
    private class Fixture(server: GameServer? = null) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val messages = mockk<IScriptMessages>(relaxed = true)
        val prefs = mockk<ISupportPreferences>()
        val star = mockk<SupportSelectionStarChecker>()
        val grand = mockk<SupportSelectionGrandChecker>()
        val loc = SupportScreenLocations(
            mockk<IScriptAreaTransforms>(relaxed = true).also { transforms ->
                if (server != null) every { transforms.gameServer } returns server
            },
        )
        val bounds = SupportBounds(loc.defaultBounds.copy(y = 358))
        val normal = loc.grandCeRegion1.copy(y = 358 + loc.grandCeRegion1.y)
        val reward = loc.grandCeRegion3.copy(y = 358 + loc.grandCeRegion3.y)
        val bond = loc.bondCeRegion.copy(y = 358 + loc.bondCeRegion.y)
        val first = mockk<Pattern>(relaxed = true)
        val third = mockk<Pattern>(relaxed = true)
        val lunch = mockk<Pattern>(relaxed = true)
        val grail = mockk<Pattern>(relaxed = true)
        val place = mutableMapOf<Pattern, Region?>()
        val nonMlbY = mutableSetOf<Int>()
        var required = ""
        val np = mockk<Pattern>(relaxed = true)
        val default = mockk<Pattern>(relaxed = true)
        var effect = BondCEEffectEnum.NP
        var grandServant = true
        var grandOnScreen = true
        var requireBoth = true
        var npScore = 0.90
        var defaultScore = 0.20
        var ceScore = 0.90
        var mlb = true
        val selection: CESelection

        init {
            every { api.locations.support } returns loc
            every { api.messages } returns messages
            every { messages.supportCeDiagnosticsEnabled } returns false
            every { api.images.loadSupportPattern(SupportImageKind.CE, "Foreign God") } returns listOf(first)
            every { api.images.loadSupportPattern(SupportImageKind.CE, "Chaldea Teatime") } returns listOf(third)
            every { api.images.loadSupportPattern(SupportImageKind.CE, "Chaldea Lunchtime") } returns listOf(lunch)
            every { api.images.loadSupportPattern(SupportImageKind.CE, "Black Grail") } returns listOf(grail)
            every { prefs.requiredCE } answers { required }
            every { api.images[Images.BondCeEffectNP, any()] } returns np
            every { api.images[Images.BondCeEffectDefault, any()] } returns default
            every { prefs.mlb } returns true
            every { prefs.requireBothNormalAndRewardMatch } answers { requireBoth }
            every { prefs.grandServant } answers { grandServant }
            every { prefs.bondCEEffect } answers { effect }
            every { grand.isGrand(any()) } answers { grandOnScreen }
            every { star.isStarPresent(any()) } answers { mlb && firstArg<Region>().y !in nonMlbY }
            val crop = mockk<Pattern>(relaxed = true)
            every { crop.width } returns 1000
            every { crop.height } returns 1000
            every { with(api) { any<Region>().getPattern(any()) } } returns crop
            every { crop.findMatches(any(), 0.01) } answers {
                val score = when (firstArg<Pattern>()) {
                    np -> npScore
                    default -> defaultScore
                    else -> ceScore
                }
                sequenceOf(Match(Region(0, 0, 10, 10), score))
            }
            every { with(api) { any<Region>().find(any<Pattern>(), any()) } } answers {
                val region = firstArg<Region>()
                val pattern = secondArg<Pattern>()
                val similarity = thirdArg<Double?>() ?: 0.80
                if (place.containsKey(pattern)) return@answers place[pattern]?.let { Match(it, ceScore) }
                val score = when (pattern) {
                    np -> npScore
                    default -> defaultScore
                    else -> ceScore
                }
                val matchedRegion = when (pattern) {
                    first -> normal
                    third -> reward
                    else -> region
                }
                if (score >= similarity) Match(matchedRegion, score) else null
            }
            selection = CESelection(api, prefs, star, grand)
        }

        fun slotRegion(slot: Region, mlbStar: Boolean = true): Region =
            if (mlbStar) slot else Region(slot.x, slot.y + 1, slot.width, slot.height - 1).also { nonMlbY += it.y }

        fun arrange(first: Pair<Pattern, Region>?, second: Pair<Pattern, Region>?) {
            place.clear()
            for (pattern in listOf(this.first, third, lunch, grail)) place[pattern] = null
            first?.let { place[it.first] = it.second }
            second?.let { place[it.first] = it.second }
        }

        fun checkThree() = selection.check(listOf("Chaldea Teatime", "Chaldea Lunchtime", "Black Grail"), bounds)

        fun check() = selection.check(listOf("Foreign God", "Chaldea Teatime"), bounds)
    }

    @Test fun `NP and Default match at the bond effect similarity`() {
        for ((np, default) in listOf(
            0.844 to 0.20,
            0.987 to 0.362,
            0.60 to 0.59,
            0.59 to 0.60,
            0.55 to 0.20,
            0.20 to 0.20,
        )) {
            val f = Fixture()
            f.npScore = np
            f.defaultScore = default
            f.effect = BondCEEffectEnum.NP
            assertEquals(np >= 0.60, f.check(), "NP=$np Default=$default")
            f.effect = BondCEEffectEnum.Default
            assertEquals(default >= 0.60, f.check(), "NP=$np Default=$default")
            f.effect = BondCEEffectEnum.Ignore
            assertTrue(f.check())
        }
    }

    @Test fun `a selected icon is not compared with the opposite icon`() {
        val f = Fixture()
        f.npScore = 0.85
        f.defaultScore = 0.95
        f.effect = BondCEEffectEnum.NP
        assertTrue(f.check())
        f.effect = BondCEEffectEnum.Default
        assertTrue(f.check())
    }

    @Test fun `bond find uses the bond effect similarity`() {
        val f = Fixture()
        assertTrue(f.check())
        verify { with(f.api) { any<Region>().find(f.np, 0.6) } }
        f.effect = BondCEEffectEnum.Default
        f.check()
        verify { with(f.api) { any<Region>().find(f.default, 0.6) } }
    }

    @Test fun `CE similarity and MLB gates remain unchanged`() {
        val f = Fixture()
        f.ceScore = 0.79
        assertFalse(f.check())
        f.ceScore = 0.80
        assertTrue(f.check())
        f.mlb = false
        assertFalse(f.check())
        verify { with(f.api) { any<Region>().find(f.first, null) } }
        verify { with(f.api) { any<Region>().find(f.third, null) } }
    }

    @Test fun `Ignore skips bond matching and non beta builds skip diagnostic scans`() {
        val f = Fixture()
        f.effect = BondCEEffectEnum.Ignore
        assertTrue(f.check())
        verify(exactly = 0) { with(f.api) { any<Region>().find(f.np, any()) } }
        verify(exactly = 0) { with(f.api) { any<Region>().find(f.default, any()) } }
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern(any()) } }
        verify(exactly = 0) { f.messages.log(any()) }
        f.effect = BondCEEffectEnum.NP
        assertTrue(f.check())
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern(any()) } }
        verify(exactly = 0) { f.messages.log(any()) }
    }

    @Test fun `diagnostics log scores without feeding the decision and exhaust native match sequences`() {
        val f = Fixture()
        every { f.messages.supportCeDiagnosticsEnabled } returns true
        f.npScore = 0.85
        val crop = mockk<Pattern>(relaxed = true)
        every { crop.width } returns 1000
        every { crop.height } returns 1000
        var openScans = 0
        every { crop.findMatches(any(), 0.01) } answers {
            sequence {
                openScans++
                try {
                    yield(
                        Match(
                            Region(0, 0, 10, 10),
                            if (firstArg<Pattern>() ==
                                f.np
                            ) {
                                0.30
                            } else {
                                0.95
                            },
                        ),
                    )
                } finally {
                    openScans--
                }
            }
        }
        every { with(f.api) { any<Region>().getPattern(any()) } } returns crop
        assertTrue(f.check())
        verify(exactly = 1) {
            f.messages.log(
                match {
                    it is ScriptLog.SupportCe && it.matched && it.np?.score == 0.30 && it.default?.score == 0.95
                },
            )
        }
        assertEquals(0, openScans)
        f.effect = BondCEEffectEnum.Default
        assertFalse(f.check())
    }

    @Test fun `non Grand support ignores leftover bond settings`() {
        val f = Fixture()
        f.grandOnScreen = false
        f.grandServant = false
        f.effect = BondCEEffectEnum.NP
        f.requireBoth = true
        assertTrue(f.check())
        f.effect = BondCEEffectEnum.Default
        assertTrue(f.check())
        f.ceScore = 0.79
        assertFalse(f.check())
    }

    @Test fun `non Grand support with Grand Servant on keeps the old Grand only behaviour`() {
        val f = Fixture()
        f.grandOnScreen = false
        f.grandServant = true
        f.effect = BondCEEffectEnum.Ignore
        f.requireBoth = false
        assertTrue(f.check())
        f.effect = BondCEEffectEnum.NP
        assertFalse(f.check())
        f.effect = BondCEEffectEnum.Ignore
        f.requireBoth = true
        assertFalse(f.check())
    }

    @Test fun `Grand support with Grand Servant off treats bond effect as Ignore and one slot as enough`() {
        val f = Fixture()
        f.grandServant = false
        f.effect = BondCEEffectEnum.Default
        f.requireBoth = true
        assertTrue(f.check())
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern(any()) } }
        every { with(f.api) { any<Region>().find(f.first, any()) } } returns null
        assertTrue(f.check())
    }

    @Test fun `Grand support with Grand Servant on still honours the bond effect and both slots`() {
        val f = Fixture()
        f.effect = BondCEEffectEnum.Default
        assertFalse(f.check())
        f.effect = BondCEEffectEnum.NP
        assertTrue(f.check())
        every { with(f.api) { any<Region>().find(f.first, any()) } } returns null
        assertFalse(f.check())
    }

    private fun Fixture.at(slot: Int, label: String?): Pair<Pattern, Region>? {
        val pattern = when (label) {
            "T" -> third
            "L" -> lunch
            "G" -> grail
            else -> return null
        }
        return pattern to if (slot == 1) normal else reward
    }

    private fun Fixture.put(normalLabel: String?, rewardLabel: String?) =
        arrange(at(1, normalLabel), at(3, rewardLabel))

    private fun oldDecision(
        grandServant: Boolean,
        onScreen: Boolean,
        both: Boolean,
        effect: BondCEEffectEnum,
        f: Fixture,
        normalLabel: String?,
        rewardLabel: String?,
    ): Boolean {
        val requireBoth = grandServant && both
        val bondEffect = if (grandServant) effect else BondCEEffectEnum.Ignore
        if (!onScreen) {
            val found = normalLabel != null || rewardLabel != null
            return found && !requireBoth && bondEffect == BondCEEffectEnum.Ignore
        }
        val slotMatch = if (requireBoth) {
            normalLabel != null && rewardLabel != null
        } else {
            normalLabel != null || rewardLabel != null
        }
        val bond = when (bondEffect) {
            BondCEEffectEnum.Default -> f.defaultScore >= 0.6
            BondCEEffectEnum.NP -> f.npScore >= 0.6
            BondCEEffectEnum.Ignore -> true
        }
        return slotMatch && bond
    }

    @Test fun `an empty or hidden required CE keeps the current decision for every combination`() {
        val f = Fixture()
        val labels = listOf(null, "T", "L", "G")
        var checked = 0
        val flags = listOf(true, false)
        for (grandServant in flags) {
            for (onScreen in flags) {
                for (both in flags) {
                    for (effect in BondCEEffectEnum.entries) {
                        for (mlbPref in flags) {
                            for (normalLabel in labels) {
                                for (rewardLabel in labels) {
                                    for (required in listOf("", "Black Grail")) {
                                        val effective = onScreen && grandServant && both && required.isNotBlank()
                                        if (effective) continue
                                        f.grandServant = grandServant
                                        f.grandOnScreen = onScreen
                                        f.requireBoth = both
                                        f.effect = effect
                                        f.required = required
                                        f.mlb = mlbPref
                                        f.put(normalLabel, rewardLabel)
                                        val expected = oldDecision(
                                            grandServant,
                                            onScreen,
                                            both,
                                            effect,
                                            f,
                                            if (!mlbPref || normalLabel == rewardLabel) null else normalLabel,
                                            if (mlbPref) rewardLabel else null,
                                        )
                                        assertEquals(
                                            expected,
                                            f.checkThree(),
                                            "grand=$grandServant screen=$onScreen both=$both effect=$effect " +
                                                "mlb=$mlbPref n=$normalLabel r=$rewardLabel required=$required",
                                        )
                                        checked++
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(checked > 500)
    }

    @Test fun `a required CE needs itself in one slot and another preferred CE in the other`() {
        val f = Fixture()
        f.required = "Black Grail"
        val table = listOf(
            "G" to "T" to true, "G" to "L" to true, "T" to "G" to true, "L" to "G" to true,
            "T" to "L" to false, "L" to "T" to false, "G" to null to false, null to "G" to false,
            "T" to null to false, "G" to "G" to false, null to null to false,
        )
        for ((pair, expected) in table) {
            f.put(pair.first, pair.second)
            assertEquals(expected, f.checkThree(), "${pair.first}/${pair.second}")
        }
    }

    @Test fun `the required CE only counts with the required CE chosen`() {
        val f = Fixture()
        f.required = "Black Grail"
        f.put("T", "L")
        assertFalse(f.checkThree())
        f.required = ""
        assertTrue(f.checkThree())
    }

    @Test fun `a required CE that is not among the preferred CEs rejects every row`() {
        val f = Fixture()
        f.required = "Foreign God"
        for ((n, r) in listOf("G" to "T", "T" to "L", "L" to "G", "T" to "G")) {
            f.put(n, r)
            assertFalse(f.checkThree(), "$n/$r")
        }
    }

    @Test fun `the required CE through two images of one entry does not fill the other slot`() {
        val f = Fixture()
        val grail2 = mockk<Pattern>(relaxed = true)
        every { f.api.images.loadSupportPattern(SupportImageKind.CE, "Black Grail") } returns
            listOf(f.grail, grail2)
        f.required = "Black Grail"
        f.arrange(f.grail to f.normal, grail2 to f.reward)
        assertFalse(f.checkThree())
        f.arrange(f.grail to f.normal, f.third to f.reward)
        f.place[grail2] = null
        assertTrue(f.checkThree())
    }

    @Test fun `one preferred CE with two images in both slots keeps the current pass with it required`() {
        val f = Fixture()
        val grail2 = mockk<Pattern>(relaxed = true)
        every { f.api.images.loadSupportPattern(SupportImageKind.CE, "Black Grail") } returns
            listOf(f.grail, grail2)
        f.required = "Black Grail"
        f.arrange(f.grail to f.normal, grail2 to f.reward)
        assertTrue(f.selection.check(listOf("Black Grail"), f.bounds))
    }

    @Test fun `fewer than two preferred CEs ignore the required CE`() {
        val f = Fixture()
        f.required = "Black Grail"
        f.put("G", "T")
        assertFalse(f.selection.check(listOf("Black Grail"), f.bounds))
        f.required = ""
        assertFalse(f.selection.check(listOf("Black Grail"), f.bounds))
    }

    @Test fun `MLB is checked on both CEs of the required pair`() {
        val f = Fixture()
        f.required = "Black Grail"
        f.arrange(f.grail to f.slotRegion(f.normal), f.third to f.slotRegion(f.reward, mlbStar = false))
        assertFalse(f.checkThree())
        f.arrange(f.grail to f.slotRegion(f.normal, mlbStar = false), f.third to f.slotRegion(f.reward))
        assertFalse(f.checkThree())
        f.arrange(f.third to f.slotRegion(f.normal), f.grail to f.slotRegion(f.reward))
        assertTrue(f.checkThree())
    }

    @Test fun `the bond effect still has to match with a required CE`() {
        val f = Fixture()
        f.required = "Black Grail"
        f.put("G", "T")
        f.effect = BondCEEffectEnum.Default
        assertFalse(f.checkThree())
        f.effect = BondCEEffectEnum.NP
        assertTrue(f.checkThree())
    }

    @Test fun `diagnostics name the required CE and its slot`() {
        val f = Fixture()
        every { f.messages.supportCeDiagnosticsEnabled } returns true
        f.required = "Black Grail"
        f.put("T", "G")
        f.checkThree()
        verify {
            f.messages.log(
                match {
                    val expected = "required=Black Grail requiredSlot=reward otherMatched=true"
                    it is ScriptLog.SupportCe && expected in it.message
                },
            )
        }
    }

    private fun Fixture.ceAt(relY: Int, width: Int = 312) = Region(444, 358 + relY, width, 50)

    private fun krFixture() = Fixture(GameServer.Kr)

    private fun jpFixture() = Fixture(GameServer.Jp.Original)

    private val krBuiltInNormal = 92
    private val krBuiltInReward = 280
    private val krMadeNormal = 102
    private val krMadeReward = 286
    private val jpNormal = 102
    private val jpReward = 288

    @Test fun `on KR built-in CEs found at the KR position fill both slots`() {
        val f = krFixture()
        f.arrange(f.grail to f.ceAt(krBuiltInNormal), f.third to f.ceAt(krBuiltInReward, 294))
        assertTrue(f.checkThree())
        f.requireBoth = false
        f.arrange(f.grail to f.ceAt(krBuiltInNormal), null)
        assertTrue(f.checkThree())
        f.arrange(null, f.third to f.ceAt(krBuiltInReward, 294))
        assertTrue(f.checkThree())
    }

    @Test fun `on KR image maker CEs cut lower still fill both slots`() {
        val f = krFixture()
        f.arrange(f.grail to f.ceAt(krMadeNormal), f.third to f.ceAt(krMadeReward))
        assertTrue(f.checkThree())
    }

    @Test fun `on JP the slots do not move and KR positions do not match`() {
        val f = jpFixture()
        f.arrange(f.grail to f.ceAt(jpNormal), f.third to f.ceAt(jpReward, 294))
        assertTrue(f.checkThree())
        f.arrange(f.grail to f.ceAt(krBuiltInNormal), f.third to f.ceAt(krBuiltInReward, 294))
        assertFalse(f.checkThree())
    }

    @Test fun `the KR shift moves only the normal and reward slots`() {
        val kr = krFixture().loc
        val jp = jpFixture().loc
        assertEquals(jp.grandCeRegion1.y - 14, kr.grandCeRegion1.y)
        assertEquals(jp.grandCeRegion3.y - 14, kr.grandCeRegion3.y)
        assertEquals(jp.grandCeRegion2.y, kr.grandCeRegion2.y)
        assertEquals(jp.bondCeRegion, kr.bondCeRegion)
        assertEquals(jp.grandCeListRegion, kr.grandCeListRegion)
    }

    @Test fun `on KR a CE in the bond slot counts for neither slot`() {
        val f = krFixture()
        f.requireBoth = false
        f.arrange(f.grail to f.ceAt(200), null)
        assertFalse(f.checkThree())
        f.arrange(null, f.third to f.ceAt(200, 294))
        assertFalse(f.checkThree())
    }

    @Test fun `on KR the required CE path takes the shifted slots`() {
        val f = krFixture()
        f.required = "Black Grail"
        f.arrange(f.grail to f.ceAt(krBuiltInNormal), f.third to f.ceAt(krBuiltInReward, 294))
        assertTrue(f.checkThree())
        f.arrange(f.third to f.ceAt(krBuiltInNormal, 294), f.grail to f.ceAt(krBuiltInReward))
        assertTrue(f.checkThree())
        f.arrange(f.grail to f.ceAt(krMadeNormal), f.third to f.ceAt(krMadeReward))
        assertTrue(f.checkThree())
        f.arrange(f.grail to f.ceAt(200), f.third to f.ceAt(krBuiltInReward, 294))
        assertFalse(f.checkThree())
    }

    @Test fun `on JP the required CE path does not take KR positions`() {
        val f = jpFixture()
        f.required = "Black Grail"
        f.arrange(f.grail to f.ceAt(krBuiltInNormal), f.third to f.ceAt(krBuiltInReward, 294))
        assertFalse(f.checkThree())
    }
}
