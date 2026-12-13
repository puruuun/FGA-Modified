package io.github.fate_grand_automata.qa.suites

import android.util.Log
import io.github.fate_grand_automata.qa.NativeProbe
import io.github.fate_grand_automata.qa.SupportDeviceTestRunner
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import org.json.JSONArray
import org.json.JSONObject

// #924, docs/agents/rust-native.md
internal fun runSharedCase(runner: SupportDeviceTestRunner, case: JSONObject, test: String): JSONObject {
    val report = if (test == "shared-korean-load") koreanLoad(runner) else sharedRun(runner, case, test)
    Log.i(SHARED_TAG, "$test: ${report.optJSONObject("checks")}")
    return report
}

private const val SHARED_TAG = "FgaOcrShared"
private const val MAX_SHARED_ERRORS = 20

private val MODEL_CODES = mapOf("own" to 0, "shared" to 1, "dropped" to 2)

private fun koreanLoad(runner: SupportDeviceTestRunner): JSONObject {
    val model = RustSupportScoreEngine.installedKoreanModel(runner.targetContext)
    val report = okJson("ocrSharedKoreanLoad", NativeProbe.ocrSharedKoreanLoad(model.path))
        .put("model", JSONObject().put("file", model.name).put("bytes", model.length()))
    val errors = report.getJSONArray("errors")
    report.put("checks", JSONObject().put("errors", errors.length()))
    if (errors.length() > 0) throw AssertionError("shared-korean-load: ${errors.length()} errors $errors")
    return report
}

private fun sharedRun(runner: SupportDeviceTestRunner, case: JSONObject, test: String): JSONObject {
    val modelName = case.getString("model")
    val mode = MODEL_CODES[modelName] ?: error("$test: unknown model $modelName")
    val samples = packedSamples(runner, case.getString("samples"))
    val model = RustSupportScoreEngine.installedModel(runner.targetContext)
    val before = batteryTempC(runner)
    val started = System.nanoTime()
    val reply = NativeProbe.ocrSharedRun(
        model.path,
        samples.pixels,
        samples.widths,
        samples.heights,
        case.getInt("workers"),
        mode,
    )
    val kotlinMs = (System.nanoTime() - started) / 1_000_000
    val after = batteryTempC(runner)
    val report = okJson("ocrSharedRun", reply)
        .put("configuration", case.getString("configuration")).put("pass", case.getInt("pass"))
        .put("kotlinMs", kotlinMs).put("modelFile", JSONObject().put("file", model.name).put("bytes", model.length()))
        .put("batteryTempC", JSONObject().put("before", before).put("after", after))
    if (!report.getBoolean("applicable")) {
        return report.put("checks", JSONObject().put("applicable", false).put("reason", report.getString("reason")))
    }
    val texts = report.remove("texts") as JSONArray
    val reads = report.getInt("reads")
    val errors = report.getJSONArray("errors")
    val complete = reads == samples.pyTexts.size && texts.length() == reads
    val equal = if (complete) (0 until texts.length()).count { texts.getString(it) == samples.pyTexts[it] } else 0
    val minEqual = case.optInt("minEqual", samples.pyTexts.size)
    val checks = JSONObject().put("applicable", true).put("reads", reads).put("crops", samples.pyTexts.size)
        .put("equalPython", equal).put("minEqual", minEqual).put("errors", errors.length())
        .put("wallUs", report.opt("wallUs")).put("cropsPerSecond", report.opt("cropsPerSecond"))
        .put("peakScope", report.opt("peakScope"))
    report.optJSONObject("extraWidth")?.let { extra ->
        checks.put(
            "extraWidth",
            JSONObject().put(
                "cached",
                extra.opt("cached"),
            ).put("reloaded", extra.opt("reloaded")).put("totalUs", extra.opt("totalUs")),
        )
    }
    report.put("checks", checks)
    val problems = buildList {
        if (!complete) add("$reads reads of ${samples.pyTexts.size} crops")
        if (equal < minEqual) add("equal to Python $equal < $minEqual")
        if (errors.length() >
            0
        ) {
            add(
                "${errors.length()} errors ${(0 until minOf(errors.length(), MAX_SHARED_ERRORS)).map {
                    errors.getString(it)
                }}",
            )
        }
    }
    if (problems.isNotEmpty()) throw AssertionError("$test: ${problems.joinToString("; ")}; checks $checks")
    return report
}
