package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.fate_grand_automata.capture.QuestRecordsState
import io.github.fate_grand_automata.capture.RecordNameStatus
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// #730
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class QuestRecordsScreenshotTest(private val width: Int, private val dark: Boolean, private val locale: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}dp_dark={1}_{2}")
        fun cases() = listOf(
            arrayOf<Any>(360, false, "ko"),
            arrayOf<Any>(360, true, "ko"),
            arrayOf<Any>(360, false, "ja"),
            arrayOf<Any>(1280, false, "ko"),
            arrayOf<Any>(1280, true, "ko"),
        )
    }
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val fixture by lazy { DashboardUiFixture() }

    private fun shot(name: String, state: QuestRecordsState, readyTag: String, then: () -> Unit = {}) =
        compose.shoot("dashboard-730", name, width, if (width >= 840) 900 else 1600, dark, locale, beforeCapture = {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag(readyTag).fetchSemanticsNodes().isNotEmpty() }
            then()
        }) {
            CompositionLocalProvider(LocalNavigateBack provides {}) {
                AccountDashboardContent(
                    fixture.data.copy(hasQuestRecords = true),
                    fixture.names,
                    "샘플 별명",
                    {},
                    {},
                    initialSection = DashboardBlockId.QUEST_RECORDS,
                    userId = "synthetic",
                    questRecords = questSource(state),
                )
            }
        }

    @Test fun withNames() =
        shot("QuestRecords", QuestRecordsState(questRecordsFixture(), RecordNameStatus.Ready), "quest:93000001")

    @Test fun numbersOnly() = shot(
        "QuestRecordsNumbers",
        QuestRecordsState(questRecordsFixture(names = false), RecordNameStatus.Missing),
        "quest:93000001",
    )

    @Test fun loading() = shot("QuestRecordsLoading", QuestRecordsState(), "quest-records-loading")

    @Test fun searchOpen() =
        shot("QuestRecordsSearch", QuestRecordsState(questRecordsFixture(), RecordNameStatus.Ready), "quest:93000001") {
            compose.onNodeWithTag("quest-search-open").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("quest-search").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("quest-search").performTextInput("오행산")
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("quest:93000001").fetchSemanticsNodes().isEmpty() }
        }
}
