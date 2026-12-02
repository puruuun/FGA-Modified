package io.github.fate_grand_automata.sensing

import android.content.Context
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.NoBondEngine
import io.github.fate_grand_automata.scripts.modules.GiftCountEngine
import io.github.fate_grand_automata.scripts.modules.NoGiftCountEngine
import io.github.fate_grand_automata.scripts.modules.NoNpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.NoWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.modules.NoSkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.NpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine

/**
 * Owner decision (issue #568, kept by design 0026): users of the public app see nothing of the
 * Rust engine, no setting, text or mode. A build that packages the engine ([BuildConfig.NATIVE_READER]:
 * the beta, the stable build made with -Pfga.native=true, and the rust build type) gives the support selection the real engine.
 * When it cannot load, a run whose score or NP level condition needs it stops with the engine's reason (issue #811), and the
 * other readers use their existing reader. Every other build gets [NoSupportScoreEngine], and [create] (the only path to
 * `System.loadLibrary`) is never called there.
 */
fun supportScoreEngineFor(nativeReader: Boolean, create: () -> SupportScoreEngine): SupportScoreEngine =
    if (nativeReader) create() else NoSupportScoreEngine

/**
 * [nativeReader] is [BuildConfig.NATIVE_READER] in the app (`ScriptsModule.provideNativeReader`); a test passes
 * either value, so the engine build's path is checked on the ci variant too (issue #774). [stopRequested]
 * reaches only the real engine; it must answer without waiting.
 */
fun supportScoreEngine(context: Context, nativeReader: Boolean, stopRequested: () -> Boolean): SupportScoreEngine =
    supportScoreEngineFor(nativeReader) { RustSupportScoreEngine.forApp(context, stopRequested = stopRequested) }

/**
 * The NP level read is the score engine's model, so the run's score engine is also its NP level
 * engine when it can read one ([RustSupportScoreEngine]); every other engine, [NoSupportScoreEngine]
 * included, gives [NoSupportNpLevelEngine]. So the NP level engine exists exactly when the score
 * engine does ([BuildConfig.NATIVE_READER]) and closes with it ([io.github.fate_grand_automata.runner.RunEngines]).
 */
fun supportNpLevelEngineFor(scoreEngine: SupportScoreEngine): SupportNpLevelEngine =
    scoreEngine as? SupportNpLevelEngine ?: NoSupportNpLevelEngine

/**
 * The skill level reads use the score engine's model too, so the run's score engine is its skill level
 * engine when it can read one ([RustSupportScoreEngine]); every other engine gives [NoSkillLevelEngine].
 * It exists exactly when the score engine does and closes with it, as the NP level engine.
 */
fun skillLevelEngineFor(scoreEngine: SupportScoreEngine): SkillLevelEngine =
    scoreEngine as? SkillLevelEngine ?: NoSkillLevelEngine

/**
 * The NP type change banner's turns digit is read on the score engine's model too, so the run's score engine
 * is its NP change turns engine when it can read one ([RustSupportScoreEngine]); every other engine gives
 * [NoNpTurnsEngine]. It exists exactly when the score engine does and closes with it, as the NP level engine.
 */
fun npTurnsEngineFor(scoreEngine: SupportScoreEngine): NpTurnsEngine =
    scoreEngine as? NpTurnsEngine ?: NoNpTurnsEngine

/**
 * The bond screen is read on the score engine's model too, so the run's score engine is its bond engine when it
 * can read one ([RustSupportScoreEngine]); every other engine gives [NoBondEngine]. It exists exactly when the
 * score engine does and closes with it, as the NP level engine.
 */
fun bondEngineFor(scoreEngine: SupportScoreEngine): BondEngine =
    scoreEngine as? BondEngine ?: NoBondEngine

/**
 * The weekly route's crops are read on the score engine's model too, so the run's score engine is its weekly route
 * engine when it can read one ([RustSupportScoreEngine]); every other engine gives [NoWeeklyEngine]. It exists
 * exactly when the score engine does and closes with it, as the NP level engine.
 */
fun weeklyEngineFor(scoreEngine: SupportScoreEngine): WeeklyEngine =
    scoreEngine as? WeeklyEngine ?: NoWeeklyEngine

/**
 * A gold ember stack's count in the gift box is read on the score engine's model too, so the run's score engine is
 * its gift box count engine when it can read one ([RustSupportScoreEngine]); every other engine gives
 * [NoGiftCountEngine]. It exists exactly when the score engine does and closes with it, as the NP level engine.
 */
fun giftCountEngineFor(scoreEngine: SupportScoreEngine): GiftCountEngine =
    scoreEngine as? GiftCountEngine ?: NoGiftCountEngine
