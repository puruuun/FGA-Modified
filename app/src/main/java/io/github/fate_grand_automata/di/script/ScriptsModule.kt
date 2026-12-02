package io.github.fate_grand_automata.di.script

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.accessibility.AccessibilityGestures
import io.github.fate_grand_automata.sensing.bondEngineFor
import io.github.fate_grand_automata.sensing.weeklyEngineFor
import io.github.fate_grand_automata.sensing.giftCountEngineFor
import io.github.fate_grand_automata.sensing.npTurnsEngineFor
import io.github.fate_grand_automata.sensing.skillLevelEngineFor
import io.github.fate_grand_automata.sensing.supportNpLevelEngineFor
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.modules.GiftCountEngine
import io.github.fate_grand_automata.scripts.modules.NpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.sensing.supportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.imaging.TesseractOcrService
import io.github.fate_grand_automata.util.StorageReaderDiagnostics
import io.github.fate_grand_automata.scripts.FgoAutomataApi
import io.github.fate_grand_automata.scripts.FgoGameAreaManager
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.ScriptAreaTransforms
import io.github.fate_grand_automata.scripts.modules.RealSupportScreen
import io.github.fate_grand_automata.scripts.modules.SupportScreen
import io.github.fate_grand_automata.scripts.supportSelection.ISupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.EngineFirstSupportScoreReader
import io.github.lib_automata.ExitManager
import io.github.lib_automata.GameAreaManager
import io.github.lib_automata.GestureService
import io.github.lib_automata.OcrService
import io.github.lib_automata.PlatformImpl
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Named

@Module
@InstallIn(ScriptComponent::class)
abstract class ScriptsModule {
    @ScriptScope
    @Binds
    abstract fun bindCaptureFeed(feed: io.github.fate_grand_automata.capture.CaptureBattleFeed): io.github.fate_grand_automata.scripts.capture.ICaptureFeed
    companion object {
        @ScriptScope
        @Provides
        fun provideGameAreaManager(platformImpl: PlatformImpl): GameAreaManager =
            FgoGameAreaManager(
                gameSizeWithBorders = platformImpl.windowRegion.size,
                offset = { platformImpl.windowRegion.location }
            )

        /** Whether this build packages the Rust engine; a parameter of the engine provider so a test can pass either value (#774). */
        const val NATIVE_READER = "nativeReader"

        @Provides
        @Named(NATIVE_READER)
        fun provideNativeReader(): Boolean = BuildConfig.NATIVE_READER

        // Issue #568: one engine per run, unloaded by ScriptManager when the run's component ends.
        // exitManager is this component's scoped instance, the one the run's EntryPoint.stop() exits;
        // isExitRequested, unlike checkExitRequested, does not wait while the run is paused.
        @ScriptScope
        @Provides
        fun provideSupportScoreEngine(
            @ApplicationContext context: Context,
            exitManager: ExitManager,
            @Named(NATIVE_READER) nativeReader: Boolean,
        ): SupportScoreEngine =
            supportScoreEngine(context, nativeReader) { exitManager.isExitRequested }

        // The NP level read shares the score engine's model and lifecycle: the same object when the
        // engine can read it, so RunEngines' close of the score engine closes both.
        @ScriptScope
        @Provides
        fun provideSupportNpLevelEngine(scoreEngine: SupportScoreEngine): SupportNpLevelEngine =
            supportNpLevelEngineFor(scoreEngine)

        // The skill level reads share the same model and lifecycle the same way.
        @ScriptScope
        @Provides
        fun provideSkillLevelEngine(scoreEngine: SupportScoreEngine): SkillLevelEngine =
            skillLevelEngineFor(scoreEngine)

        // So does the NP type change banner's turns read.
        @ScriptScope
        @Provides
        fun provideNpTurnsEngine(scoreEngine: SupportScoreEngine): NpTurnsEngine =
            npTurnsEngineFor(scoreEngine)

        // So do the bond reads.
        @ScriptScope
        @Provides
        fun provideBondEngine(scoreEngine: SupportScoreEngine): BondEngine =
            bondEngineFor(scoreEngine)

        // So do the weekly route reads. The route spends AP, so a lost engine ends its run (issue #811).
        @ScriptScope
        @Provides
        fun provideWeeklyEngine(scoreEngine: SupportScoreEngine): WeeklyEngine =
            RunEndingWeeklyEngine(weeklyEngineFor(scoreEngine))

        // So do the gift box count reads.
        @ScriptScope
        @Provides
        fun provideGiftCountEngine(scoreEngine: SupportScoreEngine): GiftCountEngine =
            giftCountEngineFor(scoreEngine)
    }

    @ScriptScope
    @Binds
    abstract fun api(api: FgoAutomataApi): IFgoAutomataApi

    @ScriptScope
    @Binds
    abstract fun gestures(gestures: AccessibilityGestures): GestureService

    @ScriptScope
    @Binds
    abstract fun scriptAreaTransforms(scriptAreaTransforms: ScriptAreaTransforms): IScriptAreaTransforms

    @ScriptScope
    @Binds
    abstract fun supportScreen(screen: RealSupportScreen): SupportScreen

    @ScriptScope
    @Binds
    abstract fun bindOcrService(ocrService: TesseractOcrService): OcrService

    @ScriptScope
    @Binds
    abstract fun bindWeeklyRouteSession(session: io.github.fate_grand_automata.runner.WeeklyRouteSession): io.github.fate_grand_automata.scripts.weekly.IWeeklyRouteSession

    @ScriptScope
    @Binds
    abstract fun bindPatternFileLoader(loader: io.github.fate_grand_automata.imaging.PatternFileLoader): io.github.fate_grand_automata.scripts.weekly.IPatternFileLoader

    @ScriptScope
    @Binds
    abstract fun bindReaderDiagnostics(diagnostics: StorageReaderDiagnostics): IReaderDiagnostics

    // Design 0026, D-3: the selection reads with the engine first and falls back to the run's one
    // scoped SupportScoreReader, which stays injectable as itself (the support score scan compares
    // that reader, not this one, with the engine).
    @ScriptScope
    @Binds
    abstract fun bindSupportScoreReader(reader: EngineFirstSupportScoreReader): ISupportScoreReader

    @ScriptScope
    @Binds
    abstract fun bindWeeklyPanelDiagnostics(diagnostics: io.github.fate_grand_automata.util.WeeklyPanelDiagnostics): io.github.fate_grand_automata.scripts.weekly.IWeeklyPanelDiagnostics
}
