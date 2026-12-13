package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager

// #811
internal class SupportEngineCase(private val api: FixtureApi) : AutoCloseable {
    private val nativeReader = ScriptsModule.provideNativeReader()

    val score: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, ExitManager(), nativeReader) else null

    val npLevel: SupportNpLevelEngine? = score?.let { ScriptsModule.provideSupportNpLevelEngine(it) }

    fun providerProblems(): List<String> {
        val problems = mutableListOf<String>()
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged !=
            nativeReader
        ) {
            problems +=
                "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        }
        if (npLevel === NoSupportNpLevelEngine) problems += "the NP level provider gave no engine on an engine build"
        return problems
    }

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
