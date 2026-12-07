package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser

// #879
object KotlinParserFixture {
    fun install() {
        CaptureTracker.parser = KotlinCaptureParser()
    }

    fun restore() {
        CaptureTracker.parser = CaptureTracker.rustParser
    }

    fun <T> use(block: () -> T): T {
        val previous = CaptureTracker.parser
        CaptureTracker.parser = KotlinCaptureParser()
        try {
            return block()
        } finally {
            CaptureTracker.parser = previous
        }
    }
}
