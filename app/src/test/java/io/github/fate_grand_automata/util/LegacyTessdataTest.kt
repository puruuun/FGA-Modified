package io.github.fate_grand_automata.util

import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LegacyTessdataTest {
    @TempDir lateinit var filesDir: File

    @Test fun `the folder with the three files is gone and other files stay`() {
        val tessdata = File(filesDir, "tessdata").apply { mkdir() }
        listOf("eng.traineddata", "jpn_weekly.traineddata", "kor_weekly.traineddata").forEach {
            File(tessdata, it).writeText("x")
        }
        File(filesDir, "capture").mkdir()
        File(filesDir, "capture/names.json").writeText("x")
        File(filesDir, "tessdata-other.txt").writeText("x")
        deleteLegacyTessdata(File(filesDir, "tessdata"))
        assertFalse(tessdata.exists())
        assertTrue(File(filesDir, "capture/names.json").exists())
        assertTrue(File(filesDir, "tessdata-other.txt").exists())
    }

    @Test fun `a missing folder is a no-op`() {
        File(filesDir, "keep.txt").writeText("x")
        deleteLegacyTessdata(File(filesDir, "tessdata"))
        deleteLegacyTessdata(File(filesDir, "tessdata"))
        assertEquals(listOf("keep.txt"), filesDir.list()!!.toList())
    }

    @Test fun `an I-O failure does not throw`() {
        val failing = object : File(filesDir, "tessdata") {
            override fun isDirectory(): Boolean = throw IOException("disk error")
        }
        deleteLegacyTessdata(failing)
    }
}
