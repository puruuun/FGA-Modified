package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser

// #879
object KotlinParserFixture {
    fun install(): ICaptureParser {
        val previous = CaptureTracker.parser
        CaptureTracker.parser = KotlinCaptureParser()
        return previous
    }

    fun restore(previous: ICaptureParser) {
        CaptureTracker.parser = previous
    }

    fun <T> use(block: () -> T): T {
        val previous = install()
        try {
            return block()
        } finally {
            restore(previous)
        }
    }
}
