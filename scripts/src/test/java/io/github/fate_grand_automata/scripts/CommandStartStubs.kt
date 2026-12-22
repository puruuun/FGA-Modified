package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.CommandStartLines
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.scripts.prefs.IExecutionProfile
import io.mockk.every

fun legacyCondition(
    position: Int,
    required: Int = 2,
    buster: Int = 0,
    arts: Int = 0,
    quick: Int = 0,
    combine: CommandStartCombineMode = CommandStartCombineMode.And,
) = CommandStartCondition(position, CommandStartLines.fromLegacy(required, buster, arts, quick), combine)

fun IBattleConfig.stubStartConditions(conditions: List<CommandStartCondition>, vararg profiles: IExecutionProfile) {
    every { commandStartConditions } returns conditions
    profiles.forEachIndexed { offset, profile -> every { executionProfile(offset + 1) } returns profile }
}
