package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.archive.ArchiveBond
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.ArchiveDetail
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class ReportFixture {
    val base = DashboardUiFixture()
    private val account = CaptureAccount("a", "은하", AccountSummary.from(base.state, 100), 200)
    private val other = account.copy(id = "b", server = "JP", displayName = "あおい")
    val selected = mutableStateOf(account)
    val details = mutableListOf<Triple<ArchiveDetail, String?, String?>>()
    private val potIcon = "https://static.atlasacademy.io/test-only/9902.png"
    private val names = base.names.copy(
        itemIcons = base.names.itemIcons + (9902L to potIcon),
        itemData = base.names.itemData + mapOf(
            9901L to AtlasBasic(9901, "오래된 티포트", "friendshipUpItem"),
            9902L to AtlasBasic(9902, "티포트", "friendshipUpItem", icon = potIcon),
            9900L to AtlasBasic(9900, "토큰", "eventItem"),
            6511L to AtlasBasic(6511, "샘플 재료 A", "skillLvUp"),
            6512L to AtlasBasic(6512, "샘플 재료 B", "skillLvUp"),
        ),
    )
    init {
        val folder = java.io.File(base.context.filesDir, "capture/icons")
        folder.resolve("6510.png").copyTo(folder.resolve("9902.png"), overwrite = true)
    }
    private val days = (1L..31L).filter { it != 15L }.map { d ->
        val gold = 120 + d % 9
        val values =
            (RESOURCE_ORDER + FRUIT_ORDER.map { it.toString() }).associateWith { d + 5 } +
                mapOf(
                    "16" to 100L - d,
                    "level" to 154L,
                    "maxAp" to 143L,
                    "login" to 1250 + d,
                    "questClears" to 7000 + d,
                    "otherSummons" to 80 + d,
                    "100" to gold,
                    "recovery" to gold * 143 + (d + 5) * 122,
                    "apples" to gold + 3 * (d + 5),
                    "rankSum" to 18L,
                    "bond" to 2115000 + d * 1390,
                    "owned" to 2L,
                    "mats" to 80 + d * 3 + d % 7,
                    "free" to d,
                    "paid" to 5L,
                    "fp" to 1400000 + d * 64,
                    "exp" to 16000000 + d * 2400,
                    "ap" to 87L,
                    "star5" to 1L,
                    "np" to 4L,
                )
        ArchiveDay(
            "2026-12-" + d.toString().padStart(2, '0'),
            d,
            values,
            mapOf(
                6510L to d * 2,
                6511L to 80 - d,
                6512L to d * 2 + d % 7,
                6001L to d * 3,
                9900L to d,
            ),
            mapOf(1L to d + 10),
            mapOf(1L to ArchiveBond(650000 + d * 390, 8), 2L to ArchiveBond(1465000 + d * 1000, 10)),
        )
    }

    private val manyDays by lazy {
        days.map { day ->
            day.copy(
                bonds = (1L..40L).associateWith { n ->
                    ArchiveBond(n * day.date.takeLast(2).toLong(), 8, "extra" + minOf(n, 11L))
                },
            )
        }
    }

    @Composable fun Report(multi: Boolean = true, many: Boolean = false, missingBondTotal: Boolean = false) {
        base.Icons {
            ArchiveContent(
                (if (multi) listOf(account, other) else listOf(account)).mapNotNull(GrowthAccount::live),
                checkNotNull(GrowthAccount.live(selected.value)),
                if (selected.value ==
                    account
                ) {
                    (if (many) manyDays else days)
                } else {
                    emptyList()
                },
                names, false,
                {
                    selected.value = if (it == GrowthAccount.live(other)?.key) other else account
                }, {}, {}, {}, { part, a, b -> details.add(Triple(part, a, b)) },
                missingBondDates = if (missingBondTotal) listOf("2026-12-02") else emptyList(),
            )
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ArchiveUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private fun click(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun hold(tag: String) = compose.onNodeWithTag(tag).performTouchInput { longClick() }

    @Test fun oldRecordedApIsHiddenButAppleRecoveryIsAvailable() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        compose.onNodeWithTag("archive-metric-recovery").assertExists()
        compose.onNodeWithTag("archive-metric-ap").assertDoesNotExist()
    }

    @Test fun categoryButtonsFitTheirOwnLabelsAndScrollBothWaysOnSmallScreens() {
        RuntimeEnvironment.setQualifiers("en-w320dp-h740dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        val account = compose.onNodeWithTag("archive-Account")
        val wallet = compose.onNodeWithTag("archive-Wallet")
        val items = compose.onNodeWithTag("archive-Inventory")
        val tabs = compose.onNodeWithTag("archive-bands")
        assertTrue(wallet.fetchSemanticsNode().size.width > account.fetchSemanticsNode().size.width)
        items.assertIsNotDisplayed()
        tabs.performTouchInput { swipeLeft() }
        items.assertIsDisplayed().performClick().assertIsSelected()
        tabs.performTouchInput { swipeRight() }
        account.assertIsDisplayed().performClick().assertIsSelected()
    }

    @Test fun longPressComparesAcrossCategoriesAndRestoresFourDistinctMetrics() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        val restore = StateRestorationTester(compose)
        restore.setContent { FGATheme { fixture.Report(false) } }
        compose.onNodeWithTag("archive-account").assertDoesNotExist()
        click("archive-Bond")
        click("archive-metric-b:caster")
        click("archive-metric-s1")
        compose.onNodeWithTag("archive-reading").assertTextContains("662,090", substring = true)
        hold("archive-metric-s1")
        compose.onNodeWithTag("archive-picked-s1").assertExists()
        click("archive-Wallet")
        click("archive-metric-2")
        click("archive-metric-teapots")
        click("archive-metric-16")
        compose.onNodeWithTag("archive-picked-16").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        listOf("s1", "2", "teapots", "16").forEach { compose.onNodeWithTag("archive-picked-$it").assertExists() }
        click("archive-metric-2")
        compose.onNodeWithTag("archive-picked-2").assertDoesNotExist()
        compose.onNodeWithTag("archive-picked-16").assertExists()
        click("archive-exit-comparison")
        compose.onNodeWithTag("archive-picked-teapots").assertDoesNotExist()
        click("archive-metric-2")
        compose.onNodeWithTag("archive-reading").assertTextContains("36", substring = true)
    }

    @Test fun inventorySearchCanCompareDifferentGroupsWithoutAnApplyDialog() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-Inventory")
        compose.onNodeWithTag("archive-search").assertDoesNotExist()
        click("archive-search-open")
        compose.onNodeWithTag("archive-search").performTextInput("토 큰")
        hold("archive-metric-i9900")
        click("archive-search-close")
        click("archive-folder-Coins")
        click("archive-metric-c1")
        compose.onNodeWithTag("archive-picked-c1").assertTextContains("41", substring = true)
        compose.onNodeWithTag("archive-picked-i9900").assertTextContains("31", substring = true)
        click("archive-metric-c1")
        click("archive-picked-i9900")
        compose.onNodeWithTag("archive-exit-comparison").assertDoesNotExist()
        click("archive-metric-c1")
        compose.onNodeWithTag("archive-reading").assertTextContains("41", substring = true)
    }

    @Test fun classAndServantRowsBeyondTheOldPageAreReachableByScroll() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h540dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report(many = true) } }
        click("archive-Bond")
        val list = compose.onNodeWithTag("archive-list")
        list.performScrollToNode(hasTestTag("archive-metric-b:extra11"))
        click("archive-metric-b:extra11")
        list.performScrollToNode(hasTestTag("archive-metric-s40"))
        click("archive-metric-s40")
        compose.onNodeWithTag("archive-reading").assertTextContains("1,240", substring = true)
        compose.onNodeWithTag("archive-Account").performClick()
        compose.onNodeWithTag("archive-metric-level").assertExists()
    }

    @Test fun onlyTheWalletUsesGameIconsAndTeapotHasAnAvailableAtlasIcon() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        fun icons(key: String) = compose.onAllNodes(
            hasTestTag("log-icon-loaded") and hasAnyAncestor(hasTestTag("archive-metric-$key")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().size
        click("archive-Wallet")
        compose.waitUntil(10000) { icons("2") == 1 && icons("teapots") == 1 }
        click("archive-Account")
        compose.onNodeWithTag("archive-metric-fp").assertExists()
        compose.onNodeWithTag("archive-metric-recovery").assertExists()
        compose.onNodeWithTag("log-icon-loaded", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("log-icon-loading", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theSelectedLossBarIsRedAndGainBarIsNot() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-Wallet")
        click("archive-changes")
        fun redPixels(): Int {
            val pixels = compose.onNodeWithTag("archive-plot").captureToImage().toPixelMap()
            return (0 until pixels.width).sumOf { x ->
                (0 until pixels.height).count { y ->
                    val c = pixels[x, y]
                    c.red > c.blue + .25f && c.red > c.green + .25f
                }
            }
        }
        assertEquals(0, redPixels())
        click("archive-metric-16")
        assertTrue(redPixels() > 200)
        compose.onNodeWithTag("archive-reading").assertTextContains("▼ 1", substring = true)
    }

    @Test fun crossingTheBondAndItemTabsOnlyLoadsDetailsWhileTheyAreNeeded() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-Bond")
        hold("archive-metric-b:caster")
        click("archive-Inventory")
        click("archive-folder-Coins")
        click("archive-metric-c1")
        compose.onNodeWithTag("archive-picked-b:caster").assertTextContains("662,090", substring = true)
        compose.onNodeWithTag("archive-picked-c1").assertTextContains("41", substring = true)
        click("archive-picked-b:caster")
        click("archive-Account")
        compose.onNodeWithTag("archive-list").performScrollToNode(hasTestTag("archive-metric-star5"))
        click("archive-metric-star5")
        click("archive-exit-comparison")
        compose.runOnIdle {
            assertEquals(
                listOf(
                    ArchiveDetail.Summary,
                    ArchiveDetail.Bonds,
                    ArchiveDetail.Both,
                    ArchiveDetail.Items,
                    ArchiveDetail.Summary,
                ),
                fixture.details.map { it.first },
            )
        }
    }

    @Test fun inventoryFolderIsBoundToServantCoinId() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-Inventory")
        click("archive-folder-Coins")
        click("archive-metric-c1")
        compose.onNodeWithTag("archive-reading").assertTextContains("41", substring = true)
    }

    @Test fun groupedStatisticsSelectTheExactDayAndBalance() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-Wallet")
        for (interval in listOf("Week", "Month")) {
            click("archive-interval")
            click("archive-interval-$interval")
            click("archive-changes")
            compose.onNodeWithText("최저").performClick()
            compose.onNodeWithTag("archive-reading").assertTextContains("12.02    7", substring = true)
            compose.onNodeWithTag("archive-balance").assertIsSelected()
            click("archive-next")
            compose.onNodeWithTag("archive-reading").assertTextContains("12.03    8", substring = true)
        }
    }

    @Test fun plotTapsUpdateTheNewMetricWhenAxisWidthsMatch() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-Wallet")
        fun tapStart() {
            compose.onNodeWithTag("archive-plot").performTouchInput { click(Offset(1f, center.y)) }
            compose.onNodeWithTag("archive-reading").assertTextContains("12.02", substring = true)
        }
        tapStart()
        click("archive-metric-16")
        compose.onNodeWithTag("archive-metric-16").assertIsSelected()
        compose.onNodeWithTag("archive-reading").assertTextContains("12.31", substring = true)
        tapStart()
    }

    @Test fun selectedPeriodAndQuartzEstimateReflectRealSeriesAndSurviveCancellation() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        compose.onNodeWithTag("archive-quartz-estimate").assertDoesNotExist()
        compose.onNodeWithTag("archive-list").performScrollToNode(hasTestTag("archive-metric-quartzSpent"))
        click("archive-metric-quartzSpent")
        compose.onNodeWithTag("archive-quartz-estimate").assertTextContains("소환 1회당 성정석 3개", substring = true)
        compose.onNodeWithTag("archive-reading").assertTextContains("333", substring = true)
        click("archive-range-open")
        click("archive-range-7")
        click("archive-range-cancel")
        click("archive-range-open")
        compose.onNodeWithTag("archive-range-30").assertIsSelected()
        click("archive-range-7")
        click("archive-range-apply")
        click("archive-range-open")
        compose.onNodeWithTag("archive-range-7").assertIsSelected()
        click("archive-range-cancel")
        click("archive-metric-questClears")
        compose.onNodeWithTag("archive-quartz-estimate").assertDoesNotExist()
        compose.onNodeWithTag("archive-reading").assertTextContains("7,031", substring = true)
    }

    @Test fun extraClassTotalsFollowTheDashboardAndNeverFoldTheSameServantTwice() {
        fun day(n: Int) = ArchiveDay(
            "2026-12-0$n",
            0L,
            emptyMap(),
            bonds = listOf(
                "shielder", "ruler", "avenger", "moonCancer",
                "alterEgo", "foreigner", "pretender", "beast", "saber",
            )
                .mapIndexed { i, name -> i + 1L to ArchiveBond((i + 1L) * n, 1, name) }.toMap(),
        )
        val window = ArchiveWindow(listOf(day(1), day(2)), null, null)
        assertEquals(20L, window.end("b:extra:I"))
        assertEquals(10L, window.delta("b:extra:I"))
        assertEquals(52L, window.end("b:extra:II"))
        assertEquals(4L, window.end("r:extra:II"))
        assertEquals(18L, window.end("b:saber"))
    }

    @Test fun estimatedQuartzKeepsUnknownCountsAndOverflowOutOfChanges() {
        fun day(n: Int, count: Long?) = ArchiveDay(
            "2026-12-0$n",
            0L,
            count?.let { mapOf("otherSummons" to it) }.orEmpty(),
        )
        val window = ArchiveWindow(listOf(day(1, 0), day(2, 1), day(3, 11), day(4, 11)), "2026-12-02", null)
        assertEquals(33L, window.delta("quartzSpent"))
        assertEquals(listOf(3L, 30L, 0L), window.series("quartzSpent", Interval.Day, true))
        for (bad in listOf(null, -1L, Long.MAX_VALUE)) {
            val gap = ArchiveWindow(listOf(day(1, 3), day(2, bad)), null, null)
            assertEquals(null, gap.end("quartzSpent"))
            assertEquals(null, gap.delta("quartzSpent"))
        }
    }

    @Test fun unresolvedBondTotalUsesOnlyTheSelectedPeriodAndReleasesOnWallet() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report(missingBondTotal = true) } }
        click("archive-Wallet")
        compose.runOnIdle {
            assertEquals(
                listOf(
                    Triple(ArchiveDetail.Bonds, "2026-12-01", "2026-12-31"),
                    Triple(ArchiveDetail.Summary, "2026-12-01", "2026-12-31"),
                ),
                fixture.details,
            )
        }
    }

    @Test fun olderMissingTotalsDoNotKeepReloadingTheRecentPeriod() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report(missingBondTotal = true) } }
        click("archive-period")
        click("archive-period-7")
        click("archive-period")
        click("archive-period-0")
        compose.runOnIdle {
            assertEquals(
                listOf(ArchiveDetail.Bonds, ArchiveDetail.Summary, ArchiveDetail.Bonds),
                fixture.details.map {
                    it.first
                },
            )
        }
    }

    @Test fun firstAccountMetricUsesTheSameBondTotalAsTheBondTab() {
        RuntimeEnvironment.setQualifiers("ko-w1105dp-h640dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        compose.onNodeWithText("계정 변동 기록").assertIsDisplayed()
        compose.onNodeWithTag("archive-metric-bond").assertIsSelected()
        compose.onNodeWithTag("archive-reading").assertTextContains("2,158,090 pt", substring = true)
        assertEquals(listOf(ArchiveDetail.Summary), fixture.details.map { it.first })
        click("archive-Bond")
        compose.onNodeWithTag("archive-total-bond").assertIsSelected()
        compose.onNodeWithTag("archive-reading").assertTextContains("2,158,090 pt", substring = true)
    }

    @Test fun bondButtonsFollowSelectionAndDatePreset() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-ledger-rankSum")
        compose.onNodeWithTag("archive-ledger-rankSum").assertIsSelected()
        click("archive-metric-level")
        compose.onNodeWithTag("archive-ledger-rankSum").assertDoesNotExist()
        click("archive-Bond")
        click("archive-metric-b:caster")
        click("archive-ledger-r:caster")
        compose.onNodeWithTag("archive-ledger-r:caster").assertIsSelected()
        click("archive-ledger-b:caster")
        click("archive-metric-s1")
        compose.onNodeWithTag("archive-ledger-r:caster").assertDoesNotExist()
        compose.onNodeWithTag("archive-ledger-rankSum").assertDoesNotExist()
        click("archive-period")
        click("archive-period-7")
        compose.onNodeWithText("7일 증감").assertExists()
    }

    @Test fun dashboardOpensReport() {
        var count = 0
        val base = DashboardUiFixture()
        compose.setContent {
            FGATheme { AccountDashboardContent(base.data, base.names, "은하", {}, {}, openArchive = { count++ }) }
        }
        click("dashboard-archive")
        compose.runOnIdle { assertEquals(1, count) }
    }

    @Test fun requestsIncludeBaselineButGroupingAndPointChangesReuseValues() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        compose.setContent { FGATheme { fixture.Report() } }
        click("archive-period")
        click("archive-period-7")
        click("archive-Bond")
        click("archive-changes")
        click("archive-previous")
        click("archive-interval")
        click("archive-interval-Week")
        click("archive-Inventory")
        compose.runOnIdle {
            assertEquals(
                listOf(
                    Triple(ArchiveDetail.Summary, "2026-12-01", "2026-12-31"),
                    Triple(ArchiveDetail.Summary, "2026-12-24", "2026-12-31"),
                    Triple(ArchiveDetail.Bonds, "2026-12-24", "2026-12-31"),
                    Triple(ArchiveDetail.Items, "2026-12-24", "2026-12-31"),
                ),
                fixture.details,
            )
        }
        click("archive-search-open")
        compose.onNodeWithTag("archive-search").performTextInput("토큰")
        hold("archive-metric-i9900")
        compose.onNodeWithTag("archive-picked-i9900").assertExists()
        click("archive-account")
        compose.onNodeWithText("あおい").performClick()
        compose.onNodeWithTag("archive-empty").assertExists()
        compose.onNodeWithTag("archive-picked-i9900").assertDoesNotExist()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ArchiveScreenshotTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private fun shot(w: Int, h: Int, dark: Boolean = false, tag: String? = null, language: String = "ko") {
        val fixture = ReportFixture()
        compose.shoot("archive", "report", w, h, dark, language, density = "mdpi", beforeCapture = {
            fun tap(key: String) {
                if (key.startsWith("metric-") || key.startsWith("folder-")) {
                    compose.onNodeWithTag("archive-list").performScrollToNode(hasTestTag("archive-$key"))
                }
                compose.onNodeWithTag("archive-$key").performClick()
            }
            when (tag) {
                "compare" -> {
                    tap("Inventory")
                    tap("folder-Materials")
                    compose.onNodeWithTag("archive-list").performScrollToNode(hasTestTag("archive-metric-i6510"))
                    compose.onNodeWithTag("archive-metric-i6510").performTouchInput { longClick() }
                    tap("metric-i6511")
                    tap("metric-i6512")
                    if (w < h) tap("show-chart")
                }

                "class" -> {
                    tap("Bond")
                    tap("metric-b:caster")
                    tap("ledger-r:caster")
                }

                "loss" -> {
                    tap("Wallet")
                    tap("metric-16")
                    tap("changes")
                }

                null -> Unit

                else -> compose.onNodeWithTag(tag).performClick()
            }
        }) { fixture.Report(w > 360) }
    }

    @Test fun wideClass() = shot(1260, 540, false, "class", "ja")

    @Test fun compare() = shot(1024, 640, false, "compare")

    @Test fun wideAccount() = shot(1105, 640)

    @Test fun wideInventory() = shot(1105, 641, false, "archive-Inventory")

    @Test fun wideLoss() = shot(1105, 642, false, "loss")

    @Test fun smallCompare() = shot(360, 780, false, "compare")

    @Test fun compactEnglish() = shot(640, 360, false, "archive-Bond", "en")

    @Test fun inventory() = shot(360, 1260, false, "archive-Inventory")

    @Test fun phone() = shot(360, 800)

    @Test fun phoneWide() = shot(840, 360, true, "archive-Wallet")

    @Test fun tablet() = shot(1280, 720, false, "archive-Bond")

    @Test fun tabletPortrait() = shot(720, 1280, true, "compare", "ja")

    @Test fun guideDashboardKr() = dashboard("ko", 412, 782)

    @Test fun guideDashboardEn() = dashboard("en", 412, 782)

    @Test fun guideDashboardJa() = dashboard("ja", 412, 782)

    @Test fun smallDashboard() = dashboard("ko", 320, 640)

    private fun dashboard(language: String, width: Int, height: Int) {
        val base = DashboardUiFixture()
        val name = when (language) {
            "en" -> "Demo"
            "ja" -> "見本"
            else -> "예시"
        }
        val data = base.data.copy(
            profile = mapOf("name" to name),
            game = JsonObject(base.data.game.orEmpty() + ("actRecoverAt" to JsonPrimitive(0))),
            lastUpdateTime = System.currentTimeMillis() / 1000 - 124,
        )
        val labels = when (language) {
            "en" -> listOf("Summon Ticket", "Storm Pod", "Bronze Sapling")
            "ja" -> listOf("呼符", "ストーム・ポッド", "青銅の苗木")
            else -> listOf("호부", "스톰 포드", "청동색 묘목")
        }
        val examples = listOf(4001L, 49L, 103L).zip(labels).toMap()
        val names = base.names.copy(items = base.names.items + examples)
        compose.shoot("archive", "dashboard", width, height, locale = language, density = "mdpi") {
            CompositionLocalProvider(LocalNavigateBack provides {}) {
                base.Icons { AccountDashboardContent(data, names, name, {}, {}, friendCount = 3) }
            }
        }
    }
}
