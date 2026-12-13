package io.github.fate_grand_automata.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.ui.skill_maker.SkillMakerEnemyTarget
import io.github.fate_grand_automata.ui.skill_maker.SkillMakerTopRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SkillMakerEnemyTargetScreenshotTest(
    private val widthDp: Int,
    private val heightDp: Int,
    private val dark: Boolean,
    private val locale: String?,
) {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private fun screen(name: String, selected: String) = composeRule.shoot(
        folder = FOLDER,
        name = name,
        widthDp = widthDp,
        heightDp = heightDp,
        dark = dark,
        locale = locale,
    ) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            SkillMakerEnemyTarget(selected = selected, onSelect = {})
        }
    }

    @Test
    fun enemyTargetNormal() = screen("enemy_target_normal", selected = "2")

    @Test
    fun enemyTargetSix() = screen("enemy_target_six", selected = "5")

    @Test
    fun enemyTargetRaid() = screen("enemy_target_raid", selected = "E")

    @Test
    fun mainTopRow() = composeRule.shoot(
        folder = FOLDER,
        name = "main_top_row",
        widthDp = widthDp,
        heightDp = TOP_ROW_HEIGHT_DP,
        dark = dark,
        locale = locale,
    ) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.padding(vertical = 16.dp)) {
                SkillMakerTopRow(
                    commandSpellRemaining = 3,
                    wave = 2,
                    turn = 4,
                    onEnemyTarget = {},
                    onCommandSpell = {},
                    onMasterSkills = {},
                )
            }
        }
    }

    companion object {
        private const val FOLDER = "skill_maker"
        private const val TOP_ROW_HEIGHT_DP = 96

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1} dark={2} locale={3}")
        fun sizes(): List<Array<Any?>> = listOf(
            640 to 360,
            840 to 360,
            1280 to 800,
        ).flatMap { (w, h) ->
            listOf(false, true).flatMap { dark ->
                listOf(null, "ko").map { locale -> arrayOf<Any?>(w, h, dark, locale) }
            }
        }
    }
}
