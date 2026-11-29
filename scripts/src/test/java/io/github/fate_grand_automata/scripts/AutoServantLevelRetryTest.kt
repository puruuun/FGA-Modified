package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

class AutoServantLevelRetryTest {
    private enum class Screen { EmberDialog, EmbersSelected, Confirm, Servant, Ascension, MaxLevel }

    private class Fixture(private val server: GameServer, var screen: Screen, val tapsBeforeDialog: Int) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val connectionRetry = mockk<ConnectionRetry>()
        val patterns = mutableMapOf<Images, Pattern>()

        val enhance = Location(10, 10)
        val skipRapid = Location(20, 20)
        val emptyEnhance = Region(0, 0, 1, 1)
        val finalConfirm = Region(100, 100, 10, 10)
        val lowQP = Region(200, 200, 10, 10)
        val ember = Region(300, 300, 10, 10)
        val autoSelect = Region(400, 400, 10, 10)
        val autoFill = Region(500, 500, 10, 10)
        val emptyEmber = Region(600, 600, 10, 10)
        val maxLevel = Region(700, 700, 10, 10)
        val temp = Region(800, 800, 10, 10)
        val banner = Region(900, 900, 10, 10)
        val returnToLevel = Region(1000, 1000, 10, 10)

        /** Taps on the enhancement button while [Screen.Servant] or [Screen.Ascension] was shown. */
        var retryTaps = 0
        val confirmationMaps = mutableListOf<Map<Pattern, Region>>()
        private var frames = 0
        private var confirms = 0

        val okKR get() = patterns.getValue(Images.OkKR)

        init {
            every { api.prefs.gameServer } returns server
            every { api.prefs.servant.shouldRedirectAscension } returns false
            every { api.prefs.servant.shouldRedirectGrail } returns false
            every { connectionRetry.needsToRetry() } returns false
            every { api.images[any(), any()] } answers { patterns.getOrPut(firstArg()) { mockk(name = firstArg<Images>().name) } }

            every { api.locations.enhancementClick } returns enhance
            every { api.locations.enhancementSkipRapidClick } returns skipRapid
            every { api.locations.emptyEnhanceRegion } returns emptyEnhance
            every { api.locations.tempServantEnhancementRegion } returns temp
            every { api.locations.enhancementBannerRegion } returns banner
            every { api.locations.servant.finalConfirmRegion } returns finalConfirm
            every { api.locations.servant.autoSelectMinEmberLowQPRegion } returns lowQP
            every { api.locations.servant.emberConfirmationDialogRegion } returns ember
            every { api.locations.servant.servantAutoSelectRegion } returns autoSelect
            every { api.locations.servant.autoFillStateRegion } returns autoFill
            every { api.locations.servant.emptyEmberOrQPDialogRegion } returns emptyEmber
            every { api.locations.servant.servantMaxLevelRegion } returns maxLevel
            every { api.locations.servant.ascensionReturnToLevelRegion } returns returnToLevel

            every { api.useSameSnapIn<Any?>(any()) } answers {
                if (++frames > 50) fail("the script loop did not exit")
                firstArg<() -> Any?>().invoke()
            }
            every { with(api) { any<Region>().contains(any<Pattern>()) } } answers {
                visible(firstArg(), secondArg())
            }
            every { with(api) { any<Region>().contains(any<Collection<Pattern>>()) } } answers {
                val region = firstArg<Region>()
                secondArg<Collection<Pattern>>().any { visible(region, it) }
            }
            every { with(api) { any<Region>().exists(any<Pattern>(), any(), any()) } } answers {
                visible(firstArg(), secondArg())
            }
            every { with(api) { any<Map<Pattern, Region>>().exists(any(), any(), any()) } } answers {
                val dialogs = firstArg<Map<Pattern, Region>>()
                confirmationMaps += dialogs
                dialogs.any { (pattern, region) -> visible(region, pattern) }
            }
            every { with(api) { any<Region>().click(any()) } } answers {
                when (firstArg<Region>()) {
                    ember -> screen = Screen.EmbersSelected
                    finalConfirm -> screen = if (screen == Screen.Confirm && confirms++ == 0) Screen.Servant else Screen.MaxLevel
                    autoSelect, emptyEmber -> fail("unexpected tap on ${firstArg<Region>()}")
                }
            }
            every { with(api) { any<Location>().click(any()) } } answers {
                if (firstArg<Location>() == enhance) {
                    when (screen) {
                        Screen.EmbersSelected -> screen = Screen.Confirm
                        Screen.Servant, Screen.Ascension -> {
                            retryTaps++
                            if (retryTaps > tapsBeforeDialog) screen = Screen.Confirm
                        }
                        else -> {}
                    }
                }
            }
        }

        private fun shown(image: Images, region: Region) = patterns[image]?.let { it to region }

        fun visible(region: Region, pattern: Pattern): Boolean {
            val okButton = if (server is GameServer.Kr) Images.OkKR else Images.Ok
            val onScreen = when (screen) {
                Screen.EmberDialog -> listOf(shown(Images.Execute, ember), shown(Images.StateON, autoFill))
                Screen.EmbersSelected -> listOf(shown(Images.StateON, autoFill))
                Screen.Confirm -> listOf(shown(okButton, finalConfirm))
                Screen.Servant -> listOf(shown(Images.ServantAutoSelect, autoSelect))
                Screen.Ascension -> listOf(shown(Images.ServantAscensionBanner, banner))
                Screen.MaxLevel -> listOf(shown(Images.ServantMaxLevel, maxLevel))
            }
            return (pattern to region) in onScreen
        }

        val entry = AutoServantLevel(connectionRetry, ExitManager(), api)

        fun run() = assertFailsWith<AutoServantLevel.ExitException> { entry.script() }.reason
    }

    @Test
    fun `KR auto fill retries the enhancement tap until the second OK button shows`() {
        val f = Fixture(GameServer.Kr, Screen.EmberDialog, tapsBeforeDialog = 1)

        assertEquals(AutoServantLevel.ExitReason.MaxLevelAchieved, f.run())
        assertEquals(2, f.retryTaps)
        assertTrue(f.confirmationMaps.all { f.okKR in it.keys && it[f.okKR] == f.finalConfirm })
    }

    @Test
    fun `auto fill gives up after three enhancement taps without a dialog`() {
        val f = Fixture(GameServer.Kr, Screen.EmberDialog, tapsBeforeDialog = Int.MAX_VALUE)

        assertEquals(AutoServantLevel.ExitReason.NoEmbersOrQPLeft, f.run())
        assertEquals(3, f.retryTaps)
    }

    @Test
    fun `ascension gives up after five enhancement taps without a dialog`() {
        val f = Fixture(GameServer.Jp.Original, Screen.Ascension, tapsBeforeDialog = Int.MAX_VALUE)

        assertEquals(AutoServantLevel.ExitReason.UnableToPerformAscension, f.run())
        assertEquals(5, f.retryTaps)
    }
}
