package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.add
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// #952, docs/qa/capture-c2.md
class CaptureEngineTimerTest {
    private val disk = RecordingDisk()
    private val native = FakeEngineNative(disk)
    private val engine = CaptureEngine(true, native, disk)

    private class Seen : EngineTimer {
        val calls = ArrayList<String>()
        val waits = ArrayList<String>()
        val labels = ArrayList<String>()
        val labelWaits = ArrayList<String>()
        val reads = ArrayList<String>()
        override fun callOf(name: String, label: String, jniNanos: Long, decodeNanos: Long) {
            call(name, jniNanos, decodeNanos)
            labels += "$name/$label"
        }
        override fun diskWaitOf(name: String, label: String, waitNanos: Long) {
            diskWait(name, waitNanos)
            labelWaits += "$name/$label"
        }
        override fun read(path: String) {
            reads += path
        }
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

    private val view = EngineIndexView(listOf("70001"), listOf("70001"), listOf("KR" to "70001"))

    @Test fun aSetTimerSeesEachCallUnderItsOwnLabelAndItsStage() {
        val seen = Seen()
        engine.timer = seen
        engine.outside(1, "KR", emptyMap(), 1, "period-1")
        engine.outsideScriptStart(true, "KR", emptyMap(), 1)
        engine.outsideScriptEnd()
        engine.runFinish(view, 0, FinishPart.Finished)
        engine.effect(0, "effectDelete")
        engine.runStart(false, "KR", view)
        engine.prefetch("70001")
        engine.saveState("70001")
        assertEquals(
            listOf(
                "outside/outside",
                "other/outsideScriptStart",
                "other/outsideScriptEnd",
                "other/runFinishPart",
                "effect/effectDelete",
                "other/runStart",
                "other/prefetch",
                "saveState/saveState",
            ),
            seen.labels,
        )
        assertEquals(listOf("other/prefetch", "saveState/saveState"), seen.labelWaits)
        assertEquals(seen.labels.map { it.substringBefore('/') }, seen.calls)
    }

    @Test fun aSetTimerSeesWhichReaderTookTheReply() {
        val seen = Seen()
        engine.timer = seen
        engine.runFinish(view, 0, FinishPart.Finished)
        engine.outsideScriptStart(true, "KR", emptyMap(), 1)
        engine.exact = true
        engine.runFinish(view, 0, FinishPart.Finished)
        engine.outsideScriptStart(true, "KR", emptyMap(), 1)
        assertEquals(listOf("finishBytes", "outcomeBytes", "finishFull", "outcomeTree"), seen.reads)
    }

    @Test fun productionHasNoWriteTimer() {
        assertNull(captureWriteTimer)
    }

    @Test fun aSetWriteTimerSeesTheOutsideLogWriteAndThePeriodDelete(@TempDir folder: File) {
        val seen = ArrayList<String>()
        captureWriteTimer = CaptureWriteTimer { name, nanos ->
            assertTrue(nanos >= 0)
            seen += name
        }
        try {
            OutsideLogStore(folder).add(
                OutsideLogEntry("e", "70001", "A", 1, 2, OutsidePeriod("70001", 1)),
            )
            val session = CaptureOutsideSession(kotlinAccounts(), {})
            session.load(folder)
            session.delete("70001")
        } finally {
            captureWriteTimer = null
        }
        assertEquals(listOf("outside-log.json", "outside-period.json delete"), seen)
    }
}
