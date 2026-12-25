package io.github.fate_grand_automata.di.script

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.accessibility.AccessibilityGestures
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.FgoAutomataApi
import io.github.fate_grand_automata.scripts.FgoGameAreaManager
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.ScriptAreaTransforms
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.GiftCountEngine
import io.github.fate_grand_automata.scripts.modules.NpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.RealSupportScreen
import io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SupportScreen
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.supportSelection.EngineSupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.ISupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.bondEngineFor
import io.github.fate_grand_automata.sensing.giftCountEngineFor
import io.github.fate_grand_automata.sensing.npTurnsEngineFor
import io.github.fate_grand_automata.sensing.skillLevelEngineFor
import io.github.fate_grand_automata.sensing.supportNpLevelEngineFor
import io.github.fate_grand_automata.sensing.supportScoreEngine
import io.github.fate_grand_automata.sensing.weeklyEngineFor
import io.github.fate_grand_automata.shizuku.ShizukuGestures
import io.github.fate_grand_automata.util.StorageReaderDiagnostics
import io.github.lib_automata.ExitManager
import io.github.lib_automata.GameAreaManager
import io.github.lib_automata.GestureService
import io.github.lib_automata.PlatformImpl
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Named
import javax.inject.Provider

@Module
@InstallIn(ScriptComponent::class)
abstract class ScriptsModule {
    @ScriptScope
    @Binds
    abstract fun bindCaptureFeed(
        feed: io.github.fate_grand_automata.capture.CaptureBattleFeed,
    ): io.github.fate_grand_automata.scripts.capture.ICaptureFeed
    companion object {
        @ScriptScope
        @Provides
        fun provideGameAreaManager(platformImpl: PlatformImpl): GameAreaManager = FgoGameAreaManager(
            gameSizeWithBorders = platformImpl.windowRegion.size,
            offset = { platformImpl.windowRegion.location },
        )

        // #774
        const val NATIVE_READER = "nativeReader"

        @Provides
        @Named(NATIVE_READER)
        fun provideNativeReader(): Boolean = BuildConfig.NATIVE_READER

        // #568
        @ScriptScope
        @Provides
        fun provideSupportScoreEngine(
            @ApplicationContext context: Context,
            exitManager: ExitManager,
            @Named(NATIVE_READER) nativeReader: Boolean,
        ): SupportScoreEngine = supportScoreEngine(context, nativeReader) { exitManager.isExitRequested }

        @ScriptScope
        @Provides
        fun provideSupportNpLevelEngine(scoreEngine: SupportScoreEngine): SupportNpLevelEngine =
            supportNpLevelEngineFor(scoreEngine)

        @ScriptScope
        @Provides
        fun provideSkillLevelEngine(scoreEngine: SupportScoreEngine): SkillLevelEngine =
            skillLevelEngineFor(scoreEngine)

        @ScriptScope
        @Provides
        fun provideNpTurnsEngine(scoreEngine: SupportScoreEngine): NpTurnsEngine = npTurnsEngineFor(scoreEngine)

        @ScriptScope
        @Provides
        fun provideBondEngine(scoreEngine: SupportScoreEngine): BondEngine = bondEngineFor(scoreEngine)

        // #811
        @ScriptScope
        @Provides
        fun provideWeeklyEngine(scoreEngine: SupportScoreEngine): WeeklyEngine =
            RunEndingWeeklyEngine(weeklyEngineFor(scoreEngine))

        @ScriptScope
        @Provides
        fun provideGiftCountEngine(scoreEngine: SupportScoreEngine): GiftCountEngine = giftCountEngineFor(scoreEngine)

        @ScriptScope
        @Provides
        fun provideGestures(
            prefsCore: PrefsCore,
            accessibilityGestures: Provider<AccessibilityGestures>,
            shizukuGestures: Provider<ShizukuGestures>,
        ): GestureService = if (prefsCore.useShizuku.get() || prefsCore.useRootControl.get()) {
            shizukuGestures.get()
        } else {
            accessibilityGestures.get()
        }
    }

    @ScriptScope
    @Binds
    abstract fun api(api: FgoAutomataApi): IFgoAutomataApi

    @ScriptScope
    @Binds
    abstract fun scriptAreaTransforms(scriptAreaTransforms: ScriptAreaTransforms): IScriptAreaTransforms

    @ScriptScope
    @Binds
    abstract fun supportScreen(screen: RealSupportScreen): SupportScreen

    @ScriptScope
    @Binds
    abstract fun bindWeeklyRouteSession(
        session: io.github.fate_grand_automata.runner.WeeklyRouteSession,
    ): io.github.fate_grand_automata.scripts.weekly.IWeeklyRouteSession

    @ScriptScope
    @Binds
    abstract fun bindPatternFileLoader(
        loader: io.github.fate_grand_automata.imaging.PatternFileLoader,
    ): io.github.fate_grand_automata.scripts.weekly.IPatternFileLoader

    @ScriptScope
    @Binds
    abstract fun bindReaderDiagnostics(diagnostics: StorageReaderDiagnostics): IReaderDiagnostics

    // #811
    @ScriptScope
    @Binds
    abstract fun bindSupportScoreReader(reader: EngineSupportScoreReader): ISupportScoreReader

    @ScriptScope
    @Binds
    abstract fun bindWeeklyPanelDiagnostics(
        diagnostics: io.github.fate_grand_automata.util.WeeklyPanelDiagnostics,
    ): io.github.fate_grand_automata.scripts.weekly.IWeeklyPanelDiagnostics
}
