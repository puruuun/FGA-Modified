package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser

// #879, #952
object KotlinParserFixture {
    fun install() {
        CaptureTracker.core = CaptureCore.Kotlin
        CaptureTracker.parser = KotlinCaptureParser()
    }

    fun restore() {
        CaptureTracker.parser = CaptureTracker.rustParser
        CaptureTracker.core = CaptureCore.Engine(CaptureTracker.captureEngine)
    }

    fun <T> use(block: () -> T): T = withParser(KotlinCaptureParser(), block)

    fun <T> withParser(parser: ICaptureParser, block: () -> T): T {
        val previous = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        CaptureTracker.core = CaptureCore.Kotlin
        CaptureTracker.parser = parser
        try {
            return block()
        } finally {
            CaptureTracker.parser = previous
            CaptureTracker.core = previousCore
        }
    }
}
