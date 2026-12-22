package io.github.fate_grand_automata.ui.skill_maker

import io.github.fate_grand_automata.scripts.models.AutoSkillCommand

data class PreCommandPasses(val waves: Int, val turns: Int) {
    companion object {
        val None = PreCommandPasses(0, 0)
    }
}

// owner 2026-12-17, docs/design/0035-command-start-conditions.md
fun preCommandPasses(preCommand: String): PreCommandPasses {
    if (preCommand.isBlank()) return PreCommandPasses.None
    val stages = runCatching { AutoSkillCommand.parse(preCommand).stages }.getOrNull() ?: return PreCommandPasses.None
    return PreCommandPasses(stages.size - 1, stages.sumOf { it.size } - 1)
}
