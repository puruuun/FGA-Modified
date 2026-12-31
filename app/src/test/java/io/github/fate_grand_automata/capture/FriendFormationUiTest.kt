package io.github.fate_grand_automata.capture

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.Friend
import io.github.fate_grand_automata.scripts.capture.FriendBondEffect
import io.github.fate_grand_automata.scripts.capture.FriendCe
import io.github.fate_grand_automata.scripts.capture.FriendGrandSlot
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.FriendSlot
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.more.FriendManagerAccount
import io.github.fate_grand_automata.ui.more.FriendManagerContent
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun formationRoster(): FriendRoster {
    val servant = FriendSlot(1, 1, 2, 120, 5, listOf(10, 10, 10), listOf(10, 10, 10, 10, 10), 90, 4, 100)
    val friend = Friend(
        "11", "첫 프렌드", 170, "001234567", listOf(1, 2, 3), listOf(1, 4, 5), FRIEND_NOW - 300,
        slots = (1L..5L).flatMap { deck ->
            (0..8).filterNot { it == 8 && deck == 4L }.map { cls ->
                servant.copy(deckId = deck, classId = cls, svtId = if (cls == 1) 2 else 1)
            }
        },
        grandSlots = (2..9).map { seat ->
            FriendGrandSlot(
                10000 + seat, 3, 110, 3, listOf(10, 10, 9), listOf(10, null, 10, null, null),
                FriendCe(90, 4, 100), FriendCe(91, 1, 30), bondEffect = FriendBondEffect.NpCharge,
            )
        },
        grandKnown = true,
        boardScores = List(9) { if (it == 0) 62 else 40 } + List(9) { if (it == 0) 16 else 0 },
    )
    val missing = friend.copy(
        userId = "12",
        name = "두 번째",
        friendCode = null,
        eventDeckIds = listOf(4, 5, 6),
        grandKnown = false,
        grandSlots = emptyList(),
        boardScores = emptyList(),
        slots = emptyList(),
    )
    return FriendRoster(FRIEND_NOW, listOf(friend, missing).associateBy { it.userId })
}

internal fun formationAccount(roster: FriendRoster, server: String) = FriendManagerAccount(
    CaptureAccount(
        server,
        server,
        AccountSummary.from(dashboardState("userGame" to """[{"lv":160}]"""), FRIEND_NOW),
        FRIEND_NOW,
        server,
    ),
    roster,
)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w1024dp-h600dp-mdpi")
class FriendFormationUiTest {
    private val ui = createComposeRule()

    @get:Rule val rules = screenshotRules(ui)

    private fun start(width: Int = 1024, height: Int = 600, jp: Boolean = false) {
        RuntimeEnvironment.setQualifiers("ko-w${width}dp-h${height}dp-notnight-mdpi")
        val roster = formationRoster()
        val accounts = listOf(formationAccount(roster, "KR"), formationAccount(roster, "JP"))
        ui.setContent {
            FGATheme { FriendManagerContent(null, friendTestNames(), FRIEND_NOW, accounts, if (jp) "JP" else "KR") }
        }
    }

    private fun node(tag: String) = ui.onNodeWithTag(tag)
    private fun tap(tag: String) = node(tag).performClick()
    private fun inside(tag: String, text: String) = ui.onNode(
        hasText(text) and hasAnyAncestor(hasTestTag(tag)),
        useUnmergedTree = true,
    )

    @Test fun sidePanelListsUniqueFriendsAndCopiesOnlyDigits() {
        start()
        node("check-UniqueDecks").assertDoesNotExist()
        tap("friends-filter")
        tap("check-UniqueDecks")
        node("friends-result-count").assertTextEquals("1명")
        node("friends-servant").assertDoesNotExist()
        tap("friends-close")
        node("check-UniqueDecks").assertDoesNotExist()
        ui.onAllNodesWithTag("formation-person").assertCountEquals(1)
        inside("formation-person", "첫 프렌드").assertIsDisplayed()
        inside("formation-person", "고유 편성 5/6").assertIsDisplayed()
        inside("formation-person", "일반 3 · 이벤트 3 · 중복 1").assertIsDisplayed()
        tap("friends-copy")
        ui.runOnIdle {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            assertEquals("001234567", clipboard.primaryClip?.getItemAt(0)?.text.toString())
        }
        node("all-formations").assertDoesNotExist()
        tap("friends-overview-button")
        node("all-formations").assertIsDisplayed()
        tap("detail-back")
        node("friend-count").assertTextEquals("1명")
    }

