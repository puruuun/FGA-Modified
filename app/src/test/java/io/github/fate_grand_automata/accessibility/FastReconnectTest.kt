package io.github.fate_grand_automata.accessibility

import io.github.fate_grand_automata.BuildConfig
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FastReconnectTest {
    private val fga = "${BuildConfig.APPLICATION_ID}/${TapperService::class.java.name}"

    @Test fun directReconnectKeepsOtherServicesInOrder() = runBlocking {
        val original = "first/.Service:$fga:last/.Service"
        var value = original
        val writes = mutableListOf<String>()
        assertTrue(refreshRegisteredTapper({ value }, { value = it; writes.add(it) }))
        assertEquals(listOf("first/.Service:last/.Service", original), writes)
    }

    @Test fun directReconnectMergesAConcurrentEditWithoutRestoringRemovedApps() = runBlocking {
        var value = "first/.Service:$fga:last/.Service"
        val writes = mutableListOf<String>()
        assertTrue(refreshRegisteredTapper({ value }, {
            writes.add(it)
            value = if (writes.size == 1) "first/.Service:new/.Service" else it
            true
        }))
        assertEquals(listOf("first/.Service:last/.Service", "first/.Service:$fga:new/.Service"), writes)
    }

    @Test fun directReconnectSkipsMissingOrChangedRegistration() = runBlocking {
        assertFalse(refreshRegisteredTapper({ fga }, { error("unexpected write") }, connected = { true }))
        for (value in listOf(null, "", "null", "other/.Service", "$fga:$fga")) {
            assertFalse(refreshRegisteredTapper({ value }, { error("unexpected write") }))
        }
        var reads = 0
        assertFalse(refreshRegisteredTapper({ if (++reads == 1) fga else "other/.Service" }, { error("unexpected write") }))
    }

    @Test fun onlyRefreshesAnExistingSoleRegistrationWhenDisconnected() {
        for (value in listOf(null, "", "null", "other/.Service", "$fga:other/.Service")) {
            assertFalse(refreshTapper({ value }, { error("unexpected write") }))
        }
        var enabled = fga
        val changes = mutableListOf<String>()
        assertTrue(refreshTapper({ enabled }, { enabled = it; changes.add(it) }))
        assertEquals(listOf("", fga), changes)
        assertEquals(fga, enabled)
    }

    @Test fun retriesTransientFailuresDuringRestore() {
        var enabled = fga
        var reads = 0
        var writes = 0
        val result = refreshTapper(
            read = { if (++reads == 2) null else enabled },
            write = {
                if (++writes != 2) enabled = it
                writes != 2
            },
        )
        assertTrue(result)
        assertEquals(fga, enabled)
    }

    @Test fun neverOverwritesAnotherSelectionOrRestoresAfterFailedRead() {
        for (other in listOf("other/.Service", "null", null)) {
            var enabled: String? = fga
            assertFalse(refreshTapper({ enabled }, { assertEquals("", it); enabled = other; true }))
            assertEquals(other, enabled)
        }
    }
}
