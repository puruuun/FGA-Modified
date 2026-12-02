package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager

/**
 * The engines of the support suites (`support`, `npSqueeze`). The support score and the NP level are read by the
 * engine alone (issue #811 step 3a), so these suites read with the engines the same `@Provides` methods give that
 * Hilt calls for a script run ([ScriptsModule.provideNativeReader], [ScriptsModule.provideSupportScoreEngine] with the
 * app's context, [ScriptsModule.provideSupportNpLevelEngine] on that score engine), never
 * [RustSupportScoreEngine.forApp]. Without the engine in the build ([score] null) a case that needs a score or NP
 * level read reports itself skipped with [NOT_IN_BUILD], which `run.py --native` turns into a failure. A suite wraps
 * the case in `use`, so the process-wide engine slot is freed even when a check throws.
 */
internal class SupportEngineCase(private val api: FixtureApi) : AutoCloseable {
    private val nativeReader = ScriptsModule.provideNativeReader()

    /** The score engine, null without the engine in the build. */
    val score: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, ExitManager(), nativeReader) else null

    /** The NP level engine the provider gives on [score]. */
    val npLevel: SupportNpLevelEngine? = score?.let { ScriptsModule.provideSupportNpLevelEngine(it) }

    /** The provider checks: the flag matches the model the APK packages, and an engine build gives an NP level engine. */
    fun providerProblems(): List<String> {
        val problems = mutableListOf<String>()
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged != nativeReader) problems += "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        if (npLevel === NoSupportNpLevelEngine) problems += "the NP level provider gave no engine on an engine build"
        return problems
    }

    /**
     * The engine's own state after the rows: `loaded`, `never loaded`, `failed: <reason>` or `not in this build`.
     * [SupportScoreEngine.loadTime] is read first: asking [SupportScoreEngine.unavailableReason] of an engine that no
     * read reached would load it here.
     */
    fun state(): String {
        val engine = score ?: return NOT_IN_BUILD_STATE
        if (engine.loadTime == null) return "never loaded"
        return engine.unavailableReason?.let { "failed: $it" } ?: LOADED
    }

    override fun close() {
        score?.close()
    }

    companion object {
        const val LOADED = "loaded"
        const val NOT_IN_BUILD_STATE = "not in this build"
        const val NOT_IN_BUILD =
            "the OCR engine is not in this build (run.py --native); support scores and NP levels are read by the engine only (issue #811)"
    }
}
