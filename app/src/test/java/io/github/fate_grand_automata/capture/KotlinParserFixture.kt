package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser

// #879, #952
object KotlinParserFixture {
    fun install() {
        CaptureTracker.core = KotlinCaptureCore()
        CaptureTracker.parser = KotlinCaptureParser()
        CaptureTracker.restartForTest()
    }

    fun restore() {
        CaptureTracker.parser = CaptureTracker.rustParser
        CaptureTracker.core = CaptureTracker.NativeCore(CaptureTracker.captureEngine)
    }

    fun <T> use(block: () -> T): T = withParser(KotlinCaptureParser(), block)

    fun <T> withParser(parser: ICaptureParser, block: () -> T): T {
        val previous = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        CaptureTracker.core = KotlinCaptureCore()
        CaptureTracker.parser = parser
        try {
            return block()
        } finally {
            CaptureTracker.parser = previous
            CaptureTracker.core = previousCore
        }
    }
}
