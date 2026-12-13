package io.github.fate_grand_automata.capture

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import io.github.fate_grand_automata.scripts.capture.Friend
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.FriendSlot
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.more.FriendManagerContent
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w360dp-h800dp-hdpi")
class FriendNameColourUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @Test fun taggedFriendNameIsDrawnWithoutTheTagAndInItsColour() {
        val slot = FriendSlot(101, 1, 1, lv = 90, np = 5, skills = listOf(10, 10, 9))
        val friend =
            Friend("1", "[FF69B4]Pinky", 120, "123,456,789", listOf(101L), listOf(201L), FRIEND_NOW - 300, listOf(slot))
        val roster = FriendRoster(FRIEND_NOW - 600, mapOf("1" to friend))
        compose.setContent {
            FGATheme(darkTheme = false) { FriendManagerContent(roster, friendTestNames(), FRIEND_NOW) }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("friends-row").fetchSemanticsNodes().isNotEmpty() }
        val texts = compose.onAllNodes(hasText("Pinky", substring = true)).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text) }.flatten()
        val line = texts.filter { it.text == "Lv90 NP5 · Pinky" }
        assertTrue(line.isNotEmpty())
        assertTrue(line.all { it.spanStyles.isNotEmpty() })
        assertTrue(texts.none { it.text.contains("[") })
        compose.onAllNodes(hasText("FF69B4", substring = true)).assertCountEquals(0)
    }
}
