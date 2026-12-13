package io.github.fate_grand_automata.ui.log

import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.capture.AtlasBasic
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
@Config(sdk = [36])
class BattleDropNamesScreenshotTest {
    private val rule = createComposeRule()

    @get:Rule val rules = screenshotRules(rule)

    @Test fun gainsBlock360() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val base = localIconNames(context)
        val ids = listOf(9701500L, 9707500L, 9500100L)
        ids.forEach {
            val target = File(context.filesDir, "capture/icons/servants/$it.png")
            target.parentFile!!.mkdirs()
            File(context.filesDir, "capture/icons/6510.png").copyTo(target, overwrite = true)
        }
        val names = base.copy(
            servants = battleDropNames.servants,
            svtData = battleDropNames.svtData.mapValues { (id, row) ->
                if (id in
                    ids
                ) {
                    AtlasBasic(row.id, row.name, row.type, row.className, icon = "https://example.invalid/$id.png")
                } else {
                    row
                }
            },
        )
        rule.shoot("log-ember-names", "gains", 360, 500, false, "ko", beforeCapture = {
            rule.waitUntil(10_000) {
                rule.onAllNodesWithTag("log-icon-loaded", useUnmergedTree = true).fetchSemanticsNodes().size >=
                    3
            }
            rule.onNodeWithTag("resource:1:9701500").assertExists()
        }) {
            CompositionLocalProvider(LocalLogIconLoader provides localIconLoader(context)) {
                LazyColumn { gainsContent(battleDropGains(), names) }
            }
        }
    }
}
