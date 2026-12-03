package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineGiftField
import io.github.fate_grand_automata.scripts.modules.EngineGiftUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineTurnsField
import io.github.fate_grand_automata.scripts.modules.EngineTurnsUnknownReason
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.supportSelection.EngineField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.EngineScore
import io.github.fate_grand_automata.scripts.supportSelection.EngineUnknownReason
import io.github.lib_automata.Match
import io.github.lib_automata.MeanColor
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

class RustSupportScoreEngineTest {
    /**
     * Answers what fga-ffi answers: a read when a model is loaded, the not-loaded error reply
     * otherwise, a refused second load, and 1 or 0 from unload. [slot] is the process-wide engine
     * slot, shared by fakes that stand for two runs; [events] records both runs' loads and unloads
     * in order. [failOn] makes one call throw what a library that does not match RustSensing throws.
     */
    private class FakeNative(
        val libraryError: String? = null,
        val loadAnswer: String = "OK: 12",
        val failOn: String? = null,
        val fatalOn: String? = null,
        val loadGate: CountDownLatch? = null,
        val readGate: CountDownLatch? = null,
        val slot: AtomicBoolean = AtomicBoolean(false),
        val name: String = "",
        val events: MutableList<String> = Collections.synchronizedList(mutableListOf()),
        @Volatile var busyPolls: Int = 0,
        @Volatile var refuseLoads: Int = 0,
    ) : ScoreNative {
        val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val entered = CountDownLatch(1)

        /** Counts down when this run found the slot filled. */
        val sawBusySlot = CountDownLatch(1)

        val loaded: Boolean get() = slot.get()

        private fun call(name: String) {
            calls += name
            if (failOn == name) throw UnsatisfiedLinkError("No implementation found for $name")
            if (fatalOn == name) throw OutOfMemoryError("test: $name")
        }

        override fun loadLibrary(): String? = libraryError.also { call("library") }

        override fun load(modelPath: String): String {
            call("load")
            loadGate?.let { entered.countDown(); it.await(10, TimeUnit.SECONDS) }
            if (refuseLoads > 0) {
                refuseLoads--
                return ScoreWire.ALREADY_LOADED_REPLY
            }
            if (loadAnswer.startsWith("OK: ")) {
                if (!slot.compareAndSet(false, true)) return ScoreWire.ALREADY_LOADED_REPLY
                events += "load $name"
            }
            return loadAnswer
        }

        override fun readScore(pixels: ByteArray, width: Int, height: Int): IntArray? {
            call("read")
            readGate?.let { entered.countDown(); it.await(10, TimeUnit.SECONDS) }
            return if (loaded) ScoreWireTest.GOLDEN_COMPOUND else NOT_LOADED_REPLY
        }

        /** What fga-ffi's readNpLevel answers on the same slot; [npReply] stands for another answer of it. */
        @Volatile var npReply: IntArray? = null

        /** What fga-ffi's readSkillLevel answers on the same slot; [skillReply] stands for another answer of it. */
        @Volatile var skillReply: IntArray? = null

        override fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? {
            call("readSkill")
            return if (loaded) skillReply ?: SkillLevelWireTest.GOLDEN_SKILL_PANEL else SKILL_NOT_LOADED_REPLY
        }

        /** What fga-ffi's readNpTurns answers on the same slot; [turnsReply] stands for another answer of it. */
        @Volatile var turnsReply: IntArray? = null

        /** What fga-ffi's readWeekly answers on the same slot; [weeklyReply] stands for another answer of it. */
        @Volatile var weeklyReply: IntArray? = null

        override fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? {
            call("readWeekly")
            val korean = WeeklyCrop.entries.any { it.code == crop && it.isKorean }
            return when {
                !loaded -> WEEKLY_NOT_LOADED_REPLY
                korean && !koreanLoaded -> KOREAN_NOT_LOADED_REPLY
                korean -> koreanReply ?: WeeklyWireTest.GOLDEN_WEEKLY_TEXT
                else -> weeklyReply ?: WeeklyWireTest.GOLDEN_WEEKLY_AP
            }
        }

        /** fga-ffi's Korean recogniser inside the loaded engine: `unload` drops it with the engine. */
        @Volatile var koreanLoaded = false

        /** What fga-ffi's loadKorean answers when it may load; an `ERR: ` stands for a model it cannot load. */
        @Volatile var koreanAnswer: String = "OK: 7"

        /** What a Korean read answers while the Korean recogniser is loaded. */
        @Volatile var koreanReply: IntArray? = null

        val koreanPaths: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override fun loadKorean(modelPath: String): String {
            call("loadKorean")
            koreanPaths += modelPath
            if (!loaded) return "ERR: the support-score engine is not loaded"
            if (koreanLoaded) return "ERR: the Korean recogniser is already loaded; unload it before loading again"
            if (koreanAnswer.startsWith("OK: ")) koreanLoaded = true
            return koreanAnswer
        }

        override fun unloadKorean(): Int {
            call("unloadKorean")
            val had = loaded && koreanLoaded
            koreanLoaded = false
            return if (had) ScoreWire.CODE_YES else ScoreWire.CODE_NO
        }

        /** What fga-ffi's readGiftCount answers on the same slot; [giftReply] stands for another answer of it. */
        @Volatile var giftReply: IntArray? = null

        override fun readGiftCount(pixels: ByteArray, width: Int, height: Int): IntArray? {
            call("readGift")
            return if (loaded) giftReply ?: GiftCountWireTest.GOLDEN_GIFT_COUNT else GIFT_NOT_LOADED_REPLY
        }

        /** What fga-ffi's readBond answers on the same slot; [bondReply] stands for another answer of it. */
        @Volatile var bondReply: IntArray? = null

        override fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? {
            call("readBond")
            return if (loaded) bondReply ?: BondWireTest.GOLDEN_BOND_GAIN else BOND_NOT_LOADED_REPLY
        }

        override fun readNpTurns(pixels: ByteArray, width: Int, height: Int): IntArray? {
            call("readTurns")
            return if (loaded) turnsReply ?: NpTurnsWireTest.GOLDEN_TURNS else TURNS_NOT_LOADED_REPLY
        }

        override fun readNpLevel(pixels: ByteArray, width: Int, height: Int): IntArray? {
            call("readNp")
            return if (loaded) npReply ?: NpLevelWireTest.GOLDEN_NP_LEVEL else NP_NOT_LOADED_REPLY
        }

        override fun unload(): Int {
            call("unload")
            events += "unload $name"
            koreanLoaded = false
            return if (slot.getAndSet(false)) ScoreWire.CODE_YES else ScoreWire.CODE_NO
        }

        override fun isLoaded(): Int {
            calls += "isLoaded"
            if (busyPolls > 0) {
                busyPolls--
                sawBusySlot.countDown()
                return ScoreWire.CODE_BUSY
            }
            return if (loaded) ScoreWire.CODE_YES.also { sawBusySlot.countDown() } else ScoreWire.CODE_NO
        }
    }

    private class FakePattern(
        override val width: Int = 60,
        override val height: Int = 30,
        private val gray: () -> ByteArray?,
    ) : Pattern {
        override var tag = ""
        override fun grayPixels() = gray()
        override fun resize(size: Size): Pattern = error("unused")
        override fun resize(target: Pattern, size: Size) = error("unused")
        override fun findMatches(template: Pattern, similarity: Double): Sequence<Match> = error("unused")
        override fun crop(region: Region): Pattern = error("unused")
        override fun save(stream: OutputStream) = error("unused")
        override fun copy(): Pattern = error("unused")
        override fun threshold(value: Double): Pattern = error("unused")
        override fun isWhite() = error("unused")
        override fun isBlack() = error("unused")
        override fun floodFill(x: Double, y: Double, maxDiff: Double, newValue: Double): Pattern = error("unused")
        override fun meanColor(): MeanColor? = null
        override fun close() = Unit
    }

    private val field = FakePattern { ByteArray(1800) }

    /** A KR NP level suffix at 720p. */
    private val suffix = FakePattern(52, 28) { ByteArray(52 * 28) }
    private val npUnavailable = EngineNpField.Unknown(EngineNpUnknownReason.Unavailable)
    private val npEngineError = EngineNpField.Unknown(EngineNpUnknownReason.EngineError)
    private val model = File("model.onnx")

    private fun engine(
        native: ScoreNative,
        mainThread: Boolean = false,
        slotWait: Duration = 5.seconds,
        stopRequested: () -> Boolean = { false },
        prepare: () -> File = { model },
    ) = RustSupportScoreEngine(native, prepare, isMainThread = { mainThread }, slotWait = slotWait, stopRequested = stopRequested)

    /** The calls without the `isLoaded` polls, whose number depends on timing. */
    private val FakeNative.work get() = calls.filter { it != "isLoaded" }

    private val unavailable = EngineField.Unknown(EngineUnknownReason.Unavailable)
    private val engineError = EngineField.Unknown(EngineUnknownReason.EngineError)

    @Test fun `nothing loads until the first use, and only once`() {
        val native = FakeNative()
        val engine = engine(native)
        assertEquals(emptyList(), native.work)
        assertNull(engine.loadTime)
        val score = engine.read(field)
        assertEquals(EngineField.Value(62), score.classScore)
        assertEquals(1234.microseconds, score.engineTime)
        engine.read(field)
        assertTrue(engine.available)
        assertNull(engine.unavailableReason)
        assertNotNull(engine.loadTime)
        assertEquals(listOf("library", "load", "read", "read"), native.work)
    }

    @Test fun `a missing library makes the engine unavailable without a load`() {
        val native = FakeNative(libraryError = "dlopen failed: library \"libfga_ffi.so\" not found")
        val engine = engine(native)
        assertFalse(engine.available)
        assertTrue(engine.unavailableReason!!.contains("libfga_ffi.so did not load"))
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library"), native.work)
    }

    @Test fun `a missing model asset makes the engine unavailable`() {
        val native = FakeNative()
        val engine = engine(native, prepare = { throw FileNotFoundException("ocr/ocr-model.properties") })
        val score = engine.read(field)
        assertEquals(unavailable, score.grandScore)
        assertEquals("${RustSupportScoreEngine.MODEL_NOT_PREPARED}FileNotFoundException: ocr/ocr-model.properties", score.detail)
        assertEquals(listOf("library"), native.work)
    }

