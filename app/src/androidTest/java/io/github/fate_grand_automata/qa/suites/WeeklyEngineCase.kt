package io.github.fate_grand_automata.qa.suites

import android.os.Debug
import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.modules.EngineWeekly
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.NoWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject

/**
 * The weekly route engine case of the `weeklyRoute` suite: the engines come from the same `@Provides` methods Hilt
 * calls for a script run ([ScriptsModule.provideNativeReader], [ScriptsModule.provideSupportScoreEngine] with the
 * app's context, [ScriptsModule.provideWeeklyEngine]), never from [RustSupportScoreEngine.forApp]. The views read
 * the frame again with engine-first readers on [engine], which records every engine answer in [reads], and tell for
 * each read whether the reader used its answer. [finish] then checks, on an engine build: the flag provider matches
 * the model the APK packages, the provider gave an engine, the engine did not fail to load (whatever the case
 * requires) and loaded when anything was read, no engine AP differs from the expected AP when the view gives one, and
 * every crop kind in `required` was answered by the engine itself, and (issue #795) the Korean recogniser loaded
 * exactly when a KR name or spot was read, did not fail, and was unloaded by the route's end with the engine still
 * there. Without the engine in the build it reports `not in this build`. The views close it with [close] whatever
 * happens.
 *
 * On a KR `anchoredPanel` case with the engine, it also records the process memory at five stages of the Korean
 * recogniser's load policy (issue #795, the owner's memory decision; [memory]): before the engine loads, after the
 * PP-OCRv6 engine read the AP, after the Korean recogniser read the name, after `endRoute()` unloaded it, and after
 * the engine was closed. Only reported; no check fails on it.
 */
internal class WeeklyEngineCase(private val api: FixtureApi) {
    private class Recording(private val inner: WeeklyEngine, private val afterRead: (WeeklyCrop) -> Unit) : WeeklyEngine by inner {
        val reads = mutableListOf<Pair<WeeklyCrop, EngineWeekly>>()
        override fun readWeekly(crop: Pattern, kind: WeeklyCrop): EngineWeekly =
            inner.readWeekly(crop, kind).also { reads += kind to it; afterRead(kind) }
    }

