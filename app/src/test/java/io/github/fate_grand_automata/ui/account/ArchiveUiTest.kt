package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.archive.ArchiveBond
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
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
    val details = mutableListOf<Triple<ArchivePart, String?, String?>>()
    private val names = base.names.copy(
        itemData = base.names.itemData + mapOf(
            9900L to AtlasBasic(9900, "토큰", "eventItem"),
            6511L to AtlasBasic(6511, "샘플 재료 A", "skillLvUp"),
            6512L to AtlasBasic(6512, "샘플 재료 B", "skillLvUp"),
        ),
    )
    private val days = (1L..31L).filter { it != 15L }.map { d ->
        val gold = 120 + d % 9
        val values =
            (RESOURCE_ORDER + FRUIT_ORDER.map { it.toString() }).associateWith { d + 5 } +
                mapOf(
                    "level" to 154L,
                    "maxAp" to 143L,
                    "login" to 1250 + d,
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

    @Composable fun Report(multi: Boolean = true) {
        base.Icons {
            ArchiveContent(
                if (multi) listOf(account, other) else listOf(account),
                selected.value, if (selected.value == account) days else emptyList(), names, false,
                {
                    selected.value = if (it == "b") other else account
                }, {}, {}, {}, { part, a, b -> details.add(Triple(part, a, b)) },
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

    @Test fun singleAccountRetainsBondAndComparisonAndCapsSelection() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = ReportFixture()
        val restore = StateRestorationTester(compose)
        restore.setContent { FGATheme { fixture.Report(false) } }
        compose.onNodeWithTag("archive-account").assertDoesNotExist()
        click("archive-Bond")
        click("archive-metric-b:caster")
        click("archive-metric-s1")
        compose.onNodeWithTag("archive-reading").assertTextContains("662,090", substring = true)
        click("archive-compare")
        click("archive-picker")
        click("archive-clear")
        compose.onNodeWithTag("archive-apply").assertIsNotEnabled()
        click("archive-choice-2")
        click("archive-choice-16")
        click("archive-choice-teapots")
        compose.onNodeWithTag("archive-choice-3").assertIsNotEnabled()
        click("archive-apply")
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("archive-picked-teapots").assertExists()
        click("archive-overview")
        compose.onNodeWithTag("archive-Bond").assertIsSelected()
        compose.onNodeWithTag("archive-reading").assertTextContains("662,090", substring = true)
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
        click("archive-compare")
        compose.runOnIdle {
            assertEquals(
                listOf(
                    Triple(ArchivePart.Summary, "2026-12-01", "2026-12-31"),
                    Triple(ArchivePart.Summary, "2026-12-24", "2026-12-31"),
                    Triple(ArchivePart.Bonds, "2026-12-24", "2026-12-31"),
                    Triple(ArchivePart.Items, "2026-12-24", "2026-12-31"),
                ),
                fixture.details,
            )
        }
        click("archive-picker")
        click("archive-clear")
        compose.onNodeWithTag("archive-search").performTextInput("토큰")
        click("archive-choice-i9900")
        click("archive-apply")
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
            tag?.let { compose.onNodeWithTag(it).performClick() }
        }) { fixture.Report(w > 360) }
    }

    @Test fun compare() = shot(1024, 640, false, "archive-compare")

    @Test fun inventory() = shot(360, 1260, false, "archive-Inventory")

    @Test fun phone() = shot(360, 800)

    @Test fun phoneWide() = shot(840, 360, true, "archive-Wallet")

    @Test fun tablet() = shot(1280, 720, false, "archive-Bond")

    @Test fun tabletPortrait() = shot(720, 1280, true, "archive-compare", "ja")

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
