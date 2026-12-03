package io.github.fate_grand_automata.util

import io.github.fate_grand_automata.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * CE No. 2722 is JP-only, so the Korean and Japanese names are the owner's and nothing else checks that the
 * asset, the name map, the three strings and the id table were all added together.
 */
class BuiltinCeMercilessAndCompleteTest {
    private val folder = "Merciless and Complete"
    private val stringName = "ce_name_merciless_and_complete"
    private val supportAssets = File(checkNotNull(System.getProperty("fga.supportAssets")))
    private val res = supportAssets.resolve("../../res").canonicalFile

    private fun string(values: String): String? {
        val file = res.resolve("$values/localized.xml")
        check(file.isFile) { "missing $file" }
        return Regex("""<string name="$stringName">"?([^"<]*)"?</string>""").find(file.readText())?.groupValues?.get(1)
    }

    @Test
    fun `the template is a 142 by 25 PNG`() {
        val bytes = supportAssets.resolve("ce/$folder.png").readBytes()
        val ihdr = ByteBuffer.wrap(bytes, 16, 8)
        assertEquals(142, ihdr.int)
        assertEquals(25, ihdr.int)
    }

    @Test
    fun `the name map points at the string`() {
        assertEquals(R.string.ce_name_merciless_and_complete, SupportNameResources.ceNameResIds[folder])
    }

    @Test
    fun `the English Korean and Japanese names are set`() {
        assertEquals("Merciless and Complete", string("values"))
        assertEquals("버서커 20) 용서 없이 완전하게", string("values-ko"))
        assertEquals("容赦なく完全に", string("values-ja"))
    }

    @Test
    fun `the id table links the file to Atlas 9409790 and No 2722`() {
        val row = Json.parseToJsonElement(supportAssets.resolve("builtin-ids.json").readText()).jsonArray
            .map { it.jsonObject }
            .singleOrNull { it["kind"]?.jsonPrimitive?.content == "ce" && it["folder"]?.jsonPrimitive?.content == "$folder.png" }
        assertNotNull(row)
        assertEquals(9409790, row["id"]!!.jsonPrimitive.int)
        assertEquals(2722, row["number"]!!.jsonPrimitive.int)
        assertEquals("容赦なく完全に", row["name"]!!.jsonPrimitive.content)
    }
}