    /** The case's one exit manager: the engine and the vault reader of the case both stop with it, as the run's do. */
    internal val exitManager = ExitManager()
    private val nativeReader = ScriptsModule.provideNativeReader()
    private val scoreEngine: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, exitManager, nativeReader) else null
    private val provided: WeeklyEngine? = scoreEngine?.let { ScriptsModule.provideWeeklyEngine(it) }
    // The route's provider wraps the engine so that a lost engine ends a run. The suite measures the engine's own
    // answers (an unknown is a record here, not a stop), so it reads through the wrapped engine.
    private val providedEngine: WeeklyEngine? = (provided as? io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine)?.engine ?: provided
    /** The memory stages, recorded on a KR `anchoredPanel` case with the engine only; null otherwise. */
    private val memory: JSONArray? = JSONArray().takeIf {
        provided != null && api.case.optString("server") == "Kr" && api.case.optString("view") == "anchoredPanel"
    }

    private val recording = providedEngine?.let { inner ->
        Recording(inner) { kind ->
            when (kind) {
                WeeklyCrop.PanelAp -> sampleMemory("engineReadAp")
                WeeklyCrop.KrName -> sampleMemory("koreanReadName")
                else -> Unit
            }
        }
    }

    companion object {
        /** Without the engine in the build the weekly route has no reader (issue #811): the case is skipped, which `run.py --native` fails. */
        const val NOT_IN_BUILD = "this build has no OCR engine, and the weekly route reads with it only"
    }

    /** One memory sample per stage: PSS total and native PSS (KB, `Debug.getMemoryInfo`) and the native heap in use. */
    private fun sampleMemory(stage: String) {
        val stages = memory ?: return
        if ((0 until stages.length()).any { stages.getJSONObject(it).getString("stage") == stage }) return
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        stages.put(JSONObject().put("stage", stage).put("totalPssKb", info.totalPss).put("nativePssKb", info.nativePss)
            .put("nativeHeapAllocatedKb", Debug.getNativeHeapAllocatedSize() / 1024))
    }

    init {
        sampleMemory("beforeEngine")
    }

    /** The engine to give the readers, or null without the engine in the build. */
    val engine: WeeklyEngine? get() = recording

    /** Every engine answer so far, in order. */
    val reads: List<Pair<WeeklyCrop, EngineWeekly>> get() = recording?.reads.orEmpty()

    private var closed = false

    /** Closes the engine once; the views call it in a `finally` around the whole case. */
    fun close() {
        if (closed) return
        closed = true
        scoreEngine?.close()
        sampleMemory("engineClosed")
    }

    /**
     * [answered] says, read by read in [reads] order, whether the view's reader used that read's answer (`answeredBy`
     * engine). [expectedAp] is checked against every engine AP the reader used. [requiredMet] tells whether a kind in
     * [required] was answered by the engine itself; by default, when any read of that kind was.
     */
    fun finish(
        expectedAp: Int?,
        answered: List<Boolean>,
        required: Set<WeeklyCrop>,
        report: JSONObject,
        requiredMet: (WeeklyCrop) -> Boolean = { kind -> reads.indices.any { reads[it].first == kind && answered.getOrElse(it) { false } } },
    ): List<String> {
        val problems = mutableListOf<String>()
        memory?.let { report.put("memory", it) }
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged != nativeReader) problems += "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        val recording = recording
        if (recording == null) {
            report.put("engine", "not in this build")
            return problems
        }
        if (providedEngine === NoWeeklyEngine || provided !is io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine) problems += "the weekly route provider gave no engine on an engine build"
        // loadTime first: asking unavailableReason of an engine no crop reached would load it here.
        val state = if (recording.loadTime == null) "never loaded"
            else recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
        // A load that was tried and failed is a problem in every case, not only in those that require an answer.
        if (state.startsWith("failed") || (state != "loaded" && (recording.reads.isNotEmpty() || required.isNotEmpty()))) {
            problems += "engine $state"
        }
        report.put("engine", state)
        if (answered.size != recording.reads.size) {
            problems += "${answered.size} answeredBy entries for ${recording.reads.size} engine reads"
        }
        report.put("engineReads", JSONArray(recording.reads.mapIndexed { index, (kind, read) ->
            JSONObject().put("crop", kind.name)
                .put("ap", read.apOrNull ?: JSONObject.NULL)
                .put("reason", (read.field as? EngineWeeklyField.Unknown)?.reason?.name ?: JSONObject.NULL)
                .put("text", read.text)
                .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                .put("weakest", read.weakest?.toDouble() ?: JSONObject.NULL)
                .put("detail", read.detail ?: JSONObject.NULL)
                .put("answeredBy", if (answered.getOrElse(index) { false }) "engine" else "none")
        }))
        if (expectedAp != null) {
            for ((index, pair) in recording.reads.withIndex()) {
                val ap = pair.second.apOrNull ?: continue
                if (answered.getOrElse(index) { false } && ap != expectedAp) problems += "the engine read ${pair.first} as $ap, expected $expectedAp"
            }
        }
        for (kind in required) {
            if (!requiredMet(kind)) problems += "the engine did not answer $kind"
        }
        (scoreEngine as? RustSupportScoreEngine)?.let { problems += finishKorean(it, recording, required, report) }
        return problems
    }

    /**
     * Issue #795: the Korean recogniser loads on a KR case's name or spot read and on nothing else, and the route's end
     * ([WeeklyEngine.endRoute], what `WeeklyRouteDriver.close` calls) unloads it, with the unload answering "dropped",
     * while the engine stays. Whether this is a KR case comes from the case's server, not from what the readers did,
     * so a JP case that asks for a Korean kind fails.
     */
    private fun finishKorean(rust: RustSupportScoreEngine, recording: Recording, required: Set<WeeklyCrop>, report: JSONObject): List<String> {
        val problems = mutableListOf<String>()
        val krCase = api.case.optString("server") == "Kr"
        val koreanReads = recording.reads.count { it.first.isKorean }
        report.put("koreanLoadMs", rust.koreanLoadMillis ?: JSONObject.NULL)
        rust.koreanFailure?.let {
            report.put("koreanFailure", it)
            problems += "the Korean recogniser failed to load: $it"
        }
        if (!krCase) {
            if (koreanReads > 0) problems += "$koreanReads Korean read(s) on a case that is not KR"
            if (rust.koreanLoadMillis != null || rust.koreanFailure != null) problems += "the Korean recogniser was asked for on a case that is not KR"
            return problems
        }
        val koreanExpected = koreanReads > 0 || required.any { it.isKorean }
        if (!koreanExpected) {
            if (rust.koreanLoadMillis != null) problems += "the Korean recogniser loaded without a KR name or spot read"
            return problems
        }
        if (rust.koreanLoadMillis == null) problems += "the Korean recogniser never loaded"
        recording.endRoute()
        sampleMemory("koreanUnloaded")
        val after = if (rust.koreanLoaded) "loaded" else "unloaded"
        report.put("koreanAfterRouteEnd", after)
        if (after == "loaded") problems += "the Korean recogniser stayed loaded after the route's end"
        rust.koreanUnloadProblem?.let {
            report.put("koreanUnloadProblem", it)
            problems += it
        }
        if (rust.unavailableReason != null) problems += "the engine is unavailable after the route's end: ${rust.unavailableReason}"
        return problems
    }
}
