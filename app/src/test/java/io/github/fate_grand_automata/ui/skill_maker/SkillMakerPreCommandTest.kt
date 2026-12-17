package io.github.fate_grand_automata.ui.skill_maker

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.models.AutoSkillAction
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class SkillMakerPreCommandTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private val core by lazy {
        PrefsCore(PrefMaker(context.getSharedPreferences("skill-maker-pre-command", Context.MODE_PRIVATE)), context)
    }
    private val prefs by lazy { PreferencesImpl(core, CompletedRunsHolder()) }

    private fun configure(
        id: String,
        mode: CommandStartMode = CommandStartMode.CardCount,
        preCommand: String = "",
        command: String = "",
    ) {
        core.forBattleConfig(id).apply {
            commandStartMode.set(mode)
            commandStartSlots.preCommand.set(preCommand)
            execution.skillCommand.set(command)
        }
    }

    private fun editor(id: String, profile: Int, saved: SavedStateHandle = SavedStateHandle()) =
        SkillMakerViewModel(prefs, saved, id, profile)

    @Test
    fun `the pre command editor saves trailing passes back unchanged`() {
        listOf("a,", "a,#,", "a4,", "a,,#,", ",", "a4", "a,b", "a4,#,").forEachIndexed { index, command ->
            val id = "round-trip-$index"
            configure(id, preCommand = command)
            assertEquals(command, editor(id, IBattleConfig.PRE_COMMAND_PROFILE).finish())
        }
    }

    @Test
    fun `a pass added at the end of the pre command is kept on save`() {
        configure("added", preCommand = "a")
        val vm = editor("added", IBattleConfig.PRE_COMMAND_PROFILE)
        vm.nextTurn(AutoSkillAction.Atk.noOp())
        assertEquals("a,", vm.finish())
        vm.nextWave(AutoSkillAction.Atk.noOp())
        assertEquals("a,,#,", vm.finish())
    }

    @Test
    fun `a condition command still drops a trailing pass without an attack`() {
        configure("condition", command = "a,")
        assertEquals("a", editor("condition", 0).finish())
    }

    @Test
    fun `a condition editor counts its wave and turn from the end of the pre command`() {
        configure("offset", preCommand = "a,,#,")
        val vm = editor("offset", 0)
        assertEquals(2, vm.wave.value)
        assertEquals(3, vm.turn.value)
        vm.nextTurn(AutoSkillAction.Atk.noOp())
        assertEquals(2, vm.wave.value)
        assertEquals(4, vm.turn.value)
        assertEquals("", vm.finish())
    }

    @Test
    fun `a restored condition editor adds the pre command offset only once`() {
        configure("restore", preCommand = "a,#,")
        val saved = SavedStateHandle()
        val vm = editor("restore", 0, saved)
        vm.nextWave(AutoSkillAction.Atk.noOp())
        assertEquals(3, vm.wave.value)
        assertEquals(3, vm.turn.value)
        vm.saveState()
        val restored = editor("restore", 0, saved)
        assertEquals(3, restored.wave.value)
        assertEquals(3, restored.turn.value)
    }

    @Test
    fun `no offset without a pre command, in basic mode, or in the pre command editor itself`() {
        configure("blank", preCommand = " ")
        assertEquals(1, editor("blank", 0).turn.value)
        configure("basic", mode = CommandStartMode.Basic, preCommand = "a,")
        assertEquals(1, editor("basic", 0).turn.value)
        configure("itself", preCommand = "a,")
        val pre = editor("itself", IBattleConfig.PRE_COMMAND_PROFILE)
        assertEquals(1, pre.wave.value)
        assertEquals(2, pre.turn.value)
    }

    @Test
    fun `a second condition editor uses the same offset`() {
        configure("second", preCommand = "a,#,")
        val vm = editor("second", 1)
        assertEquals(2, vm.wave.value)
        assertEquals(2, vm.turn.value)
    }

    @Test
    fun `pre command passes count wave passes and every pass`() {
        assertEquals(PreCommandPasses.None, preCommandPasses(""))
        assertEquals(PreCommandPasses(0, 0), preCommandPasses("a"))
        assertEquals(PreCommandPasses(0, 1), preCommandPasses("a,"))
        assertEquals(PreCommandPasses(1, 1), preCommandPasses("a,#,"))
        assertEquals(PreCommandPasses(1, 2), preCommandPasses("a,,#,"))
        assertEquals(PreCommandPasses(0, 1), preCommandPasses(","))
    }
}
