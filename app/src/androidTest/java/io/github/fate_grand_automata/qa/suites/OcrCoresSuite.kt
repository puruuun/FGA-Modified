package io.github.fate_grand_automata.qa.suites

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import io.github.fate_grand_automata.qa.NativeProbe
import io.github.fate_grand_automata.qa.SupportDeviceTestRunner
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import org.json.JSONArray
import org.json.JSONObject

// #924, docs/agents/rust-native.md
internal fun runCoreCase(runner: SupportDeviceTestRunner, case: JSONObject, test: String): JSONObject {
    val report = if (test == "cores-survey") coreSurvey(runner) else coreRun(runner, case, test)
    Log.i(CORE_TAG, "$test: ${report.optJSONObject("checks")}")
    return report
}

private const val CORE_TAG = "FgaOcrCores"
private const val MAX_ERRORS = 20

private val PIN_CODES = mapOf("none" to 0, "shared" to 1, "own" to 2)

internal fun batteryTempC(runner: SupportDeviceTestRunner): Any {
    val intent =
        runner.targetContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return JSONObject.NULL
    val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
    return if (tenths == Int.MIN_VALUE) JSONObject.NULL else tenths / 10.0
}

internal class Packed(
    val dir: String,
    val pixels: ByteArray,
    val widths: IntArray,
    val heights: IntArray,
    val pyTexts: List<String>,
)

private var packed: Packed? = null

internal fun packedSamples(runner: SupportDeviceTestRunner, dir: String): Packed {
    packed?.let { if (it.dir == dir) return it }
    val list = samples(runner, dir)
    val pixels = ByteArray(list.sumOf { it.gray.size })
    var offset = 0
    for (sample in list) {
        sample.gray.copyInto(pixels, offset)
        offset += sample.gray.size
    }
    return Packed(
        dir,
        pixels,
        IntArray(list.size) {
            list[it].width
        },
        IntArray(list.size) { list[it].height },
        list.map { it.pyText },
    )
        .also { packed = it }
}

private fun device(): JSONObject = JSONObject().put("model", Build.MODEL).put("hardware", Build.HARDWARE)
    .put("socModel", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else JSONObject.NULL)
    .put("sdk", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.firstOrNull())

private fun coreSurvey(runner: SupportDeviceTestRunner): JSONObject {
    val report = okJson("ocrCoreSurvey", NativeProbe.ocrCoreSurvey())
    val survey = report.getJSONObject("survey")
    return report.put("device", device()).put("availableProcessors", Runtime.getRuntime().availableProcessors())
        .put("batteryTempC", batteryTempC(runner))
        .put("checks", JSONObject().put("fast", survey.opt("fast")).put("noFast", survey.opt("noFast")))
}

private fun coreRun(runner: SupportDeviceTestRunner, case: JSONObject, test: String): JSONObject {
    val pinName = case.getString("pin")
    val pin = PIN_CODES[pinName] ?: error("$test: unknown pin $pinName")
    val samples = packedSamples(runner, case.getString("samples"))
    val model = RustSupportScoreEngine.installedModel(runner.targetContext)
    val before = batteryTempC(runner)
    val started = System.nanoTime()
    val reply = NativeProbe.ocrCoreRun(
        model.path,
        samples.pixels,
        samples.widths,
        samples.heights,
        case.getInt("threads"),
        case.getInt("workers"),
        pin,
    )
    val kotlinMs = (System.nanoTime() - started) / 1_000_000
    val after = batteryTempC(runner)
    val report = okJson("ocrCoreRun", reply)
        .put("configuration", case.getString("configuration")).put("pass", case.getInt("pass"))
        .put("kotlinMs", kotlinMs).put("model", JSONObject().put("file", model.name).put("bytes", model.length()))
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
        .put("pinsHeld", report.getInt("pinsHeld")).put("pinCount", report.getInt("pinCount"))
        .put(
            "restoresVerified",
            report.getInt("restoresVerified"),
        ).put("restoreFailures", report.getInt("restoreFailures"))
        .put("wallUs", report.opt("wallUs")).put("cropsPerSecond", report.opt("cropsPerSecond"))
    report.put("checks", checks)
    val problems = buildList {
        if (!complete) add("$reads reads of ${samples.pyTexts.size} crops")
        if (equal < minEqual) add("equal to Python $equal < $minEqual")
        if (report.getInt("pinsHeld") <
            report.getInt("pinCount")
        ) {
            add("${report.getInt("pinsHeld")} of ${report.getInt("pinCount")} pins held")
        }
        if (report.getInt("restoreFailures") >
            0
        ) {
            add("${report.getInt("restoreFailures")} pins not restored to their original mask")
        }
        if (errors.length() >
            0
        ) {
            add(
                "${errors.length()} errors ${(0 until minOf(errors.length(), MAX_ERRORS)).map {
                    errors.getString(it)
                }}",
            )
        }
    }
    if (problems.isNotEmpty()) throw AssertionError("$test: ${problems.joinToString("; ")}; checks $checks")
    return report
}
