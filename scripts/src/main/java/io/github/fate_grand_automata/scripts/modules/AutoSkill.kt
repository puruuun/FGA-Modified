package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.models.AutoSkillAction
import io.github.fate_grand_automata.scripts.models.AutoSkillCommand
import io.github.fate_grand_automata.scripts.models.NPUsage
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class AutoSkill @Inject constructor(
    api: IFgoAutomataApi,
    private val execution: BattleExecution,
    private val caster: Caster,
    private val shuffleUntil: ShuffleUntil,
) : IFgoAutomataApi by api {
    private fun act(action: AutoSkillAction) = when (action) {
        is AutoSkillAction.Atk -> {}
        is AutoSkillAction.ShuffleUntil -> shuffleUntil.execute(action)
        is AutoSkillAction.ServantSkill -> caster.castServantSkill(action.skill, action.targets)
        is AutoSkillAction.MasterSkill -> caster.castMasterSkill(action.skill, action.target)
        is AutoSkillAction.CommandSpell -> caster.castCommandSpell(action.skill, action.target)
        is AutoSkillAction.TargetEnemy -> caster.selectEnemyTarget(action.enemy)
        is AutoSkillAction.OrderChange -> caster.orderChange(action)
    }

    fun execute(stage: Int, turn: Int): NPUsage = run(execution.active.skillCommand, stage, turn, withAttack = true)

    fun executePre(command: AutoSkillCommand, stage: Int, turn: Int, withAttack: Boolean): NPUsage =
        run(command, stage, turn, withAttack)

    private fun run(command: AutoSkillCommand, stage: Int, turn: Int, withAttack: Boolean): NPUsage {
        val commandList = command[stage, turn]
        var npUsage = NPUsage.none

        if (commandList.isNotEmpty()) {
            for (action in commandList) {
                if (action is AutoSkillAction.Atk) {
                    if (withAttack) npUsage = action.toNPUsage()
                }

                act(action)
            }
        }

        return npUsage
    }
}
