package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import kotlin.test.Test

class DiagnosticJsonTest {
    @Test
    fun `JSON writer escapes strings and keeps nested order`() {
        assertThat(DiagnosticJson.write(mapOf("text" to "a\"b\n\u0001", "list" to listOf(1, null, true))))
            .isEqualTo("""{"text":"a\"b\n\u0001","list":[1,null,true]}""")
    }
}
