package io.github.fate_grand_automata.scripts.capture

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, #952
class CaptureC2CalcCorpusTest {
    private val folder = File(requireNotNull(System.getProperty("fga.captureC2Calc")) { "fga.captureC2Calc" })

    private val jst = 9L * 3_600_000
    private val day = 86_400_000L

    private fun jstMillis(
        year: Int,
        month: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int = 0,
        second: Int = 0,
        millis: Int = 0,
    ): Long {
        val calendar = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(year, month - 1, dayOfMonth, hour, minute, second)
        return calendar.timeInMillis + millis - jst
    }

    private val dayInputs: List<Long> = buildList {
        add(jstMillis(2026, 12, 9, 4))
        add(jstMillis(2026, 12, 9, 4) - 1)
        add(jstMillis(2026, 12, 9, 4) + 1)
        add(jstMillis(2026, 12, 9, 3, 59, 59))
        add(jstMillis(2026, 12, 9, 4, 0, 1))
        add(jstMillis(2026, 12, 9, 0))
        add(jstMillis(2026, 12, 8, 23, 59, 59, 999))
        add(jstMillis(2026, 12, 9, 12))
        add(jstMillis(2026, 12, 9, 23, 59, 59, 999))
        add(jstMillis(2026, 12, 10, 3, 59, 59, 999))
        add(jstMillis(2026, 1, 1, 3, 59, 59))
        add(jstMillis(2026, 1, 1, 4))
        add(jstMillis(2027, 1, 1, 0))
        add(jstMillis(2024, 2, 29, 12))
        add(jstMillis(2024, 3, 1, 3, 59))
        add(jstMillis(2024, 3, 1, 4))
        add(jstMillis(2028, 2, 29, 4))
        add(jstMillis(2026, 3, 1, 3, 59, 59))
        add(jstMillis(2026, 3, 1, 4))
        add(jstMillis(2026, 12, 31, 20))
        add(jstMillis(2026, 12, 31, 19, 0))
        add(jstMillis(2026, 12, 31, 3, 59, 59))
        add(0L)
        add(1L)
        add(-1L)
        add(-day)
        add(-day - jst)
        add(jst)
        add(jst - 1)
        add(4 * 3_600_000L - jst)
        add(4 * 3_600_000L - jst - 1)
        add(-3_600_000L)
        add(-4 * 3_600_000L)
        add(-5 * 3_600_000L)
        add(-9 * 3_600_000L)
        add(-13 * 3_600_000L)
        add(1_800_000_000_000L)
        add(1_800_000_000_999L)
        add(4_102_444_800_000L)
        add(253_402_300_799_999L)
        add(1_000_000_000_000_000L)
        add(-2_208_988_800_000L)
        add(-1_000_000_000_000L)
        add(-10_000_000_000_000L)
    }

    private val apInputs: List<Triple<Long, Long, Long>> = buildList {
        val now = 1_800_000_000L
        for (max in listOf(142L, 1L, 0L, 20L, 999L)) {
            val offsets = listOf(
                -1_000_000L, -300L, -1L, 0L, 1L, 2L, 149L, 150L, 151L, 299L, 300L, 301L, 599L, 600L, 601L,
                899L, 900L, 901L, max * 300 - 1, max * 300, max * 300 + 1, (max + 1) * 300, 100_000L, 1_000_000_000L,
            )
            for (offset in offsets) add(Triple(max, now + offset, now))
        }
        add(Triple(142L, 0L, now))
        add(Triple(142L, Long.MAX_VALUE, now))
        add(Triple(142L, Long.MIN_VALUE, now))
        add(Triple(142L, now, Long.MIN_VALUE))
        add(Triple(142L, now, Long.MAX_VALUE))
        add(Triple(142L, Long.MAX_VALUE, Long.MIN_VALUE))
        add(Triple(142L, Long.MIN_VALUE, Long.MAX_VALUE))
        add(Triple(142L, 1L shl 60, 0L))
        add(
            Triple(
                142L,
                (1L shl 53) + 1,
                0L,
            ),
        )
        add(Triple(142L, (1L shl 53) + 301, 1L))
        add(Triple(142L, -5L, -10L))
        add(Triple(142L, -10L, -5L))
        add(
            Triple(
                Long.MAX_VALUE,
                now + 600,
                now,
            ),
        )
        add(Triple(-10L, now + 10, now))
        add(Triple(-10L, now, now))
        add(Triple(-10L, now - 10, now))
        add(Triple(Long.MIN_VALUE, now + 10, now))
    }

    private fun gameDayText(): String = dayInputs.joinToString(",\n", "[\n", "\n]\n") { ms ->
        val d = gameDay(ms)
        """{"epochMs":$ms,"year":${d.year},"month":${d.month},"day":${d.day}}"""
    }

    private fun summary(max: Long, recover: Long) =
        AccountSummary("n", 1, 0, max, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, recover)

    private fun apText(): String = apInputs.joinToString(",\n", "[\n", "\n]\n") { (max, recover, now) ->
        val atTime = runCatching {
            summary(max, recover).atTime(now).ap
        }.map { it.toString() }.getOrDefault("\"error\"")
        val state = AccountState(
            mapOf("userGame" to """[{"userId":"1","actMax":$max,"actRecoverAt":$recover}]"""),
            "[]",
            null,
            0,
            0,
        )
        val from = runCatching { AccountSummary.from(state, now) }.getOrNull()
        """{"max":$max,"recoverAt":$recover,"now":$now,"atTime":$atTime,"fromAp":${from?.ap ?: "\"error\""},"fromApMax":${from?.apMax ?: "\"error\""}}"""
    }

    private fun files() = mapOf(
        "game-day.json" to gameDayText().toByteArray(Charsets.UTF_8),
        "ap-recovery.json" to apText().toByteArray(Charsets.UTF_8),
    )

    @Test fun writeCorpus() {
        assumeTrue(System.getenv("FGA_C2_CORPUS_WRITE") == "1", "FGA_C2_CORPUS_WRITE is not set")
        folder.mkdirs()
        folder.listFiles { f -> f.isFile && f.name != ".gitattributes" }!!.forEach { assertTrue(it.delete(), it.path) }
        files().forEach { (name, bytes) -> File(folder, name).writeBytes(bytes) }
        println("C2 CALC CORPUS gameDay=${dayInputs.size} ap=${apInputs.size}")
    }

    @Test fun corpusMatchesTheKotlinCalculations() {
        val onDisk = folder.listFiles { f -> f.isFile && f.name != ".gitattributes" }!!.associate {
            it.name to
                it.readBytes()
        }
        val expected = files()
        assertEquals(expected.keys, onDisk.keys)
        for ((name, bytes) in expected) assertTrue(bytes.contentEquals(onDisk.getValue(name)), "differs: $name")
    }

    @Test fun theEdgesAreInTheTable() {
        assertTrue(gameDay(jstMillis(2026, 12, 9, 4)) == GameDay(2026, 12, 9))
        assertTrue(gameDay(jstMillis(2026, 12, 9, 4) - 1) == GameDay(2026, 12, 8))
        assertTrue(dayInputs.size >= 40 && apInputs.size >= 100)
    }
}
