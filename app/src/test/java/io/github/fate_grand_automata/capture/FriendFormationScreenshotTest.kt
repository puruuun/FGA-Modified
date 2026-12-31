package io.github.fate_grand_automata.capture

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.ui.log.LocalLogIconLoader
import io.github.fate_grand_automata.ui.log.localIconLoader
import io.github.fate_grand_automata.ui.more.FriendManagerContent
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32])
class FriendFormationScreenshotTest {
    private val ui = createComposeRule()

    @get:Rule val rules = screenshotRules(ui)

    private fun shot(width: Int, height: Int, name: String, index: Int, locale: String = "ko", dark: Boolean = false) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loader = localIconLoader(context)
        val roster = formationRoster()
        fun icon(type: String, id: Int, w: Int, h: Int, color: Int) {
            val file = File(context.filesDir, "capture/icons/$type/$id.png")
            file.parentFile!!.mkdirs()
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        for (id in 1..3) icon("servants", id, 64, 64, 0xff5976a8.toInt())
        for (id in 90..91) icon("equipFaces", id, 150, 68, 0xffbe8551.toInt())
        ui.shoot(
            "friend-formations",
            name,
            width,
            height,
            locale = locale,
            dark = dark,
            density = "mdpi",
            beforeCapture = {
                if (index < 0) {
                    ui.onNodeWithTag("friends-filter").performClick()
                    ui.onNodeWithTag("friends-deck-grand").performClick()
                    ui.onNodeWithTag("check-GrandGaps").performClick()
                    ui.onNodeWithTag("grand-class-1").performClick()
                    ui.onNodeWithTag("friend-count").assertIsDisplayed()
                } else {
                    ui.onAllNodesWithTag("friends-row")[0].performClick()
                    ui.onNodeWithTag("friends-overview-button").performClick()
                    ui.onNodeWithTag("overview").performScrollToIndex(index)
                    ui.waitUntil(10000) {
                        ui.onAllNodesWithTag("friend-face-ready").fetchSemanticsNodes().isNotEmpty()
                    }
                    ui.onNodeWithTag(if (index == 0) "classes-Main" else "row-Grand-0").assertIsDisplayed()
                }
            },
        ) {
            CompositionLocalProvider(LocalLogIconLoader provides loader) {
                FriendManagerContent(
                    null,
                    friendTestNames(),
                    FRIEND_NOW,
                    listOf(formationAccount(roster, "JP")),
                    "JP",
                )
            }
        }
    }

    @Test fun regular() = shot(1280, 720, "Overview", 0)

    @Test fun phone() = shot(360, 800, "Phone", 0)

    @Test fun grand() = shot(1260, 540, "Grand", 8)

    @Test fun widePanel() = shot(1280, 720, "Check", -1)

    @Test fun japanesePanel() = shot(840, 600, "Check", -1, locale = "ja", dark = true)
}
