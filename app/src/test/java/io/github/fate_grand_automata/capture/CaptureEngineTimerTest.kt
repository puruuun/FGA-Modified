package io.github.fate_grand_automata.capture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// #952, docs/qa/capture-c2.md
class CaptureEngineTimerTest {
    private val disk = RecordingDisk()
    private val native = FakeEngineNative(disk)
    private val engine = CaptureEngine(true, native, disk)

    private class Seen : EngineTimer {
        val calls = ArrayList<String>()
        val waits = ArrayList<String>()
        override fun call(name: String, jniNanos: Long, decodeNanos: Long) {
            assertTrue(jniNanos >= 0 && decodeNanos >= 0)
            calls += name
        }
        override fun diskWait(name: String, waitNanos: Long) {
            assertTrue(waitNanos >= 0)
            waits += name
        }
    }

    @Test fun productionEnginesHaveNoTimer() {
        assertNull(engine.timer)
        assertNull(CaptureTracker.captureEngine.timer)
    }

    @Test fun anEngineWithoutATimerCallsWithoutRecording() {
        val handle = engine.parse("login/top", byteArrayOf(), null)!!.handle
        engine.diagnose(handle, "KR", 1)
        engine.retain(emptyList())
        assertEquals(listOf("parse", "diagnose", "retain"), native.names())
    }

    @Test fun aSetTimerSeesEveryNamedCallAndTheDiskWaits() {
        val seen = Seen()
        engine.timer = seen
        val handle = engine.parse("login/top", byteArrayOf(), null)!!.handle
        engine.diagnose(handle, "KR", 1)
        engine.writeDiagnostic(handle)
        engine.writeRoster(handle)
        engine.saveState("70001")
        engine.retain(emptyList())
        assertEquals(listOf("parse", "diagnose", "writeDiagnostic", "writeRoster", "saveState", "retain"), seen.calls)
        assertEquals(listOf("writeDiagnostic", "writeRoster", "saveState"), seen.waits)
    }
}