    @Test fun `an installed copy or folder that cannot be opened says so, not that the asset is missing`() {
        val path = "/data/user/0/app/no_backup/ocr-model/x.onnx.part: open failed: EACCES (Permission denied)"
        val engine = engine(FakeNative(), prepare = { throw FileNotFoundException(path) })
        assertEquals("${RustSupportScoreEngine.MODEL_NOT_PREPARED}FileNotFoundException: $path", engine.unavailableReason)
    }

    @Test fun `a model that does not match its pin makes the engine unavailable`() {
        val engine = engine(FakeNative(), prepare = { throw java.io.IOException("model asset has 5 bytes, the pin says 21234383") })
        assertFalse(engine.available)
        assertEquals(unavailable, engine.read(field).classScore)
    }

    @Test fun `a damaged installed copy and a damaged asset make the engine unavailable without a load`() {
        val dir = java.nio.file.Files.createTempDirectory("ocr-model").toFile()
        try {
            val bytes = ByteArray(4096) { it.toByte() }
            val pin = OcrModelPin("m.onnx", java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, bytes.size.toLong())
            val damaged = bytes.copyOf().also { it[10] = (it[10] + 1).toByte() }
            File(dir, OcrModelInstaller.fileName(pin)).writeBytes(damaged)
            val native = FakeNative()
            val engine = engine(native, prepare = { OcrModelInstaller.install(pin, dir) { damaged.inputStream() } })
            assertFalse(engine.available)
            assertTrue(engine.unavailableReason!!.startsWith("${RustSupportScoreEngine.MODEL_NOT_PREPARED}IOException: model asset has SHA-256"), engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
            assertEquals(listOf("library"), native.work)
            assertEquals(emptyList(), dir.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `a failed load makes the engine unavailable for the run`() {
        val native = FakeNative(loadAnswer = "ERR: inference backend: no such file")
        val engine = engine(native)
        assertFalse(engine.available)
        assertFalse(engine.available)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load"), native.work)
    }

    @Test fun `the main thread never loads`() {
        val native = FakeNative()
        val engine = engine(native, mainThread = true)
        assertFalse(engine.available)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(emptyList(), native.work)
    }

    @Test fun `a library that does not match the class makes nothing throw`() {
        for (call in listOf("library", "load")) {
            val engine = engine(FakeNative(failOn = call))
            assertFalse(engine.available, call)
            assertTrue(engine.unavailableReason!!.startsWith("UnsatisfiedLinkError"), call)
            assertEquals(unavailable, engine.read(field).classScore, call)
            engine.close()
        }
        val readFails = engine(FakeNative(failOn = "read"))
        val score = readFails.read(field)
        assertEquals(engineError, score.classScore)
        assertTrue(score.detail!!.startsWith("UnsatisfiedLinkError"))
        val unloadFails = FakeNative(failOn = "unload")
        engine(unloadFails).apply { read(field); close() }
        assertEquals(listOf("library", "load", "read", "unload"), unloadFails.work)
    }

    @Test fun `a close after a failing unload still ends closed`() {
        val native = FakeNative(failOn = "unload")
        val engine = engine(native)
        engine.read(field)
        engine.close()
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason)
        assertEquals(listOf("library", "load", "read", "unload"), native.work)
    }

    @Test fun `a field whose pixels cannot be read is an engine error for that field only`() {
        val native = FakeNative()
        val engine = engine(native)
        assertEquals(engineError, engine.read(FakePattern { null }).classScore)
        val score = engine.read(FakePattern { throw IllegalStateException("released Mat") })
        assertEquals(engineError, score.classScore)
        assertTrue(score.detail!!.contains("released Mat"))
        assertNull(engine.unavailableReason)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        assertEquals(listOf("library", "load", "read"), native.work)
    }

    /** Captures what the engine logs at warning level. */
    private class Warnings : timber.log.Timber.Tree() {
        val messages: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            if (priority == android.util.Log.WARN) messages += message
        }
    }

    private fun <T> withWarnings(block: (Warnings) -> T): T {
        val warnings = Warnings()
        timber.log.Timber.plant(warnings)
        try {
            return block(warnings)
        } finally {
            timber.log.Timber.uproot(warnings)
        }
    }

    /**
     * After a panic in a read, Rust answers that read with the panic as an error reply and drops
     * the model (score_engine_poisoned.rs), so the slot is empty and unload answers 0.
     */
    private class PanickingRead(val inner: FakeNative) : ScoreNative by inner {
        override fun readScore(pixels: ByteArray, width: Int, height: Int): IntArray? {
            inner.readScore(pixels, width, height)
            inner.slot.set(false)
            return errorReply(PANIC)
        }
    }

    @Test fun `an engine error in a read ends the engine for the run, logged once with its text`() = withWarnings { warnings ->
        val slot = AtomicBoolean(false)
        val inner = FakeNative(slot = slot)
        val engine = engine(PanickingRead(inner))
        val score = engine.read(field)
        assertEquals(engineError, score.classScore)
        assertEquals(PANIC, score.detail)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertFalse(engine.available)
        repeat(3) {
            val later = engine.read(field)
            assertEquals(unavailable, later.classScore)
            assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, later.detail)
        }
        assertEquals(listOf("library", "load", "read", "unload"), inner.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
        engine.close()
        assertEquals(listOf("library", "load", "read", "unload"), inner.work)
        assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason)

        // The next run's engine loads into the same slot and reads.
        val next = FakeNative(slot = slot)
        val nextEngine = engine(next)
        assertEquals(EngineField.Value(62), nextEngine.read(field).classScore)
        nextEngine.close()
        assertEquals(listOf("library", "load", "read", "unload"), next.work)
    }

    @Test fun `an error reply that leaves the model loaded unloads it at once`() = withWarnings { warnings ->
        val inner = FakeNative()
        val failing = object : ScoreNative by inner {
            override fun readScore(pixels: ByteArray, width: Int, height: Int): IntArray? {
                inner.readScore(pixels, width, height)
                return errorReply("inference backend: tract run failed")
            }
        }
        val engine = engine(failing)
        assertEquals(engineError, engine.read(field).classScore)
        assertFalse(inner.loaded)
        assertEquals(RustSupportScoreEngine.READ_FAILED + "inference backend: tract run failed", engine.unavailableReason)
        engine.close()
        assertEquals(listOf("library", "load", "read", "unload"), inner.work)
        assertEquals(1, warnings.messages.size, warnings.messages.toString())
    }

    @Test fun `errors that leave the VM unusable propagate`() {
        val engine = engine(FakeNative())
        assertFailsWith<OutOfMemoryError> { engine.read(FakePattern { throw OutOfMemoryError("test") }) }
    }

    @Test fun `a JNI failure or a malformed reply is an engine error that ends the engine`() {
        for (reply in listOf<IntArray?>(null, intArrayOf(0))) {
            val inner = FakeNative()
            val engine = RustSupportScoreEngine(object : ScoreNative by inner {
                override fun readScore(pixels: ByteArray, width: Int, height: Int): IntArray? = reply
            }, { model }, isMainThread = { false })
            val score = engine.read(field)
            assertEquals(engineError, score.classScore)
            assertTrue(score.detail!!.startsWith("malformed engine reply"), score.detail)
            assertEquals(RustSupportScoreEngine.READ_FAILED + score.detail, engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
            assertEquals(listOf("library", "load", "unload"), inner.work)
        }
    }

    @Test fun `the NP level read uses the score engine's one load, either read first`() {
        for (npFirst in listOf(true, false)) {
            val native = FakeNative()
            val engine = engine(native)
            if (npFirst) assertEquals(EngineNpField.Level(5), engine.readNpLevel(suffix).field)
            assertEquals(EngineField.Value(62), engine.read(field).classScore)
            val read = engine.readNpLevel(suffix)
            assertEquals(EngineNpField.Level(5), read.field)
            assertEquals("Lv.5", read.text)
            assertEquals(1234.microseconds, read.engineTime)
            engine.close()
            val reads = if (npFirst) listOf("readNp", "read", "readNp") else listOf("read", "readNp")
            assertEquals(listOf("library", "load") + reads + "unload", native.work)
        }
    }

    @Test fun `an engine error in an NP level read ends the engine for both reads`() = withWarnings { warnings ->
        val native = FakeNative().also { it.npReply = NpLevelWireTest.reply(-1, 0, PANIC, status = 1) }
        val engine = engine(native)
        val read = engine.readNpLevel(suffix)
        assertEquals(npEngineError, read.field)
        assertEquals(PANIC, read.detail)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertEquals(npUnavailable, engine.readNpLevel(suffix).field)
        assertEquals(unavailable, engine.read(field).classScore)
        engine.close()
        assertEquals(listOf("library", "load", "readNp", "unload"), native.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `a malformed NP level reply, a score reply included, is an engine error that ends the engine`() {
        for (reply in listOf<IntArray?>(null, intArrayOf(0), ScoreWireTest.GOLDEN_COMPOUND)) {
            val native = FakeNative().also { it.npReply = reply ?: intArrayOf() }
            val engine = engine(if (reply == null) object : ScoreNative by native {
                override fun readNpLevel(pixels: ByteArray, width: Int, height: Int): IntArray? = null
            } else native)
            val read = engine.readNpLevel(suffix)
            assertEquals(npEngineError, read.field)
            assertTrue(read.detail!!.startsWith("malformed engine reply"), read.detail)
            assertEquals(RustSupportScoreEngine.READ_FAILED + read.detail, engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
        }
    }

    @Test fun `an engine error in a score read ends the NP level read too`() = withWarnings { warnings ->
        val inner = FakeNative()
        val engine = engine(PanickingRead(inner))
        assertEquals(engineError, engine.read(field).classScore)
        val read = engine.readNpLevel(suffix)
        assertEquals(npUnavailable, read.field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, read.detail)
        assertEquals(listOf("library", "load", "read", "unload"), inner.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `a throw from the library in an NP level read is an engine error that ends the engine`() {
        val native = FakeNative()
        val engine = engine(object : ScoreNative by native {
            override fun readNpLevel(pixels: ByteArray, width: Int, height: Int): IntArray? =
                throw UnsatisfiedLinkError("No implementation found for readNpLevel")
        })
        val read = engine.readNpLevel(suffix)
        assertEquals(npEngineError, read.field)
        assertEquals("UnsatisfiedLinkError: No implementation found for readNpLevel", read.detail)
        assertEquals(RustSupportScoreEngine.READ_FAILED + read.detail, engine.unavailableReason)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load", "unload"), native.work)
        assertFailsWith<OutOfMemoryError> {
            engine(object : ScoreNative by FakeNative() {
                override fun readNpLevel(pixels: ByteArray, width: Int, height: Int): IntArray? = throw OutOfMemoryError("test")
            }).readNpLevel(suffix)
        }
    }

    @Test fun `an NP suffix without gray pixels is an engine error for that suffix only`() {
        val native = FakeNative()
        val engine = engine(native)
        val read = engine.readNpLevel(FakePattern(52, 28) { null })
        assertEquals(npEngineError, read.field)
        assertNull(engine.unavailableReason)
        assertEquals(EngineNpField.Level(5), engine.readNpLevel(suffix).field)
        assertEquals(listOf("library", "load", "readNp"), native.work)
    }

    @Test fun `an NP level read after close or before a failed load answers unavailable`() {
        val native = FakeNative()
        val engine = engine(native)
        engine.close()
        val read = engine.readNpLevel(suffix)
        assertEquals(npUnavailable, read.field)
        assertEquals(RustSupportScoreEngine.CLOSED, read.detail)
        val failed = engine(FakeNative(loadAnswer = "ERR: inference backend: no such file"))
        assertEquals(npUnavailable, failed.readNpLevel(suffix).field)
        assertEquals(emptyList(), native.work)
    }

    /** A skill panel crop at 720p. */
    private val skillPanel = FakePattern(145, 34) { ByteArray(145 * 34) }
    private val skillEngineError = EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError)
    private val skillUnavailable = EngineSkillField.Unknown(EngineSkillUnknownReason.Unavailable)

    @Test fun `the skill level read uses the same load as the other reads`() {
        val native = FakeNative()
        val engine = engine(native)
        val read = engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel)
        assertEquals(EngineSkillField.Level(10), read.field)
        assertEquals("Lv.10/10", read.text)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        assertEquals(EngineNpField.Level(5), engine.readNpLevel(suffix).field)
        engine.close()
        assertEquals(listOf("library", "load", "readSkill", "read", "readNp", "unload"), native.work)
    }

    @Test fun `an engine error in a skill level read ends the engine for every read`() = withWarnings { warnings ->
        val native = FakeNative().also { it.skillReply = SkillLevelWireTest.reply(-1, 0, PANIC, status = 1) }
        val engine = engine(native)
        val read = engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel)
        assertEquals(skillEngineError, read.field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertEquals(skillUnavailable, engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel).field)
        assertEquals(npUnavailable, engine.readNpLevel(suffix).field)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load", "readSkill", "unload"), native.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `a score or NP level read's engine error ends the skill level read too`() {
        val engine = engine(PanickingRead(FakeNative()))
        assertEquals(engineError, engine.read(field).classScore)
        val read = engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel)
        assertEquals(skillUnavailable, read.field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, read.detail)
    }

    @Test fun `a malformed skill reply, another reader's included, or a library throw is an engine error that ends the engine`() {
        val cases: List<(FakeNative) -> ScoreNative> = listOf(
            { n -> object : ScoreNative by n { override fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? = null } },
            { n -> n.also { it.skillReply = NpLevelWireTest.GOLDEN_NP_LEVEL } },
            { n -> n.also { it.skillReply = SkillLevelWireTest.GOLDEN_SKILL_ZERO } },
            { n -> object : ScoreNative by n {
                override fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? =
                    throw UnsatisfiedLinkError("No implementation found for readSkillLevel")
            } },
        )
        for (wrap in cases) {
            val native = FakeNative()
            val engine = engine(wrap(native))
            // The panel cannot show 0, so the zero reply is malformed for it.
            val read = engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel)
            assertEquals(skillEngineError, read.field, read.detail)
            assertEquals(RustSupportScoreEngine.READ_FAILED + read.detail, engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
        }
    }

    @Test fun `a skill crop without gray pixels is an engine error for that crop only and the request names the crop`() {
        val native = FakeNative()
        val crops = mutableListOf<Int>()
        val engine = engine(object : ScoreNative by native {
            override fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? {
                crops += crop
                return native.readSkillLevel(pixels, crop, width, height)
            }
        })
        assertEquals(skillEngineError, engine.readSkillLevel(FakePattern(145, 34) { null }, SkillLevelCrop.SkillPanel).field)
        assertNull(engine.unavailableReason)
        engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel)
        assertEquals(listOf(SkillLevelCrop.SkillPanel.code), crops)
    }

    /** An NP change turns crop at 720p (KR). */
    private val turnsCrop = FakePattern(13, 17) { ByteArray(13 * 17) }
    private val turnsEngineError = EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError)
    private val turnsUnavailable = EngineTurnsField.Unknown(EngineTurnsUnknownReason.Unavailable)

    @Test fun `the NP change turns read uses the same load as the other reads`() {
        val native = FakeNative()
        val engine = engine(native)
        val read = engine.readNpTurns(turnsCrop)
        assertEquals(EngineTurnsField.Turns(3), read.field)
        assertEquals("3", read.text)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        assertEquals(EngineSkillField.Level(10), engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel).field)
        engine.close()
        assertEquals(listOf("library", "load", "readTurns", "read", "readSkill", "unload"), native.work)
    }

