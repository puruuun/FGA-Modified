package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.NativeProbe
import org.json.JSONObject
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

internal fun runNativeProbeCase(
    case: JSONObject,
    runner: io.github.fate_grand_automata.qa.SupportDeviceTestRunner,
): JSONObject {
    val test = case.getString("test")
    if (test.startsWith("capture")) return runCaptureProbeCase(test, runner)
    var skipped: String? = null
    val core = JUnitCore()
    core.addListener(object : RunListener() {
        override fun testAssumptionFailure(failure: Failure) {
            skipped = failure.message
        }
    })
    val outcome = core.run(Request.method(NativeProbeTest::class.java, test))
    outcome.failures.firstOrNull()?.let { throw AssertionError("$test: ${it.message}", it.exception) }
    // tools/device-qa/run.py
    return JSONObject().put("test", test).apply {
        skipped?.let {
            put("skipped", it)
            if (NativeProbe.loaded) {
                case.optString("requires").takeIf(String::isNotEmpty)?.let { feature -> put("requires", feature) }
            }
        }
    }
}
