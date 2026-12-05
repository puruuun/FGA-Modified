package io.github.fate_grand_automata.scripts

import io.mockk.clearAllMocks
import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier

// #789
class MockRecordingCleanup : TestExecutionListener {
    override fun executionFinished(testIdentifier: TestIdentifier, testExecutionResult: TestExecutionResult) {
        val segment = testIdentifier.uniqueIdObject.lastSegment
        if (testIdentifier.isContainer && segment.type == "class") {
            clearAllMocks(answers = false, recordedCalls = true, childMocks = true)
        }
    }
}
