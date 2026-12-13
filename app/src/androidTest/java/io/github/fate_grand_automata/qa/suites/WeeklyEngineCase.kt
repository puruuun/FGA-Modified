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

// #795
internal class WeeklyEngineCase(private val api: FixtureApi) {
    private class Recording(private val inner: WeeklyEngine, private val afterRead: (WeeklyCrop) -> Unit) :
        WeeklyEngine by inner {
        val reads = mutableListOf<Pair<WeeklyCrop, EngineWeekly>>()
        override fun readWeekly(crop: Pattern, kind: WeeklyCrop): EngineWeekly = inner.readWeekly(crop, kind).also {
            reads += kind to it
            afterRead(kind)
        }
    }

    internal val exitManager = ExitManager()
    private val nativeReader = ScriptsModule.provideNativeReader()
    private val scoreEngine: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, exitManager, nativeReader) else null
    private val provided: WeeklyEngine? = scoreEngine?.let { ScriptsModule.provideWeeklyEngine(it) }
    private val providedEngine: WeeklyEngine? =
        (provided as? io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine)?.engine ?: provided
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
        // #811
        const val NOT_IN_BUILD = "this build has no OCR engine, and the weekly route reads with it only"
    }

    private fun sampleMemory(stage: String) {
        val stages = memory ?: return
        if ((0 until stages.length()).any { stages.getJSONObject(it).getString("stage") == stage }) return
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        stages.put(
            JSONObject().put("stage", stage).put("totalPssKb", info.totalPss).put("nativePssKb", info.nativePss)
                .put("nativeHeapAllocatedKb", Debug.getNativeHeapAllocatedSize() / 1024),
        )
    }

    init {
        sampleMemory("beforeEngine")
    }

    val engine: WeeklyEngine? get() = recording

    val reads: List<Pair<WeeklyCrop, EngineWeekly>> get() = recording?.reads.orEmpty()

    private var closed = false

    fun close() {
        if (closed) return
        closed = true
        scoreEngine?.close()
        sampleMemory("engineClosed")
    }

    fun finish(
        expectedAp: Int?,
        answered: List<Boolean>,
        required: Set<WeeklyCrop>,
        report: JSONObject,
        requiredMet: (WeeklyCrop) -> Boolean = { kind ->
            reads.indices.any {
                reads[it].first == kind &&
                    answered.getOrElse(it) { false }
            }
        },
    ): List<String> {
        val problems = mutableListOf<String>()
        memory?.let { report.put("memory", it) }
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged !=
            nativeReader
        ) {
            problems +=
                "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        }
        val recording = recording
        if (recording == null) {
            report.put("engine", "not in this build")
            return problems
        }
        if (providedEngine === NoWeeklyEngine ||
            provided !is io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine
        ) {
            problems +=
                "the weekly route provider gave no engine on an engine build"
        }
        val state = if (recording.loadTime == null) {
            "never loaded"
        } else {
            recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
        }
        if (state.startsWith("failed") ||
            (state != "loaded" && (recording.reads.isNotEmpty() || required.isNotEmpty()))
        ) {
            problems += "engine $state"
        }
        report.put("engine", state)
        if (answered.size != recording.reads.size) {
            problems += "${answered.size} answeredBy entries for ${recording.reads.size} engine reads"
        }
        report.put(
            "engineReads",
            JSONArray(
                recording.reads.mapIndexed { index, (kind, read) ->
                    JSONObject().put("crop", kind.name)
                        .put("ap", read.apOrNull ?: JSONObject.NULL)
                        .put("reason", (read.field as? EngineWeeklyField.Unknown)?.reason?.name ?: JSONObject.NULL)
                        .put("text", read.text)
                        .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                        .put("weakest", read.weakest?.toDouble() ?: JSONObject.NULL)
                        .put("detail", read.detail ?: JSONObject.NULL)
                        .put("answeredBy", if (answered.getOrElse(index) { false }) "engine" else "none")
                },
            ),
        )
        if (expectedAp != null) {
            for ((index, pair) in recording.reads.withIndex()) {
                val ap = pair.second.apOrNull ?: continue
                if (answered.getOrElse(index) { false } &&
                    ap != expectedAp
                ) {
                    problems += "the engine read ${pair.first} as $ap, expected $expectedAp"
                }
            }
        }
        for (kind in required) {
            if (!requiredMet(kind)) problems += "the engine did not answer $kind"
        }
        (scoreEngine as? RustSupportScoreEngine)?.let { problems += finishKorean(it, recording, required, report) }
        return problems
    }

    // #795
    private fun finishKorean(
        rust: RustSupportScoreEngine,
        recording: Recording,
        required: Set<WeeklyCrop>,
        report: JSONObject,
    ): List<String> {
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
            if (rust.koreanLoadMillis != null ||
                rust.koreanFailure != null
            ) {
                problems += "the Korean recogniser was asked for on a case that is not KR"
            }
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
        if (rust.unavailableReason !=
            null
        ) {
            problems += "the engine is unavailable after the route's end: ${rust.unavailableReason}"
        }
        return problems
    }
}
