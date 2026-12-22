package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import io.github.fate_grand_automata.scripts.models.AutoSkillCommand
import io.github.fate_grand_automata.scripts.models.NPUsage
import io.github.fate_grand_automata.scripts.models.Skill
import io.github.fate_grand_automata.scripts.modules.AutoSkill
import io.github.fate_grand_automata.scripts.modules.BattleExecution
import io.github.fate_grand_automata.scripts.modules.Caster
import io.github.fate_grand_automata.scripts.modules.ShuffleUntil
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test

class AutoSkillPreCommandTest {
    private val caster = mockk<Caster>(relaxed = true)
    private val autoSkill = AutoSkill(
        mockk(relaxed = true),
        mockk<BattleExecution>(relaxed = true),
        caster,
        mockk<ShuffleUntil>(relaxed = true),
    )
    private val command = AutoSkillCommand.parse("a4")

    @Test
    fun `the last pre command turn casts its skills but reports no attack`() {
        assertThat(autoSkill.executePre(command, 0, 0, withAttack = false)).isEqualTo(NPUsage.none)
        verify(exactly = 1) {
            caster.castServantSkill(
                Skill.Servant.A1,
                any<List<io.github.fate_grand_automata.scripts.models.ServantTarget>>(),
            )
        }
    }

    @Test
    fun `an earlier pre command turn reports the attack as written`() {
        assertThat(autoSkill.executePre(command, 0, 0, withAttack = true)).isNotEqualTo(NPUsage.none)
        verify(exactly = 1) {
            caster.castServantSkill(
                Skill.Servant.A1,
                any<List<io.github.fate_grand_automata.scripts.models.ServantTarget>>(),
            )
        }
    }
}
