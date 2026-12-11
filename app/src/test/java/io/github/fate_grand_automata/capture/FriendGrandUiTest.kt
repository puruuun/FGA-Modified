package io.github.fate_grand_automata.capture

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.fate_grand_automata.scripts.capture.FriendBondEffect
import io.github.fate_grand_automata.scripts.capture.FriendCe
import io.github.fate_grand_automata.scripts.capture.FriendFilter
import io.github.fate_grand_automata.scripts.capture.FriendFormation
import io.github.fate_grand_automata.scripts.capture.FriendGrandSlot
import io.github.fate_grand_automata.scripts.capture.FriendLogin
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.ui.more.FriendFilterPanel
import io.github.fate_grand_automata.ui.more.FriendManagerContent
import io.github.fate_grand_automata.ui.more.servantPickerName
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun grandTestRoster(): FriendRoster {
    val base = syntheticRoster()
    return base.copy(
        friends = base.friends.mapValues { (id, friend) ->
            friend.copy(
                slots = friend.slots.map { it.copy(appends = listOf(5, 5, 5, null, null), grand = true) },
                grandSlots = listOf(
                    FriendGrandSlot(
                        seat = 10000 + id.toInt(), svtId = id.toLong(), lv = 120, np = 5,
                        skills = listOf(10, 10, 10), appends = listOf(5, 5, 5, null, null),
                        ce1 = FriendCe(90, 4, 100), ce3 = FriendCe(91, 2, 60),
                        bondCeId = if (id == "3") null else 9300000,
                        bondEffect = when (id) {
                            "1" -> FriendBondEffect.NpCharge
                            "2" -> FriendBondEffect.Base
                            else -> FriendBondEffect.None
                        },
                    ),
                ),
            )
        },
    )
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h800dp-hdpi")
class FriendGrandUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    private fun awaitRows(count: Int) = compose.waitUntil(10_000) {
        compose.onAllNodesWithTag("friends-row").fetchSemanticsNodes().size == count
    }

    private fun grand(width: Int, height: Int) =
        compose.shoot("friend-grand", "GrandFormation", width, height, locale = "ko", beforeCapture = {
            awaitRows(5)
            compose.onNodeWithTag("friends-filter").performClick()
            compose.onNodeWithTag("friends-deck-grand").performClick()
            compose.onNodeWithTag(if (width >= 600) "friends-close" else "friends-apply").performClick()
            awaitRows(3)
            compose.onNodeWithText("인연: NP 차지", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("인연: 기본 효과", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("인연: 없음", useUnmergedTree = true).assertIsDisplayed()
            compose.onAllNodesWithTag("friends-ce-line", useUnmergedTree = true).assertCountEquals(6)
        }) { FriendManagerContent(grandTestRoster(), friendTestNames(), FRIEND_NOW) }

    @Test fun grand360() = grand(360, 800)

    @Test fun grand1280() = grand(1280, 800)

    private fun panel(width: Int, height: Int) =
        compose.shoot("friend-grand", "FilterPanel", width, height, locale = "ko", beforeCapture = {
            awaitRows(5)
            compose.onNodeWithTag("friends-filter").performClick()
            compose.onNodeWithTag("friends-login-inactive").performScrollTo().performClick()
            val bounds = compose.onNodeWithTag("friends-filter-panel").fetchSemanticsNode().boundsInRoot
            val density = compose.density.density
            if (width >= 600) {
                assertEquals(360 * density, bounds.width, 2f)
                assertEquals(width * density, bounds.right, 2f)
                assertEquals(0f, bounds.top, 1f)
                assertEquals(height * density, bounds.bottom, 2f)
                val list = compose.onNodeWithTag("friends-list").fetchSemanticsNode().boundsInRoot
                assertTrue(list.right <= bounds.left + 1f)
            } else {
                assertEquals(0f, bounds.top, 1f)
                assertEquals(width * density, bounds.width, 2f)
            }
            compose.onNodeWithTag("friends-login-amount").performScrollTo().assertTextEquals("3")
            // owner 2026-11-10
            val name = compose.onNodeWithTag("friends-name").fetchSemanticsNode()
            val ce = compose.onNodeWithTag("friends-ce").fetchSemanticsNode()
            assertTrue(ce.positionInRoot.y >= name.positionInRoot.y + name.size.height)
            assertEquals(name.positionInRoot.x, ce.positionInRoot.x, 2f)
        }) { FriendManagerContent(grandTestRoster(), friendTestNames(), FRIEND_NOW) }

    @Test fun panel360() = panel(360, 1000)

    @Test fun panel1280() = panel(1280, 800)

    @Test fun panel800x360() = panel(800, 360)

    private fun appends(width: Int, height: Int) =
        compose.shoot("friend-grand", "NormalAppends", width, height, locale = "ko", beforeCapture = {
            awaitRows(5)
            compose.onAllNodesWithTag("friends-appends", useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
                val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                val layout = results.single()
                assertEquals("10/10/10/10/10", layout.layoutInput.text.text)
                assertFalse(layout.layoutInput.text.text.contains("\n"))
                if (width >= 720) assertEquals(1, layout.lineCount) else assertTrue(layout.lineCount > 1)
                assertFalse(layout.hasVisualOverflow)
            }
        }) {
            FriendManagerContent(
                grandTestRoster().let { roster ->
                    roster.copy(
                        friends = roster.friends.mapValues { (_, friend) ->
                            friend.copy(slots = friend.slots.map { it.copy(appends = List(5) { 10 }) })
                        },
                    )
                },
                friendTestNames(),
                FRIEND_NOW,
            )
        }

    @Test fun appends360() = appends(360, 800)

    @Test fun appends1280() = appends(1280, 800)

    @Test fun friendNameMultiCeAndRemovableChipsWork() {
        compose.setContent {
            io.github.fate_grand_automata.ui.FGATheme {
                FriendManagerContent(syntheticRoster(), friendTestNames(), FRIEND_NOW)
            }
        }
        awaitRows(5)
        compose.onNodeWithTag("friends-filter").performClick()
        compose.onNodeWithTag("friends-name").performTextInput("친구 A")
        compose.onNodeWithTag("friends-ce").performScrollTo().performClick()
        compose.onNodeWithText("샘플 예장 하나 (2)").performClick()
        compose.onNodeWithText("샘플 예장 둘 (2)").performClick()
        compose.onNodeWithTag("friends-picker-done").performClick()
        compose.onNodeWithTag("friends-apply").performClick()
        awaitRows(2)
        compose.onNode(hasText("친구 A") and isSelected()).performClick()
        awaitRows(4)
        compose.onNode(hasText("샘플 예장 하나") and isSelected()).performClick()
        awaitRows(2)
        compose.onNode(hasText("샘플 예장 둘") and isSelected()).performClick()
        awaitRows(5)
    }

    @Test fun servantSearchFindsClassTextEvenWhenTheNameDoesNotContainIt() {
        val names = friendTestNames().copy(servants = mapOf(1L to "Alpha", 2L to "Beta", 3L to "Gamma"))
        compose.setContent {
            io.github.fate_grand_automata.ui.FGATheme {
                FriendManagerContent(syntheticRoster(), names, FRIEND_NOW)
            }
        }
        awaitRows(5)
        compose.onNodeWithTag("friends-filter").performClick()
        compose.onNodeWithTag("friends-servant").performClick()
        compose.onNodeWithTag("friends-search").performTextInput("세이버")
        compose.onNodeWithText("(세이버) Beta (2)").assertIsDisplayed()
        compose.onNodeWithText("(캐스터) Alpha (2)").assertDoesNotExist()
    }

    @Test fun allBaseAndExtraClassesHaveKoreanLabels() {
        val classes = listOf(
            "saber", "archer", "lancer", "rider", "caster", "assassin", "berserker",
            "shielder", "ruler", "avenger", "moonCancer", "alterEgo", "foreigner", "pretender", "beast",
        )
        val names = GameNameMap(
            servants = classes.indices.associate { it.toLong() to "S" },
            servantData = classes.mapIndexed { index, name ->
                index.toLong() to
                    AtlasBasic(index.toLong(), className = name)
            }.toMap(),
        )
        compose.setContent {
            io.github.fate_grand_automata.ui.FGATheme {
                Column { classes.indices.forEach { Text(servantPickerName(names, it.toLong())) } }
            }
        }
        listOf(
            "세이버", "아처", "랜서", "라이더", "캐스터", "어새신", "버서커", "실더", "룰러", "어벤저",
            "문 캔서", "얼터 에고", "포리너", "프리텐더", "비스트",
        ).forEach {
            compose.onNodeWithText("($it) S").assertExists()
        }
    }

    @Test fun classSearchUsesAtlasClassAndUnknownClassesFallBackToRaw() {
        compose.setContent {
            io.github.fate_grand_automata.ui.FGATheme {
                Text(
                    servantPickerName(
                        GameNameMap(
                            servants = mapOf(1L to "샘플"),
                            servantData = mapOf(1L to AtlasBasic(1, className = "newClass")),
                        ),
                        1,
                    ),
                )
            }
        }
        compose.onNodeWithText("(newClass) 샘플").assertExists()
    }

    @Test fun classNamesUseJapaneseResources() {
        RuntimeEnvironment.setQualifiers("ja-w360dp-h800dp-hdpi")
        compose.setContent {
            io.github.fate_grand_automata.ui.FGATheme {
                Text(servantPickerName(friendTestNames(), 2))
            }
        }
        compose.onNodeWithText("(セイバー) 샘플 세이버").assertExists()
    }

    @Test fun restoredAmountClampsAndResetReturnsToDefaults() {
        var current =
            FriendFilter(
                formation = FriendFormation.Grand,
                login = FriendLogin.Inactive,
                loginAmount = 999,
                friendName = "old",
                ceIds = setOf(90),
            )
        compose.setContent {
            var filter by remember { mutableStateOf(current) }
            FriendFilterPanel(
                filter,
                emptyMap(),
                emptyMap(),
                GameNameMap(),
                0,
                onChange = {
                    filter = it
                    current = it
                },
                onReset = {
                    filter = FriendFilter()
                    current = filter
                },
                onDismiss = {},
            )
        }
        compose.onNodeWithTag("friends-login-amount").performScrollTo().assertTextEquals("99")
        compose.onNodeWithTag("friends-login-plus").assertIsNotEnabled()
        compose.onNodeWithText("초기화").performClick()
        assertEquals(FriendFilter(), current)
    }
}