    @Test fun `an engine error in an NP change turns read ends the engine for every read`() = withWarnings { warnings ->
        val native = FakeNative().also { it.turnsReply = NpTurnsWireTest.reply(-1, 0, PANIC, status = 1) }
        val engine = engine(native)
        assertEquals(turnsEngineError, engine.readNpTurns(turnsCrop).field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertEquals(turnsUnavailable, engine.readNpTurns(turnsCrop).field)
        assertEquals(skillUnavailable, engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel).field)
        assertEquals(npUnavailable, engine.readNpLevel(suffix).field)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load", "readTurns", "unload"), native.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `another read's engine error ends the NP change turns read too`() {
        val engine = engine(PanickingRead(FakeNative()))
        assertEquals(engineError, engine.read(field).classScore)
        val read = engine.readNpTurns(turnsCrop)
        assertEquals(turnsUnavailable, read.field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, read.detail)
    }

    @Test fun `a malformed turns reply, another reader's included, or a library throw is an engine error that ends the engine`() {
        val cases: List<(FakeNative) -> ScoreNative> = listOf(
            { n -> object : ScoreNative by n { override fun readNpTurns(pixels: ByteArray, width: Int, height: Int): IntArray? = null } },
            { n -> n.also { it.turnsReply = SkillLevelWireTest.GOLDEN_SKILL_ZERO } },
            { n -> n.also { it.turnsReply = NpLevelWireTest.GOLDEN_NP_LEVEL } },
            { n -> n.also { it.turnsReply = NpTurnsWireTest.reply(0, 0, "0") } },
            { n -> object : ScoreNative by n {
                override fun readNpTurns(pixels: ByteArray, width: Int, height: Int): IntArray? =
                    throw UnsatisfiedLinkError("No implementation found for readNpTurns")
            } },
        )
        for (wrap in cases) {
            val engine = engine(wrap(FakeNative()))
            val read = engine.readNpTurns(turnsCrop)
            assertEquals(turnsEngineError, read.field, read.detail)
            assertEquals(RustSupportScoreEngine.READ_FAILED + read.detail, engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
        }
    }

    @Test fun `a turns crop without gray pixels is an engine error for that crop only`() {
        val native = FakeNative()
        val engine = engine(native)
        assertEquals(turnsEngineError, engine.readNpTurns(FakePattern(13, 17) { null }).field)
        assertNull(engine.unavailableReason)
        assertEquals(EngineTurnsField.Turns(3), engine.readNpTurns(turnsCrop).field)
        assertEquals(listOf("library", "load", "readTurns"), native.work)
    }

    /** A bond gain crop at 720p. */
    private val gainCrop = FakePattern(215, 38) { ByteArray(215 * 38) }
    private val bondEngineError = EngineBondField.Unknown(EngineBondUnknownReason.EngineError)
    private val bondUnavailable = EngineBondField.Unknown(EngineBondUnknownReason.Unavailable)

    @Test fun `the bond read uses the same load as the other reads and names its crop`() {
        val native = FakeNative()
        val crops = mutableListOf<Int>()
        val engine = engine(object : ScoreNative by native {
            override fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? {
                crops += crop
                return native.readBond(pixels, crop, width, height)
            }
        })
        val read = engine.readBond(gainCrop, BondCrop.Gain)
        assertEquals(EngineBondField.Gain(1830, 1976), read.field)
        assertEquals("+1,830(+1,976)", read.text)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        assertEquals(EngineTurnsField.Turns(3), engine.readNpTurns(turnsCrop).field)
        engine.close()
        assertEquals(listOf("library", "load", "readBond", "read", "readTurns", "unload"), native.work)
        assertEquals(listOf(BondCrop.Gain.code), crops)
    }

    @Test fun `an engine error in a bond read ends the engine for every read`() = withWarnings { warnings ->
        val native = FakeNative().also { it.bondReply = BondWireTest.reply(-1, -1, 0, PANIC, status = 1) }
        val engine = engine(native)
        assertEquals(bondEngineError, engine.readBond(gainCrop, BondCrop.Gain).field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertEquals(bondUnavailable, engine.readBond(gainCrop, BondCrop.Gain).field)
        assertEquals(turnsUnavailable, engine.readNpTurns(turnsCrop).field)
        assertEquals(skillUnavailable, engine.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel).field)
        assertEquals(npUnavailable, engine.readNpLevel(suffix).field)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load", "readBond", "unload"), native.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `another read's engine error ends the bond read too`() {
        val engine = engine(PanickingRead(FakeNative()))
        assertEquals(engineError, engine.read(field).classScore)
        val read = engine.readBond(gainCrop, BondCrop.Gain)
        assertEquals(bondUnavailable, read.field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, read.detail)
    }

    @Test fun `a malformed bond reply, another reader's included, or a library throw is an engine error that ends the engine`() {
        val cases: List<(FakeNative) -> ScoreNative> = listOf(
            { n -> object : ScoreNative by n { override fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? = null } },
            { n -> n.also { it.bondReply = NpTurnsWireTest.GOLDEN_TURNS } },
            { n -> n.also { it.bondReply = SkillLevelWireTest.GOLDEN_SKILL_PANEL } },
            { n -> n.also { it.bondReply = BondWireTest.GOLDEN_BOND_LEVEL } },
            { n -> object : ScoreNative by n {
                override fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? =
                    throw UnsatisfiedLinkError("No implementation found for readBond")
            } },
        )
        for (wrap in cases) {
            val engine = engine(wrap(FakeNative()))
            // A level reply does not fit a gain crop, so it is malformed for it.
            val read = engine.readBond(gainCrop, BondCrop.Gain)
            assertEquals(bondEngineError, read.field, read.detail)
            assertEquals(RustSupportScoreEngine.READ_FAILED + read.detail, engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
        }
    }

    @Test fun `a bond crop without gray pixels is an engine error for that crop only`() {
        val native = FakeNative()
        val engine = engine(native)
        assertEquals(bondEngineError, engine.readBond(FakePattern(215, 38) { null }, BondCrop.Gain).field)
        assertNull(engine.unavailableReason)
        assertEquals(EngineBondField.Gain(1830, 1976), engine.readBond(gainCrop, BondCrop.Gain).field)
        assertEquals(listOf("library", "load", "readBond"), native.work)
    }

    /** A panel AP crop at 720p. */
    private val apCrop = FakePattern(50, 38) { ByteArray(50 * 38) }
    private val weeklyEngineError = EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError)
    private val weeklyUnavailable = EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.Unavailable)

