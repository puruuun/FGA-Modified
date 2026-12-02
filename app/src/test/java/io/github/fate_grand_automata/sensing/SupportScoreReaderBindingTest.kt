package io.github.fate_grand_automata.sensing

import dagger.Binds
import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.scripts.entrypoints.SupportScoreScan
import io.github.fate_grand_automata.scripts.supportSelection.EngineSupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.ISupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Issue #811 step 3a: the run's [ISupportScoreReader] is the engine-only reader on the run's engine,
 * with no Tesseract reader behind it; the score scan reads with the engine itself. Hilt builds the graph from these declarations, so the test reads
 * them.
 */
class SupportScoreReaderBindingTest {
    @Test fun `the script component binds the engine-only reader as the score reader`() {
        val binds = ScriptsModule::class.java.declaredMethods.filter {
            it.isAnnotationPresent(Binds::class.java) && it.returnType == ISupportScoreReader::class.java
        }
        assertEquals(1, binds.size)
        assertEquals(listOf<Class<*>>(EngineSupportScoreReader::class.java), binds.single().parameterTypes.toList())
    }

    @Test fun `the engine-only reader is built on the run's engine and no other reader`() {
        val injected = EngineSupportScoreReader::class.java.constructors.single { it.isAnnotationPresent(Inject::class.java) }
        val types = injected.parameterTypes.toList()
        assertTrue(SupportScoreEngine::class.java in types)
        assertFalse(ISupportScoreReader::class.java in types)
        // One per run: the selection's reads and its diagnostics cap share the instance.
        assertTrue(EngineSupportScoreReader::class.java.isAnnotationPresent(ScriptScope::class.java))
    }

    @Test fun `the score scan injects the engine and the NP level reader, and no score reader`() {
        val injected = SupportScoreScan::class.java.constructors.single { it.isAnnotationPresent(Inject::class.java) }
        val types = injected.parameterTypes.toList()
        assertTrue(SupportScoreEngine::class.java in types)
        assertTrue(SupportNpLevelReader::class.java in types)
        assertFalse(ISupportScoreReader::class.java in types)
        assertFalse(EngineSupportScoreReader::class.java in types)
    }
}