    @Test fun narrowChangesAreDraftedAndUseTheSelectedEventClass() {
        start(360, 800)
        tap("friends-filter")
        tap("friends-deck-event")
        tap("check-ClassGaps")
        node("class-8").assertIsSelected()
        node("friends-apply").assertTextEquals("2명 보기")
        tap("friends-panel-x")
        node("friend-count").assertDoesNotExist()
        tap("friends-filter")
        node("friends-deck-main").assertIsSelected()
        tap("check-ClassGaps")
        node("friends-apply").assertTextEquals("1명 보기")
        tap("friends-deck-event")
        tap("friends-apply")
        node("friend-count").assertTextEquals("2명")
        ui.onNodeWithText("이벤트 2번 미편성", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithText("코드 미확인", useUnmergedTree = true).assertIsDisplayed()
        ui.onAllNodesWithTag("friends-copy").assertCountEquals(1)
        tap("formation")
        tap("select-Grand")
        node("people").assertDoesNotExist()
        node("friends-list").assertIsDisplayed()
    }

    @Test fun grandSeatsAndFiltersFollowTheAccountAndExcludeUnknownRows() {
        start(jp = true)
        tap("friends-filter")
        tap("friends-deck-grand")
        node("check-UniqueDecks").assertDoesNotExist()
        tap("check-GrandGaps")
        node("grand-class-11").performScrollTo().assertIsDisplayed()
        tap("grand-class-1")
        node("friends-result-count").assertTextEquals("1명")
        ui.onNodeWithText("미확인 1명 제외", substring = true).assertIsDisplayed()
        tap("grand-class-2")
        node("friends-result-count").assertTextEquals("0명")
        tap("grand-class-11")
        tap("friends-close")
        inside("formation-person", "관위 8/11").assertIsDisplayed()
        inside("formation-person", "엑스트라 4 미편성").assertIsDisplayed()
        tap("friends-account")
        ui.onNodeWithText("KR").performClick()
        node("people").assertDoesNotExist()
        tap("friends-filter")
        tap("friends-deck-grand")
        tap("check-GrandGaps")
        node("grand-class-9").assertExists()
        node("grand-class-10").assertDoesNotExist()
        tap("friends-close")
        inside("formation-person", "관위 8/9").assertIsDisplayed()
    }

    @Test fun swappedKeysOpenTheSelectedFriendByUserId() {
        val roster = formationRoster()
        val swapped = roster.copy(
            friends = mapOf("12" to roster.friends.getValue("11"), "11" to roster.friends.getValue("12")),
        )
        ui.setContent { FGATheme { FriendManagerContent(swapped, friendTestNames(), FRIEND_NOW) } }
        ui.onAllNodesWithTag("friends-row")[0].performClick()
        ui.onNodeWithText("친구 코드 001,234,567").assertIsDisplayed()
        tap("friends-overview-button")
        inside("all-formations", "첫 프렌드").assertIsDisplayed()
        inside("all-formations", "친구 코드 001,234,567").assertIsDisplayed()
    }

    @Test fun expandedRowOpensOneScrollableOverviewWithImagesSkillsAndBothBoards() {
        start(1280, 720, jp = true)
        ui.onAllNodesWithTag("friends-row")[0].performClick()
        val code = ui.onNodeWithText("친구 코드 001,234,567").fetchSemanticsNode().boundsInRoot
        val copy = node("friends-copy").fetchSemanticsNode().boundsInRoot
        assertTrue(copy.left - code.right in -5f..12f)
        tap("friends-overview-button")
        node("classes-Main").assertIsDisplayed()
        inside("cell-Main-0-1", "샘플 세이버").assertIsDisplayed()
        inside("cell-Main-0-1", "어펜드 10/10/10/10/10").assertIsDisplayed()
        val face = ui.onNode(
            hasTestTag("ce-face") and hasAnyAncestor(hasTestTag("cell-Main-0-1")),
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        assertTrue(face.width > face.height * 2)
        assertTrue(face.bottom <= inside("cell-Main-0-1", "샘플 예장 하나").fetchSemanticsNode().boundsInRoot.top)
        node("overview").performScrollToIndex(4)
        inside("cell-Event-0-1", "샘플 세이버").assertIsDisplayed()
        inside("cell-Event-1-8", "미편성").assertIsDisplayed()
        node("overview").performScrollToIndex(8)
        node("count-Grand").assertTextEquals("8/11")
        inside("cell-Grand-0-1", "샘플 예장 둘").assertIsDisplayed()
        inside("cell-Grand-0-1", "인연: NP 차지").assertIsDisplayed()
        node("overview").performScrollToIndex(12)
        inside("score-class-1", "62 / 62").assertIsDisplayed()
        inside("score-grand-1", "16 / 16").assertIsDisplayed()
        inside("score-grand-9", "0 / 16").assertIsDisplayed()
        node("score-grand-10").assertDoesNotExist()
        tap("detail-back")
        node("friends-expanded").assertIsDisplayed()
    }

    @Test fun refreshDoesNotLeakAnOldFriendIntoNewRows() {
        val roster = mutableStateOf(formationRoster())
        ui.setContent { FGATheme { FriendManagerContent(roster.value, friendTestNames(), FRIEND_NOW) } }
        ui.onAllNodesWithTag("friends-row")[0].performClick()
        tap("friends-overview-button")
        node("all-formations").assertIsDisplayed()
        ui.runOnIdle { roster.value = FriendRoster(friends = mapOf("12" to roster.value.friends.getValue("12"))) }
        node("all-formations").assertDoesNotExist()
        ui.runOnIdle { roster.value = formationRoster() }
        node("all-formations").assertDoesNotExist()
        node("friends-list").assertIsDisplayed()
    }
}
