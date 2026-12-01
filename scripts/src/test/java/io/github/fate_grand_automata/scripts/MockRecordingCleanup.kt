package io.github.fate_grand_automata.scripts

import io.mockk.clearAllMocks
import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier

/**
 * Clears every mock's recorded calls and child mocks when a test class finishes. The scripts tests run in one JVM
 * with Gradle's default 512 MB heap, and mockk keeps what each class's mocks recorded: measured on this suite, the
 * heap after GC grew from 18 MB to about 497 MB across the classes and the run ended in "Java heap space"; with
 * this cleanup the peak was 227 MB. Stubbed answers are kept, so no test's behaviour changes.
 * Registered in META-INF/services/org.junit.platform.launcher.TestExecutionListener.
 */
class MockRecordingCleanup : TestExecutionListener {
    override fun executionFinished(testIdentifier: TestIdentifier, testExecutionResult: TestExecutionResult) {
        val segment = testIdentifier.uniqueIdObject.lastSegment
        if (testIdentifier.isContainer && segment.type == "class") {
            clearAllMocks(answers = false, recordedCalls = true, childMocks = true)
        }
    }
}
