package io.github.fate_grand_automata.sensing

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OcrModelInstallerTest {
    private val dir: File = Files.createTempDirectory("ocr-model").toFile()
    private val model = ByteArray(200_000) { (it * 31 % 251).toByte() }
    private val pin = OcrModelPin("m.onnx", sha256(model), model.size.toLong())
    private var opened = 0

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it)
    }
    private fun asset(bytes: ByteArray = model) = {
        opened++
        ByteArrayInputStream(bytes)
    }

    @AfterTest fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test fun `copies once under a name holding the hash and reuses it`() {
        val file = OcrModelInstaller.install(pin, dir, asset())
        assertEquals("${pin.sha256}-m.onnx", file.name)
        assertContentEquals(model, file.readBytes())
        assertEquals(file, OcrModelInstaller.install(pin, dir, asset()))
        assertEquals(1, opened)
        assertEquals(listOf(file.name), dir.list()!!.toList())
    }

    @Test fun `a truncated copy is replaced`() {
        val file = File(dir, OcrModelInstaller.fileName(pin)).apply { writeBytes(model.copyOf(1000)) }
        OcrModelInstaller.install(pin, dir, asset())
        assertEquals(1, opened)
        assertContentEquals(model, file.readBytes())
    }

    @Test fun `a damaged copy of the pinned size is replaced from the asset`() {
        val file = File(dir, OcrModelInstaller.fileName(pin))
        file.writeBytes(model.copyOf().also { it[100_000] = (it[100_000] + 1).toByte() })
        assertEquals(file, OcrModelInstaller.install(pin, dir, asset()))
        assertEquals(1, opened)
        assertContentEquals(model, file.readBytes())
    }

    @Test fun `a damaged copy with a damaged asset gives an error and leaves no file`() {
        val damaged = model.copyOf().also { it[7] = (it[7] + 1).toByte() }
        File(dir, OcrModelInstaller.fileName(pin)).writeBytes(damaged)
        val error = assertFailsWith<IOException> { OcrModelInstaller.install(pin, dir, asset(damaged)) }
        assertTrue(error.message!!.contains("SHA-256"), error.message)
        assertEquals(1, opened)
        assertEquals(emptyList(), dir.list()!!.toList())
    }

    @Test fun `an intact copy is read but not rewritten`() {
        val file = File(dir, OcrModelInstaller.fileName(pin)).apply { writeBytes(model) }
        val written = 1_600_000_000_000L
        assertTrue(file.setLastModified(written))
        assertEquals(file, OcrModelInstaller.install(pin, dir, asset()))
        assertEquals(0, opened)
        assertEquals(written, file.lastModified())
        assertContentEquals(model, file.readBytes())
    }

    @Test fun `a copy longer than the pin is replaced`() {
        val file = File(dir, OcrModelInstaller.fileName(pin)).apply { writeBytes(model + byteArrayOf(1, 2, 3)) }
        assertEquals(file, OcrModelInstaller.install(pin, dir, asset()))
        assertEquals(1, opened)
        assertContentEquals(model, file.readBytes())
    }

    @Test fun `stale copies and part files are removed`() {
        File(dir, "0000-old.onnx").writeBytes(byteArrayOf(1))
        File(dir, OcrModelInstaller.fileName(pin) + OcrModelInstaller.PART_SUFFIX).writeBytes(byteArrayOf(2))
        val file = OcrModelInstaller.install(pin, dir, asset())
        assertEquals(listOf(file.name), dir.list()!!.toList())
    }

    @Test fun `an asset with another hash leaves no file`() {
        val other = model.copyOf().also { it[5] = (it[5] + 1).toByte() }
        val error = assertFailsWith<IOException> { OcrModelInstaller.install(pin, dir, asset(other)) }
        assertTrue(error.message!!.contains("SHA-256"))
        assertEquals(emptyList(), dir.list()!!.toList())
    }

    @Test fun `a short or long asset leaves no file`() {
        assertFailsWith<IOException> { OcrModelInstaller.install(pin, dir, asset(model.copyOf(10))) }
        assertEquals(emptyList(), dir.list()!!.toList())
        assertFailsWith<IOException> { OcrModelInstaller.install(pin, dir, asset(model + 1)) }
        assertEquals(emptyList(), dir.list()!!.toList())
    }

    @Test fun `the pin file parses and refuses a bad one`() {
        val text = File(System.getProperty("fga.ocrModelPin")!!).readText()
        val parsed = OcrModelPin.parse(text.byteInputStream())
        assertEquals(
            OcrModelPin(
                "PP-OCRv6_rec_small.onnx",
                "6f327246b50388f3c176ae304bd95767ea6dc0c9ae92153ef8cbe210b3c14884",
                21234383,
            ),
            parsed,
        )
        for (bad in listOf(
            "file=a.onnx\nsha256=xyz\nsize=1",
            "file=../a.onnx\nsha256=${pin.sha256}\nsize=1",
            "file=a.onnx\nsha256=${pin.sha256}\nsize=0",
            "sha256=${pin.sha256}\nsize=1",
        )) {
            assertFailsWith<IOException>(bad) { OcrModelPin.parse(bad.byteInputStream()) }
        }
    }

    // #795, owner 2026-12-01
    @Test fun `the Korean pin file parses to the decided model`() {
        val file = File(System.getProperty("fga.koreanOcrModelPin")!!)
        val parsed = OcrModelPin.parse(file.inputStream())
        assertEquals(
            OcrModelPin(
                "korean_PP-OCRv5_rec_mobile.onnx",
                "cd6e2ea50f6943ca7271eb8c56a877a5a90720b7047fe9c41a2e541a25773c9b",
                13488748,
            ),
            parsed,
        )
        assertNotEquals(
            OcrModelInstaller.fileName(parsed),
            OcrModelInstaller.fileName(OcrModelPin.parse(File(System.getProperty("fga.ocrModelPin")!!).inputStream())),
        )
    }

    @Test fun `the two models install into folders of their own and keep each other`() {
        val main = File(dir, "ocr-model")
        val korean = File(dir, "ocr-model-kr")
        val koreanPin = OcrModelPin("k.onnx", sha256(model), model.size.toLong())
        val first = OcrModelInstaller.install(pin, main, asset(model))
        val second = OcrModelInstaller.install(koreanPin, korean, asset(model))
        OcrModelInstaller.install(pin, main, asset(model))
        assertTrue(second.isFile)
        OcrModelInstaller.install(koreanPin, korean, asset(model))
        assertTrue(first.isFile)
    }
}
