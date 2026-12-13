package io.github.fate_grand_automata.di.script

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import io.github.fate_grand_automata.scripts.entrypoints.AutoAppendLevel
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.entrypoints.AutoCEEnhance
import io.github.fate_grand_automata.scripts.entrypoints.AutoDetect
import io.github.fate_grand_automata.scripts.entrypoints.AutoFriendGacha
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.entrypoints.AutoLottery
import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.entrypoints.AutoSkillLevel
import io.github.fate_grand_automata.scripts.entrypoints.AutoWeeklyRoute
import io.github.fate_grand_automata.scripts.entrypoints.SupportImageMaker
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.lib_automata.ScreenshotManager

@EntryPoint
@InstallIn(ScriptComponent::class)
interface ScriptEntryPoint {
    fun battle(): AutoBattle
    fun fp(): AutoFriendGacha
    fun giftBox(): AutoGiftBox
    fun lottery(): AutoLottery
    fun supportImageMaker(): SupportImageMaker
    fun ceEnhance(): AutoCEEnhance

    fun servantLevel(): AutoServantLevel

    fun skillLevel(): AutoSkillLevel

    fun appendLevel(): AutoAppendLevel

    fun weeklyRoute(): AutoWeeklyRoute

    fun autoDetect(): AutoDetect

    /** Exposed so the run's Rust engine (issue #568) is unloaded when the run ends. */
    fun supportScoreEngine(): SupportScoreEngine

    /** Exposed so [ScriptComponent]'s cached screenshot can be released when the run ends. */
    fun screenshotManager(): ScreenshotManager
}