    @Test fun `the weekly read uses the same load as the other reads and names its crop`() {
        val native = FakeNative()
        val crops = mutableListOf<Int>()
        val engine = engine(object : ScoreNative by native {
            override fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? {
                crops += crop
                return native.readWeekly(pixels, crop, width, height)
            }
        })
        assertEquals(EngineWeeklyField.Ap(21), engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        assertEquals(EngineBondField.Gain(1830, 1976), engine.readBond(gainCrop, BondCrop.Gain).field)
        engine.close()
        assertEquals(listOf("library", "load", "readWeekly", "read", "readBond", "unload"), native.work)
        assertEquals(listOf(WeeklyCrop.PanelAp.code), crops)
    }

    @Test fun `an engine error in a weekly read ends the engine for every read`() = withWarnings { warnings ->
        val native = FakeNative().also { it.weeklyReply = WeeklyWireTest.reply(-1, 0, PANIC, status = 1) }
        val engine = engine(native)
        assertEquals(weeklyEngineError, engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertEquals(weeklyUnavailable, engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        assertEquals(bondUnavailable, engine.readBond(gainCrop, BondCrop.Gain).field)
        assertEquals(turnsUnavailable, engine.readNpTurns(turnsCrop).field)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load", "readWeekly", "unload"), native.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `another read's engine error ends the weekly read too`() {
        val engine = engine(PanickingRead(FakeNative()))
        assertEquals(engineError, engine.read(field).classScore)
        val read = engine.readWeekly(apCrop, WeeklyCrop.PanelAp)
        assertEquals(weeklyUnavailable, read.field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, read.detail)
    }

    @Test fun `a malformed weekly reply, another reader's included, or a library throw is an engine error that ends the engine`() {
        val cases: List<(FakeNative) -> ScoreNative> = listOf(
            { n -> object : ScoreNative by n { override fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? = null } },
            { n -> n.also { it.weeklyReply = BondWireTest.GOLDEN_BOND_LEVEL } },
            { n -> n.also { it.weeklyReply = WeeklyWireTest.GOLDEN_WEEKLY_TEXT } },
            { n -> object : ScoreNative by n {
                override fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray? =
                    throw UnsatisfiedLinkError("No implementation found for readWeekly")
            } },
        )
        for (wrap in cases) {
            val engine = engine(wrap(FakeNative()))
            // A text answer does not fit an AP crop, so it is malformed for it.
            val read = engine.readWeekly(apCrop, WeeklyCrop.PanelAp)
            assertEquals(weeklyEngineError, read.field, read.detail)
            assertEquals(RustSupportScoreEngine.READ_FAILED + read.detail, engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
        }
    }

    /** A KR name ink crop at 720p. */
    private val krNameCrop = FakePattern(120, 21) { ByteArray(120 * 21) }
    private val koreanModel = File("korean.onnx")

    private fun koreanEngine(native: ScoreNative, prepared: MutableList<String> = mutableListOf(), mainThread: Boolean = false,
                             stopRequested: () -> Boolean = { false }, prepareKorean: () -> File = { koreanModel }) =
        RustSupportScoreEngine(native, { prepared += "model"; model }, isMainThread = { mainThread }, slotWait = 5.seconds,
            stopRequested = stopRequested, prepareKoreanModel = { prepared += "korean"; prepareKorean() })

    @Test fun `a stop before or during the Korean model's copy loads nothing and is final for the run`() {
        for (stopDuringCopy in listOf(false, true)) {
            val native = FakeNative()
            var stop = false
            val prepared = mutableListOf<String>()
            val engine = koreanEngine(native, prepared, stopRequested = { stop }, prepareKorean = {
                if (stopDuringCopy) stop = true
                koreanModel
            })
            assertNull(engine.unavailableReason(WeeklyCrop.PanelAp))
            if (!stopDuringCopy) stop = true
            assertEquals(RustSupportScoreEngine.KOREAN_STOPPED, engine.unavailableReason(WeeklyCrop.KrName), "$stopDuringCopy")
            assertEquals(RustSupportScoreEngine.KOREAN_STOPPED, engine.unavailableReason(WeeklyCrop.KrSpot), "$stopDuringCopy")
            assertFalse("loadKorean" in native.work, "$stopDuringCopy")
            assertEquals(if (stopDuringCopy) listOf("model", "korean") else listOf("model"), prepared)
            assertNull(engine.koreanLoadMillis)
            assertEquals(RustSupportScoreEngine.KOREAN_STOPPED, engine.koreanFailure)
        }
    }

    @Test fun `a close during the Korean model's copy loads nothing and closes the engine after it`() {
        val native = FakeNative()
        val copying = CountDownLatch(1)
        val release = CountDownLatch(1)
        val engine = koreanEngine(native, prepareKorean = {
            copying.countDown()
            release.await(10, TimeUnit.SECONDS)
            koreanModel
        })
        assertNull(engine.unavailableReason(WeeklyCrop.PanelAp))
        var why: String? = null
        val worker = thread { why = engine.unavailableReason(WeeklyCrop.KrName) }
        assertTrue(copying.await(10, TimeUnit.SECONDS))
        engine.close()
        release.countDown()
        worker.join(10_000)
        assertEquals(RustSupportScoreEngine.CLOSED, why)
        assertFalse("loadKorean" in native.work)
        assertFalse(native.loaded)
        assertNull(engine.koreanLoadMillis)
        assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason(WeeklyCrop.KrName))
    }

    @Test fun `a failed Korean load has no load time`() {
        val native = FakeNative().also { it.koreanAnswer = "ERR: broken" }
        val engine = koreanEngine(native)
        assertNotNull(engine.unavailableReason(WeeklyCrop.KrName))
        assertNull(engine.koreanLoadMillis)
        assertEquals("Korean model load failed: ERR: broken", engine.koreanFailure)
    }

    @Test fun `an unload of the Korean recogniser that does not answer dropped is reported, and an error ends the engine`() {
        // Rust found none: the Kotlin side follows, the engine stays.
        val none = FakeNative()
        val engine = koreanEngine(object : ScoreNative by none {
            override fun unloadKorean(): Int = none.unloadKorean().let { ScoreWire.CODE_NO }
        })
        assertNull(engine.unavailableReason(WeeklyCrop.KrName))
        engine.endRoute()
        assertEquals("the Korean recogniser's unload found none loaded", engine.koreanUnloadProblem)
        assertFalse(engine.koreanLoaded)
        assertNull(engine.unavailableReason)
        assertEquals(EngineWeeklyField.Ap(21), engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        // An error code or a throw: the Rust side is unknown, so the whole engine ends for the run.
        for ((what, unload) in listOf<Pair<String, (FakeNative) -> Int>>(
            "error code" to { _ -> ScoreWire.CODE_ERROR },
            "throw" to { _ -> throw UnsatisfiedLinkError("No implementation found for unloadKorean") },
        )) {
            val native = FakeNative()
            val failing = koreanEngine(object : ScoreNative by native {
                override fun unloadKorean(): Int = unload(native)
            })
            assertNull(failing.unavailableReason(WeeklyCrop.KrName), what)
            failing.endRoute()
            assertNotNull(failing.koreanUnloadProblem, what)
            assertFalse(failing.koreanLoaded, what)
            assertFalse(native.loaded, what)
            assertTrue(failing.unavailableReason!!.startsWith(RustSupportScoreEngine.READ_FAILED), "$what: ${failing.unavailableReason}")
            assertEquals(weeklyUnavailable, failing.readWeekly(apCrop, WeeklyCrop.PanelAp).field, what)
        }
    }

    @Test fun `only a Korean kind loads the Korean recogniser, once, on the loaded engine`() {
        val native = FakeNative()
        val prepared = mutableListOf<String>()
        val engine = koreanEngine(native, prepared)
        for (kind in WeeklyCrop.entries.filter { !it.isKorean }) assertNull(engine.unavailableReason(kind), "$kind")
        assertEquals(EngineWeeklyField.Ap(21), engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        assertEquals(listOf("library", "load", "readWeekly", "read"), native.work)
        assertEquals(listOf("model"), prepared)
        assertFalse(engine.koreanLoaded)

        assertNull(engine.unavailableReason(WeeklyCrop.KrName))
        assertTrue(engine.koreanLoaded)
        assertNotNull(engine.koreanLoadMillis)
        assertEquals(listOf(koreanModel.path), native.koreanPaths)
        val read = engine.readWeekly(krNameCrop, WeeklyCrop.KrName)
        assertEquals(EngineWeeklyField.Text, read.field, read.detail)
        assertNull(engine.unavailableReason(WeeklyCrop.KrSpot))
        assertEquals(EngineWeeklyField.Text, engine.readWeekly(krNameCrop, WeeklyCrop.KrSpot).field)
        assertEquals(listOf("model", "korean"), prepared)
        assertEquals(1, native.work.count { it == "loadKorean" })
    }

    @Test fun `a Korean read loads the Korean recogniser itself when nothing asked first`() {
        val native = FakeNative()
        val engine = koreanEngine(native)
        assertEquals(EngineWeeklyField.Text, engine.readWeekly(krNameCrop, WeeklyCrop.KrName).field)
        assertEquals(listOf("library", "load", "loadKorean", "readWeekly"), native.work)
    }

    @Test fun `the route's end unloads the Korean recogniser and keeps the engine`() {
        val native = FakeNative()
        val engine = koreanEngine(native)
        engine.endRoute()
        assertEquals(emptyList(), native.work)
        assertNull(engine.unavailableReason(WeeklyCrop.KrSpot))
        engine.endRoute()
        engine.endRoute()
        assertFalse(engine.koreanLoaded)
        assertFalse(native.koreanLoaded)
        assertTrue(native.loaded)
        assertEquals(EngineWeeklyField.Ap(21), engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        assertEquals(listOf("library", "load", "loadKorean", "unloadKorean", "readWeekly"), native.work)
        // A later route of the same run loads it again.
        assertNull(engine.unavailableReason(WeeklyCrop.KrName))
        assertEquals(2, native.work.count { it == "loadKorean" })
    }

    @Test fun `closing the engine drops the Korean recogniser with it`() {
        val native = FakeNative()
        val engine = koreanEngine(native)
        assertNull(engine.unavailableReason(WeeklyCrop.KrName))
        engine.close()
        assertFalse(native.loaded)
        assertFalse(native.koreanLoaded)
        assertFalse(engine.koreanLoaded)
        engine.endRoute()
        assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason(WeeklyCrop.KrName))
        assertEquals(listOf("library", "load", "loadKorean", "unload"), native.work)
    }

    @Test fun `a Korean model that cannot be prepared or loaded leaves only the Korean kinds unavailable, for the run`() {
        for ((what, setUp) in listOf<Pair<String, (FakeNative) -> (() -> File)>>(
            "missing asset" to { _ -> { throw FileNotFoundException("ocr/korean-ocr-model.properties") } },
            "load error" to { n -> n.koreanAnswer = "ERR: Translating node #1 \"x\" Unimplemented(Attention)"; { koreanModel } },
        )) {
            val native = FakeNative()
            val prepared = mutableListOf<String>()
            val engine = koreanEngine(native, prepared, prepareKorean = setUp(native))
            val why = engine.unavailableReason(WeeklyCrop.KrName)
            assertNotNull(why, what)
            assertTrue(
                why.startsWith(RustSupportScoreEngine.KOREAN_NOT_PREPARED) || why.startsWith("Korean model load failed: ERR: "),
                "$what: $why",
            )
            assertEquals(why, engine.unavailableReason(WeeklyCrop.KrSpot), what)
            val read = engine.readWeekly(krNameCrop, WeeklyCrop.KrName)
            assertEquals(weeklyUnavailable, read.field, what)
            assertEquals(why, read.detail, what)
            // Nothing else is affected, and nothing is retried.
            assertNull(engine.unavailableReason, what)
            assertNull(engine.unavailableReason(WeeklyCrop.Name), what)
            assertEquals(EngineWeeklyField.Ap(21), engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field, what)
            assertEquals(1, prepared.count { it == "korean" }, what)
            assertEquals(1, native.work.count { it == "readWeekly" }, "$what: ${native.work}")
        }
    }

    @Test fun `the Korean recogniser never loads on the main thread or after a close`() {
        val native = FakeNative()
        val main = koreanEngine(native, mainThread = true)
        assertNotNull(main.unavailableReason(WeeklyCrop.KrName))
        assertEquals(emptyList(), native.work)
        val closed = koreanEngine(FakeNative())
        closed.close()
        assertEquals(RustSupportScoreEngine.CLOSED, closed.unavailableReason(WeeklyCrop.KrName))
    }

    @Test fun `an engine error in a Korean read ends the whole engine for the run`() = withWarnings { warnings ->
        val native = FakeNative().also { it.koreanReply = WeeklyWireTest.reply(-1, 0, PANIC, status = 1) }
        val engine = koreanEngine(native)
        assertEquals(weeklyEngineError, engine.readWeekly(krNameCrop, WeeklyCrop.KrName).field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason(WeeklyCrop.KrSpot))
        assertEquals(weeklyUnavailable, engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        assertEquals(unavailable, engine.read(field).classScore)
        assertFalse(native.loaded)
        assertFalse(engine.koreanLoaded)
        engine.endRoute()
        assertEquals(listOf("library", "load", "loadKorean", "readWeekly", "unload"), native.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `a weekly crop without gray pixels is an engine error for that crop only`() {
        val native = FakeNative()
        val engine = engine(native)
        assertEquals(weeklyEngineError, engine.readWeekly(FakePattern(50, 38) { null }, WeeklyCrop.PanelAp).field)
        assertNull(engine.unavailableReason)
        assertEquals(EngineWeeklyField.Ap(21), engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
        assertEquals(listOf("library", "load", "readWeekly"), native.work)
    }

    /** A gift box count crop at 720p. */
    private val giftCrop = FakePattern(150, 50) { ByteArray(150 * 50) }
    private val giftEngineError = EngineGiftField.Unknown(EngineGiftUnknownReason.EngineError)
    private val giftUnavailable = EngineGiftField.Unknown(EngineGiftUnknownReason.Unavailable)

    @Test fun `the gift box count read uses the same load as the other reads`() {
        val native = FakeNative()
        val engine = engine(native)
        assertEquals(EngineGiftField.Count(5), engine.readGiftCount(giftCrop).field)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        engine.close()
        assertEquals(listOf("library", "load", "readGift", "read", "unload"), native.work)
    }

    @Test fun `an engine error in a gift box count read ends the engine for every read`() = withWarnings { warnings ->
        val native = FakeNative().also { it.giftReply = GiftCountWireTest.reply(-1, 0, PANIC, status = 1) }
        val engine = engine(native)
        assertEquals(giftEngineError, engine.readGiftCount(giftCrop).field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, engine.unavailableReason)
        assertEquals(giftUnavailable, engine.readGiftCount(giftCrop).field)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load", "readGift", "unload"), native.work)
        assertEquals(1, warnings.messages.count { it.contains(PANIC) }, warnings.messages.toString())
    }

    @Test fun `another read's engine error ends the gift box count read too`() {
        val engine = engine(PanickingRead(FakeNative()))
        assertEquals(engineError, engine.read(field).classScore)
        val read = engine.readGiftCount(giftCrop)
        assertEquals(giftUnavailable, read.field)
        assertEquals(RustSupportScoreEngine.READ_FAILED + PANIC, read.detail)
    }

    @Test fun `a malformed gift box count reply, another reader's included, or a library throw is an engine error that ends the engine`() {
        val cases: List<(FakeNative) -> ScoreNative> = listOf(
            { n -> object : ScoreNative by n { override fun readGiftCount(pixels: ByteArray, width: Int, height: Int): IntArray? = null } },
            { n -> n.also { it.giftReply = NpTurnsWireTest.GOLDEN_TURNS } },
            { n -> n.also { it.giftReply = NpLevelWireTest.GOLDEN_NP_LEVEL } },
            { n -> object : ScoreNative by n {
                override fun readGiftCount(pixels: ByteArray, width: Int, height: Int): IntArray? =
                    throw UnsatisfiedLinkError("No implementation found for readGiftCount")
            } },
        )
        for (wrap in cases) {
            val engine = engine(wrap(FakeNative()))
            val read = engine.readGiftCount(giftCrop)
            assertEquals(giftEngineError, read.field, read.detail)
            assertEquals(RustSupportScoreEngine.READ_FAILED + read.detail, engine.unavailableReason)
            assertEquals(unavailable, engine.read(field).classScore)
        }
    }

    @Test fun `gift box count reads never load or unload the Korean recogniser`() {
        val native = FakeNative()
        val engine = engine(native)
        repeat(3) { assertEquals(EngineGiftField.Count(5), engine.readGiftCount(giftCrop).field) }
        engine.close()
        assertEquals(listOf("library", "load", "readGift", "readGift", "readGift", "unload"), native.work)
        assertFalse("loadKorean" in native.work || "unloadKorean" in native.work)
    }

    @Test fun `a gift box count crop without gray pixels is an engine error for that crop only`() {
        val native = FakeNative()
        val engine = engine(native)
        assertEquals(giftEngineError, engine.readGiftCount(FakePattern(150, 50) { null }).field)
        assertNull(engine.unavailableReason)
        assertEquals(EngineGiftField.Count(5), engine.readGiftCount(giftCrop).field)
        assertEquals(listOf("library", "load", "readGift"), native.work)
    }

    @Test fun `close unloads once and later reads are unavailable`() {
        val native = FakeNative()
        val engine = engine(native)
        engine.read(field)
        engine.close()
        engine.close()
        assertEquals(unavailable, engine.read(field).classScore)
        assertFalse(engine.available)
        assertEquals(listOf("library", "load", "read", "unload"), native.work)
    }

    @Test fun `close before any use calls nothing and nothing loads afterwards`() {
        val native = FakeNative()
        val engine = engine(native)
        engine.close()
        assertFalse(engine.available)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(emptyList(), native.work)
    }

    @Test fun `close does not wait for a load, and the engine ends unloaded`() {
        val gate = CountDownLatch(1)
        val native = FakeNative(loadGate = gate)
        val engine = engine(native)
        val worker = thread { engine.read(field) }
        assertTrue(native.entered.await(10, TimeUnit.SECONDS))
        val closer = thread { engine.close() }
        closer.join(5_000)
        assertFalse(closer.isAlive, "close waited for the load")
        assertEquals(unavailable, engine.read(field).classScore)
        gate.countDown()
        worker.join(10_000)
        assertFalse(native.loaded)
        assertEquals(listOf("library", "load", "unload"), native.work)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(1, native.calls.count { it == "unload" })
    }

    @Test fun `close does not wait for a read, and the engine ends unloaded`() {
        val gate = CountDownLatch(1)
        val native = FakeNative(readGate = gate)
        val engine = engine(native)
        assertTrue(engine.available)
        val worker = thread { engine.read(field) }
        assertTrue(native.entered.await(10, TimeUnit.SECONDS))
        val closer = thread { engine.close() }
        closer.join(5_000)
        assertFalse(closer.isAlive, "close waited for the read")
        gate.countDown()
        worker.join(10_000)
        assertFalse(native.loaded)
        assertEquals(unavailable, engine.read(field).classScore)
        assertEquals(listOf("library", "load", "read", "unload"), native.work)
    }

    @Test fun `the next run loads only after the previous run's engine unloaded`() {
        val slot = AtomicBoolean(false)
        val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val gate = CountDownLatch(1)
        val nativeA = FakeNative(readGate = gate, slot = slot, name = "A", events = events)
        val nativeB = FakeNative(slot = slot, name = "B", events = events)
        val a = engine(nativeA)
        assertTrue(a.available)
        val workerA = thread { a.read(field) }
        assertTrue(nativeA.entered.await(10, TimeUnit.SECONDS))
        a.close()
        val b = engine(nativeB)
        var scoreB: EngineScore? = null
        val workerB = thread { scoreB = b.read(field) }
        assertTrue(nativeB.sawBusySlot.await(10, TimeUnit.SECONDS))
        gate.countDown()
        workerA.join(10_000)
        workerB.join(10_000)
        assertEquals(EngineField.Value(62), scoreB!!.classScore)
        assertEquals(EngineField.Value(62), b.read(field).classScore)
        b.close()
        assertEquals(listOf("load A", "unload A", "load B", "unload B"), events.toList())
        assertEquals(1, nativeA.calls.count { it == "unload" })
        assertEquals(1, nativeB.calls.count { it == "unload" })
        assertEquals(1, nativeB.calls.count { it == "load" })
        assertFalse(slot.get())
    }

    @Test fun `a slot that stays filled past the wait leaves the run without an engine and loads nothing`() {
        val slot = AtomicBoolean(true)
        val native = FakeNative(slot = slot, name = "B")
        val engine = engine(native, slotWait = 100.milliseconds)
        assertEquals(RustSupportScoreEngine.SLOT_BUSY, engine.unavailableReason)
        assertEquals(unavailable, engine.read(field).classScore)
        engine.close()
        assertEquals(listOf("library"), native.work)
        assertTrue(slot.get())
    }

    @Test fun `a close during the wait ends it without a load`() {
        val slot = AtomicBoolean(true)
        val native = FakeNative(slot = slot, name = "B")
        val engine = engine(native)
        var reason: String? = null
        val worker = thread { reason = engine.unavailableReason }
        assertTrue(native.sawBusySlot.await(10, TimeUnit.SECONDS))
        engine.close()
        worker.join(10_000)
        assertFalse(worker.isAlive)
        assertEquals(RustSupportScoreEngine.CLOSED, reason)
        assertEquals(listOf("library"), native.work)
        assertTrue(slot.get())
    }

    @Test fun `a fatal error while a reader finishes the close leaves the lock free`() {
        val gate = CountDownLatch(1)
        val native = FakeNative(readGate = gate, fatalOn = "unload")
        val engine = engine(native)
        assertTrue(engine.available)
        var thrown: Throwable? = null
        val worker = thread { try { engine.read(field) } catch (t: Throwable) { thrown = t } }
        assertTrue(native.entered.await(10, TimeUnit.SECONDS))
        engine.close()
        gate.countDown()
        worker.join(10_000)
        assertTrue(thrown is OutOfMemoryError)
        val lock = RustSupportScoreEngine::class.java.getDeclaredField("work").apply { isAccessible = true }.get(engine)
        assertFalse((lock as java.util.concurrent.locks.ReentrantLock).isLocked)
        assertEquals(unavailable, engine.read(field).classScore)
    }

    @Test fun `an interrupted wait keeps the interrupt and loads nothing`() {
        val native = FakeNative(slot = AtomicBoolean(true), name = "B")
        val engine = engine(native)
        var reason: String? = null
        var stillInterrupted = false
        val worker = thread {
            reason = engine.unavailableReason
            stillInterrupted = Thread.currentThread().isInterrupted
        }
        assertTrue(native.sawBusySlot.await(10, TimeUnit.SECONDS))
        worker.interrupt()
        worker.join(10_000)
        assertFalse(worker.isAlive)
        assertTrue(reason!!.contains("interrupted"))
        assertTrue(stillInterrupted)
        assertEquals(listOf("library"), native.work)
    }

    @Test fun `a busy slot is waited for and never loaded over`() {
        val native = FakeNative(busyPolls = 3)
        val engine = engine(native)
        assertNull(engine.unavailableReason)
        assertEquals(listOf("isLoaded", "isLoaded", "isLoaded", "isLoaded", "load"), native.calls.drop(1))
    }

    @Test fun `a refused load is retried once the slot is free`() {
        val native = FakeNative(refuseLoads = 1)
        val engine = engine(native)
        assertNull(engine.unavailableReason)
        assertEquals(2, native.calls.count { it == "load" })
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
    }

    @Test fun `a slot kept by a third run ends at the bound`() {
        val native = FakeNative(refuseLoads = Int.MAX_VALUE)
        val engine = engine(native, slotWait = 100.milliseconds)
        assertEquals(RustSupportScoreEngine.SLOT_BUSY, engine.unavailableReason)
        assertFalse(native.loaded)
    }

    @Test fun `another load error fails at once`() {
        val native = FakeNative(loadAnswer = "ERR: inference backend: bad model")
        val engine = engine(native)
        assertEquals("model load failed: ERR: inference backend: bad model", engine.unavailableReason)
        assertEquals(1, native.calls.count { it == "load" })
    }

    @Test fun `a stop during the wait ends it long before the bound and loads nothing`() {
        val stopped = AtomicBoolean(false)
        val native = FakeNative(slot = AtomicBoolean(true), name = "B")
        val engine = engine(native, slotWait = 30.seconds, stopRequested = { stopped.get() })
        var reason: String? = null
        val worker = thread { reason = engine.unavailableReason }
        assertTrue(native.sawBusySlot.await(10, TimeUnit.SECONDS))
        stopped.set(true)
        worker.join(5_000)
        assertFalse(worker.isAlive)
        assertEquals(RustSupportScoreEngine.STOPPED, reason)
        assertEquals(listOf("library"), native.work)
    }

    @Test fun `a run stopped before its first use copies and loads nothing`() {
        val native = FakeNative()
        var prepared = 0
        val engine = engine(native, stopRequested = { true }, prepare = { prepared++; model })
        assertEquals(RustSupportScoreEngine.STOPPED, engine.unavailableReason)
        assertEquals(0, prepared)
        assertEquals(emptyList(), native.calls)
    }

    @Test fun `a close during the model copy loads nothing`() {
        val native = FakeNative()
        lateinit var engine: RustSupportScoreEngine
        engine = engine(native, prepare = { engine.close(); model })
        assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason)
        assertEquals(listOf("library"), native.work)
    }

    // ---- deadlines of the native calls (issue #673)

    /**
     * fga-ffi's engine lock around a [FakeNative]: every call but `isLoaded` takes it, waiting as Rust does, and
     * `isLoaded` answers busy while another call holds it. A call named in [hang] holds the lock and does not return
     * until [release] opens (or [HANG_MS] passed), as a native call that hangs; with [delayMs] it returns after that
     * time instead. [lock] is
     * the process's one engine lock, so the fakes of two runs share it. [attempts] records every call made, one still
     * waiting for the lock included.
     */
    private class RustLocked(
        val inner: FakeNative,
        val hang: Set<String> = emptySet(),
        val lock: ReentrantLock = ReentrantLock(),
        val delayMs: Long = 0,
    ) : ScoreNative {
        val release = CountDownLatch(1)
        val hung = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val attempts: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val callThreads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())

        private fun <T> rust(name: String, body: () -> T): T {
            attempts += name
            callThreads += Thread.currentThread()
            // Bounded, so that a call that must not be made fails the test instead of hanging it.
            if (!lock.tryLock(LOCK_WAIT_MS, TimeUnit.MILLISECONDS)) throw AssertionError("$name waited on the engine lock")
            try {
                if (name in hang) {
                    hung.countDown()
                    if (delayMs > 0) Thread.sleep(delayMs) else release.await(HANG_MS, TimeUnit.MILLISECONDS)
                }
                return body()
            } finally {
                lock.unlock()
                if (name in hang) returned.countDown()
            }
        }

        override fun loadLibrary(): String? = inner.loadLibrary().also { attempts += "library" }
        override fun load(modelPath: String) = rust("load") { inner.load(modelPath) }
        override fun readScore(pixels: ByteArray, width: Int, height: Int) = rust("read") { inner.readScore(pixels, width, height) }
        override fun readNpLevel(pixels: ByteArray, width: Int, height: Int) = rust("readNp") { inner.readNpLevel(pixels, width, height) }
        override fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int) =
            rust("readSkill") { inner.readSkillLevel(pixels, crop, width, height) }
        override fun readNpTurns(pixels: ByteArray, width: Int, height: Int) = rust("readTurns") { inner.readNpTurns(pixels, width, height) }
        override fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int) = rust("readBond") { inner.readBond(pixels, crop, width, height) }
        override fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int) =
            rust("readWeekly") { inner.readWeekly(pixels, crop, width, height) }
        override fun readGiftCount(pixels: ByteArray, width: Int, height: Int) = rust("readGift") { inner.readGiftCount(pixels, width, height) }
        override fun unload() = rust("unload") { inner.unload() }
        override fun loadKorean(modelPath: String) = rust("loadKorean") { inner.loadKorean(modelPath) }
        override fun unloadKorean() = rust("unloadKorean") { inner.unloadKorean() }

        override fun isLoaded(): Int {
            attempts += "isLoaded"
            if (!lock.tryLock()) return ScoreWire.CODE_BUSY
            try {
                return inner.isLoaded()
            } finally {
                lock.unlock()
            }
        }

        /** The calls without the `isLoaded` polls, whose number depends on timing. */
        val work: List<String> get() = attempts.filter { it != "isLoaded" }
    }

    /** The limit of a call that a test waits for to hang; a call that must answer gets [healthyLimit]. */
    private val shortLimit = 300.milliseconds

    /** Long enough for a healthy call on a slow CI machine, the worker's start included. */
    private val healthyLimit = 30.seconds

    private fun timed(
        native: ScoreNative,
        readLimit: Duration = healthyLimit,
        loadLimit: Duration = healthyLimit,
        slotWait: Duration = 5.seconds,
        abandoned: AbandonedCalls = AbandonedCalls(),
        stopRequested: () -> Boolean = { false },
        keepAlive: Duration = RustSupportScoreEngine.WORKER_KEEP_ALIVE,
        atDeadline: (java.util.concurrent.Future<*>) -> Unit = {},
    ) = RustSupportScoreEngine(
        native, { model }, isMainThread = { false }, slotWait = slotWait, stopRequested = stopRequested,
        prepareKoreanModel = { koreanModel }, readLimit = readLimit, loadLimit = loadLimit, abandonedCalls = abandoned,
        workerKeepAlive = keepAlive, atDeadline = atDeadline,
    )

    private enum class Outcome { Value, EngineError, Unavailable }

    private data class Answer(val outcome: Outcome, val detail: String?)

    private fun outcome(field: Any, engineError: Any, unavailable: Any) = when (field) {
        engineError -> Outcome.EngineError
        unavailable -> Outcome.Unavailable
        else -> Outcome.Value
    }

    /** Each read: the fake's name of its native call, the call's name in the reason, and the read itself. */
    private fun readKinds(): List<Triple<String, String, (RustSupportScoreEngine) -> Answer>> = listOf(
        Triple("read", "readScore") { e -> e.read(field).let { Answer(outcome(it.classScore, engineError, unavailable), it.detail) } },
        Triple("readNp", "readNpLevel") { e -> e.readNpLevel(suffix).let { Answer(outcome(it.field, npEngineError, npUnavailable), it.detail) } },
        Triple("readSkill", "readSkillLevel") { e ->
            e.readSkillLevel(skillPanel, SkillLevelCrop.SkillPanel).let { Answer(outcome(it.field, skillEngineError, skillUnavailable), it.detail) }
        },
        Triple("readTurns", "readNpTurns") { e -> e.readNpTurns(turnsCrop).let { Answer(outcome(it.field, turnsEngineError, turnsUnavailable), it.detail) } },
        Triple("readBond", "readBond") { e ->
            e.readBond(gainCrop, BondCrop.Gain).let { Answer(outcome(it.field, bondEngineError, bondUnavailable), it.detail) }
        },
        Triple("readWeekly", "readWeekly") { e ->
            e.readWeekly(apCrop, WeeklyCrop.PanelAp).let { Answer(outcome(it.field, weeklyEngineError, weeklyUnavailable), it.detail) }
        },
        Triple("readGift", "readGiftCount") { e -> e.readGiftCount(giftCrop).let { Answer(outcome(it.field, giftEngineError, giftUnavailable), it.detail) } },
    )

    @Test fun `a read past its deadline is an engine error with the timeout reason, and the engine makes no call again`() {
        for ((name, call, hungRead) in readKinds()) {
            val inner = FakeNative()
            val native = RustLocked(inner, hang = setOf(name))
            val abandoned = AbandonedCalls()
            val engine = timed(native, readLimit = shortLimit, abandoned = abandoned)
            try {
                assertNull(engine.unavailableReason, name)
                val why = RustSupportScoreEngine.timedOut(call, shortLimit)
                val started = System.nanoTime()
                assertEquals(Answer(Outcome.EngineError, why), hungRead(engine), name)
                assertTrue((System.nanoTime() - started).nanoseconds < 10.seconds, name)
                assertTrue(abandoned.any, name)
                assertEquals(why, engine.unavailableReason, name)
                // Every later read, the log reads (bond, NP change turns, gift box count) included, is unknown with it.
                for ((other, _, read) in readKinds()) assertEquals(Answer(Outcome.Unavailable, why), read(engine), "$name, then $other")
                assertEquals(why, engine.unavailableReason(WeeklyCrop.KrName), name)
                engine.endRoute()
                engine.close()
                assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason, name)
                // No read, no Korean load, no unload: neither after the engine error nor in the close.
                assertEquals(listOf("library", "load", name), native.work, name)
                assertTrue(native.callThreads.none { it === Thread.currentThread() }, "$name: ${native.callThreads}")
            } finally {
                native.release.countDown()
            }
        }
    }

    @Test fun `the weekly route's engine ends the run with the timeout reason at the read that hung`() {
        val native = RustLocked(FakeNative(), hang = setOf("readWeekly"))
        val route = RunEndingWeeklyEngine(timed(native, readLimit = shortLimit))
        try {
            assertNull(route.unavailableReason)
            val why = RustSupportScoreEngine.timedOut("readWeekly", shortLimit)
            assertEquals(why, assertFailsWith<EngineUnavailableException> { route.readWeekly(apCrop, WeeklyCrop.PanelAp) }.reason)
            assertEquals(why, assertFailsWith<EngineUnavailableException> { route.unavailableReason(WeeklyCrop.Name) }.reason)
            assertEquals(why, route.unavailableReason)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `a Korean read past its deadline leaves the Korean recogniser and the engine loaded, untouched`() {
        val inner = FakeNative()
        val native = RustLocked(inner, hang = setOf("readWeekly"))
        val engine = timed(native, readLimit = shortLimit)
        try {
            assertNull(engine.unavailableReason(WeeklyCrop.KrName))
            val why = RustSupportScoreEngine.timedOut("readWeekly", shortLimit)
            val read = engine.readWeekly(krNameCrop, WeeklyCrop.KrName)
            assertEquals(weeklyEngineError, read.field)
            assertEquals(why, read.detail)
            assertEquals(why, engine.unavailableReason(WeeklyCrop.KrSpot))
            assertEquals(why, engine.koreanFailure)
            engine.endRoute()
            engine.close()
            assertEquals(listOf("library", "load", "loadKorean", "readWeekly"), native.work)
            assertTrue(inner.koreanLoaded)
            assertTrue(inner.loaded)
        } finally {
            native.release.countDown()
        }
    }

    /** Runs [close] on a thread of its own and answers how long it took; a close that waits on a hang takes many seconds. */
    private fun timedClose(engine: RustSupportScoreEngine): Duration {
        val started = System.nanoTime()
        val closer = thread { engine.close() }
        closer.join(30_000)
        assertFalse(closer.isAlive, "close is still waiting")
        return (System.nanoTime() - started).nanoseconds
    }

    @Test fun `close returns at once while a call is stuck before its deadline, and the call still answers`() {
        val native = RustLocked(FakeNative(), hang = setOf("read"))
        val engine = timed(native)
        try {
            assertNull(engine.unavailableReason)
            var score: EngineScore? = null
            val script = thread { score = engine.read(field) }
            assertTrue(native.hung.await(10, TimeUnit.SECONDS))
            // Waiting for the hung call would take HANG_MS (15 s).
            assertTrue(timedClose(engine) < 3.seconds)
            native.release.countDown()
            script.join(10_000)
            assertFalse(script.isAlive)
            assertEquals(EngineField.Value(62), score!!.classScore)
            assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason)
            assertEquals(listOf("library", "load", "read", "unload"), native.work)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `after a deadline close returns at once and never unloads, while the call is still stuck`() {
        val native = RustLocked(FakeNative(), hang = setOf("read"))
        val limit = 2.seconds
        val engine = timed(native, readLimit = limit)
        try {
            assertNull(engine.unavailableReason)
            var score: EngineScore? = null
            val script = thread { score = engine.read(field) }
            assertTrue(native.hung.await(10, TimeUnit.SECONDS))
            // A close asked for during the hang is finished by the reader after the deadline, without an unload.
            timedClose(engine)
            script.join(10_000)
            assertFalse(script.isAlive)
            // An unload would wait on the stuck call's lock for LOCK_WAIT_MS (10 s).
            assertTrue(timedClose(engine) < 3.seconds)
            // A call that was running when the close was asked for still answers its own answer.
            assertEquals(engineError, score!!.classScore)
            assertEquals(RustSupportScoreEngine.timedOut("readScore", limit), score!!.detail)
            assertEquals(RustSupportScoreEngine.CLOSED, engine.unavailableReason)
            assertEquals(listOf("library", "load", "read"), native.work)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `a call that answers between the timed-out wait and the cancel is a normal answer`() {
        val abandoned = AbandonedCalls()
        val native = RustLocked(FakeNative(), hang = setOf("read"))
        var hooked = 0
        val engine = timed(native, readLimit = shortLimit, abandoned = abandoned, atDeadline = { call ->
            hooked++
            native.release.countDown()
            val until = System.nanoTime() + 10.seconds.inWholeNanoseconds
            while (!call.isDone && System.nanoTime() - until < 0) Thread.sleep(1)
        })
        try {
            assertEquals(EngineField.Value(62), engine.read(field).classScore)
            assertEquals(1, hooked)
            assertFalse(abandoned.any)
            assertNull(engine.unavailableReason)
            assertEquals(EngineNpField.Level(5), engine.readNpLevel(suffix).field)
            engine.close()
            assertEquals(listOf("library", "load", "read", "readNp", "unload"), native.work)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `the worker is a daemon named for its engine, ends when idle, and a later call starts a new one`() {
        val native = RustLocked(FakeNative())
        val engine = timed(native, keepAlive = 200.milliseconds)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        val first = native.callThreads.last()
        assertTrue(Regex("fga-engine-\\d+").matches(first.name), first.name)
        assertTrue(first.isDaemon)
        first.join(10_000)
        assertFalse(first.isAlive, "the idle worker did not end")
        assertEquals(EngineNpField.Level(5), engine.readNpLevel(suffix).field)
        val second = native.callThreads.last()
        assertTrue(second !== first)
        assertEquals(first.name, second.name)
        assertTrue(second.isDaemon)
        engine.close()
        assertEquals(listOf("library", "load", "read", "readNp", "unload"), native.work)
    }

    @Test fun `a deadline and a close end the worker thread although it would stay for a minute`() {
        for (end in listOf("deadline", "close")) {
            val native = RustLocked(FakeNative(), hang = if (end == "deadline") setOf("read") else emptySet())
            val engine = timed(native, readLimit = shortLimit)
            try {
                assertNull(engine.unavailableReason, end)
                val worker = native.callThreads.last()
                if (end == "deadline") {
                    assertEquals(engineError, engine.read(field).classScore, end)
                    native.release.countDown()
                } else {
                    engine.close()
                }
                worker.join(10_000)
                assertFalse(worker.isAlive, end)
            } finally {
                native.release.countDown()
            }
        }
    }

    @Test fun `a load past its deadline ends like a failed load, with the timeout reason`() {
        val inner = FakeNative()
        val native = RustLocked(inner, hang = setOf("load"))
        val engine = timed(native, loadLimit = shortLimit)
        try {
            val why = RustSupportScoreEngine.timedOut("load", shortLimit)
            assertEquals(why, engine.unavailableReason)
            assertFalse(engine.available)
            val score = engine.read(field)
            assertEquals(unavailable, score.classScore)
            assertEquals(why, score.detail)
            engine.close()
            assertEquals(listOf("library", "load"), native.work)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `a Korean load past its deadline ends the Korean kinds and the whole engine`() {
        val inner = FakeNative()
        val native = RustLocked(inner, hang = setOf("loadKorean"))
        // `load` and `loadKorean` share the limit, so it also has to let the engine's own load through.
        val limit = 2.seconds
        val engine = timed(native, loadLimit = limit)
        try {
            assertNull(engine.unavailableReason(WeeklyCrop.PanelAp))
            val why = RustSupportScoreEngine.timedOut("loadKorean", limit)
            assertEquals(why, engine.unavailableReason(WeeklyCrop.KrName))
            assertEquals(why, engine.koreanFailure)
            assertNull(engine.koreanLoadMillis)
            // Its call still holds Rust's engine lock, so nothing else is read either.
            assertEquals(why, engine.unavailableReason)
            assertEquals(weeklyUnavailable, engine.readWeekly(apCrop, WeeklyCrop.PanelAp).field)
            engine.endRoute()
            engine.close()
            assertEquals(listOf("library", "load", "loadKorean"), native.work)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `a slow call that answers within its deadline, after 2500 ms of 4 s, is a normal answer`() {
        val abandoned = AbandonedCalls()
        val native = RustLocked(FakeNative(), hang = setOf("read"), delayMs = 2_500)
        val engine = timed(native, readLimit = 4.seconds, abandoned = abandoned)
        assertEquals(EngineField.Value(62), engine.read(field).classScore)
        assertNull(engine.unavailableReason)
        assertEquals(EngineNpField.Level(5), engine.readNpLevel(suffix).field)
        engine.close()
        assertFalse(abandoned.any)
        assertEquals(listOf("library", "load", "read", "readNp", "unload"), native.work)
    }

    @Test fun `a stuck call's late return is dropped and leaves its model, and later runs end their wait asking for a restart`() {
        val lock = ReentrantLock()
        val slot = AtomicBoolean(false)
        val abandoned = AbandonedCalls()
        val a = RustLocked(FakeNative(slot = slot, name = "A"), hang = setOf("read"), lock = lock)
        val engineA = timed(a, readLimit = shortLimit, abandoned = abandoned)
        try {
            assertEquals(engineError, engineA.read(field).classScore)
            engineA.close()

            // While A's call is stuck, Rust answers busy: the next run's wait ends at its bound and loads nothing.
            for (stillStuck in listOf(true, false)) {
                if (!stillStuck) {
                    a.release.countDown()
                    assertTrue(a.returned.await(10, TimeUnit.SECONDS))
                    // The late answer is dropped and A's model stays loaded; A made no call after it.
                    assertTrue(slot.get())
                    assertEquals(listOf("library", "load", "read"), a.work)
                }
                val next = RustLocked(FakeNative(slot = slot, name = "next"), lock = lock)
                val started = System.nanoTime()
                assertEquals(RustSupportScoreEngine.SLOT_BUSY_AFTER_TIMEOUT, timed(next, slotWait = 300.milliseconds, abandoned = abandoned).unavailableReason)
                assertTrue((System.nanoTime() - started).nanoseconds < 10.seconds, "$stillStuck")
                assertEquals(listOf("library"), next.work, "$stillStuck")
            }

            // A process that abandoned no call keeps the plain reason for a slot that stays filled.
            val plain = RustLocked(FakeNative(slot = slot), lock = lock)
            assertEquals(RustSupportScoreEngine.SLOT_BUSY, timed(plain, slotWait = 300.milliseconds).unavailableReason)
        } finally {
            a.release.countDown()
        }
    }

    @Test fun `a stop during a healthy read still gets the read's answer`() {
        val stopped = AtomicBoolean(false)
        val abandoned = AbandonedCalls()
        val native = RustLocked(FakeNative(), hang = setOf("read"))
        val engine = timed(native, readLimit = 30.seconds, abandoned = abandoned, stopRequested = { stopped.get() })
        try {
            assertNull(engine.unavailableReason)
            var score: EngineScore? = null
            val script = thread { score = engine.read(field) }
            assertTrue(native.hung.await(10, TimeUnit.SECONDS))
            stopped.set(true)
            Thread.sleep(100)
            native.release.countDown()
            script.join(10_000)
            assertEquals(EngineField.Value(62), score!!.classScore)
            assertFalse(abandoned.any)
            // As before the deadlines, the stop ends the run at the script's next exit check, not in the engine.
            engine.close()
            assertEquals(listOf("library", "load", "read", "unload"), native.work)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `an interrupt during a healthy read keeps both the answer and the interrupt`() {
        val abandoned = AbandonedCalls()
        val native = RustLocked(FakeNative(), hang = setOf("read"))
        val engine = timed(native, readLimit = 30.seconds, abandoned = abandoned)
        try {
            assertNull(engine.unavailableReason)
            var score: EngineScore? = null
            var stillInterrupted = false
            val script = thread {
                score = engine.read(field)
                stillInterrupted = Thread.currentThread().isInterrupted
            }
            assertTrue(native.hung.await(10, TimeUnit.SECONDS))
            script.interrupt()
            Thread.sleep(100)
            native.release.countDown()
            script.join(10_000)
            assertEquals(EngineField.Value(62), score!!.classScore)
            assertTrue(stillInterrupted)
            assertFalse(abandoned.any)
            assertNull(engine.unavailableReason)
            engine.close()
            assertEquals(listOf("library", "load", "read", "unload"), native.work)
        } finally {
            native.release.countDown()
        }
    }

    @Test fun `the app's deadlines are 10 seconds per read and 30 per load, and an idle worker stays a minute`() {
        assertEquals(10.seconds, RustSupportScoreEngine.READ_LIMIT)
        assertEquals(30.seconds, RustSupportScoreEngine.LOAD_LIMIT)
        assertEquals(60.seconds, RustSupportScoreEngine.WORKER_KEEP_ALIVE)
    }

    companion object {
        /** How long a fake call waits for the engine lock before it fails the test. */
        const val LOCK_WAIT_MS = 10_000L

        /** How long a hung fake call stays stuck at most, so that a broken engine fails a test instead of hanging it. */
        const val HANG_MS = 15_000L

        const val PANIC = "panic: the model panicked mid-read"

        /** wire.rs `encode_error(text)`. */
        fun errorReply(text: String): IntArray =
            intArrayOf(ScoreWire.MAGIC, 1, -1, -1, 2, 0, 0, Float.NaN.toRawBits(), Float.NaN.toRawBits(), 0, 0, text.length) +
                text.codePoints().toArray()

        /** wire.rs `encode_error(NOT_LOADED)`. */
        val NOT_LOADED_REPLY: IntArray = errorReply("the support-score engine is not loaded")
        val SKILL_NOT_LOADED_REPLY: IntArray = SkillLevelWireTest.reply(-1, 0, "the support-score engine is not loaded", status = 1)
        val NP_NOT_LOADED_REPLY: IntArray = NpLevelWireTest.reply(-1, 0, "the support-score engine is not loaded", status = 1)
        val TURNS_NOT_LOADED_REPLY: IntArray = NpTurnsWireTest.reply(-1, 0, "the support-score engine is not loaded", status = 1)
        val BOND_NOT_LOADED_REPLY: IntArray = BondWireTest.reply(-1, -1, 0, "the support-score engine is not loaded", status = 1)
        val GIFT_NOT_LOADED_REPLY: IntArray = GiftCountWireTest.reply(-1, 0, "the support-score engine is not loaded", status = 1)
        val WEEKLY_NOT_LOADED_REPLY: IntArray = WeeklyWireTest.reply(-1, 0, "the support-score engine is not loaded", status = 1)
        val KOREAN_NOT_LOADED_REPLY: IntArray = WeeklyWireTest.reply(-1, 0, "the Korean recogniser is not loaded", status = 1)
    }
}
