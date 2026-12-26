package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.ParsedResponseJson
import org.junit.jupiter.api.Assumptions.assumeFalse
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// #879, docs/design/0027-capture-rust.md
class RustCaptureParserTest {
    private val target = "https://${CaptureNames.GAME_HOST}/home/top?userId=1"
    private val body =
        """{"response":[{"nid":"home","resCode":"00"}],"cache":{"updated":{"userItem":[{"userId":"7","itemId":100,"num":3}]},"serverTime":1800000000}}"""
            .toByteArray()
    private val login =
        """{"response":[{"nid":"login","resCode":"00","success":{}}],"cache":{"replaced":{"userGame":[{"userId":7001,"name":"Synthetic"}]}}}"""
            .toByteArray()

    private fun golden(target: String, payload: ByteArray): ByteArray =
        ParsedResponseJson.encode(KotlinCaptureParser().parse(target, payload, null)).toByteArray(Charsets.UTF_8)

    private class Fake(
        private val load: String? = null,
        private val reply: (String, ByteArray, String?) -> ByteArray?,
    ) : CaptureNative {
        val loads = AtomicInteger()
        val calls = mutableListOf<Triple<String, Int, String?>>()
        override fun loadLibrary(): String? = load.also { loads.incrementAndGet() }
        override fun parse(path: String, payload: ByteArray, contentEncoding: String?): ByteArray? {
            synchronized(calls) { calls += Triple(path, payload.size, contentEncoding) }
            return reply(path, payload, contentEncoding)
        }
    }

    @Test fun jsonReplyGivesTheKotlinParserResult() {
        val fake = Fake { _, _, _ -> golden(target, body) }
        val parsed = RustCaptureParser(true, fake).parse(target, body, "deflate")
        assertNotNull(parsed)
        assertEquals(KotlinCaptureParser().parse(target, body, null), parsed)
        assertEquals(listOf<Triple<String, Int, String?>>(Triple("home/top", body.size, "deflate")), fake.calls)
    }

    @Test fun refusalCodesTwoToTenAreSilentNulls() {
        for (code in 2..10) {
            val fake = Fake { _, _, _ -> byteArrayOf(code.toByte()) }
            assertNull(RustCaptureParser(true, fake).parse(target, body, null), "code $code")
        }
    }

    @Test fun codeElevenIsOutOfMemory() {
        assertFailsWith<RustCaptureOutOfMemory> {
            RustCaptureParser(true, Fake { _, _, _ -> byteArrayOf(11) }).parse(target, body, null)
        }
    }

    @Test fun panicBadArgumentAndNullReplyAreFailures() {
        for (reply in listOf(byteArrayOf(100), byteArrayOf(101), null)) {
            assertFailsWith<RustCaptureFailure> {
                RustCaptureParser(true, Fake { _, _, _ -> reply }).parse(target, body, null)
            }
        }
    }

    @Test fun repliesNoEngineGivesAreFailuresToo() {
        val replies = listOf(
            byteArrayOf(0), byteArrayOf(1), byteArrayOf(12), byteArrayOf(99), byteArrayOf(102), byteArrayOf(-1),
            ByteArray(0), "null".toByteArray(), "[1]".toByteArray(), """{"schema":2""".toByteArray(),
            """{"schema":3,"view":{},"responseText":null,"sections":null,"replacesAccount":false}""".toByteArray(),
        )
        for (reply in replies) {
            assertFailsWith<RustCaptureFailure>(reply.toString(Charsets.ISO_8859_1)) {
                RustCaptureParser.fromReply(reply)
            }
        }
    }

    @Test fun oneNativeCallAtATime() {
        val inside = AtomicInteger()
        val most = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reply = golden(target, body)
        val fake = Fake { _, _, _ ->
            most.accumulateAndGet(inside.incrementAndGet(), ::maxOf)
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            inside.decrementAndGet()
            reply
        }
        val parser = RustCaptureParser(true, fake)
        val first = Thread { parser.parse(target, body, null) }.apply { start() }
        assertTrue(entered.await(10, TimeUnit.SECONDS))
        val second = Thread { parser.parse(target, body, null) }.apply { start() }
        second.join(300)
        assertTrue(second.isAlive)
        assertEquals(1, synchronized(fake.calls) { fake.calls.size })
        release.countDown()
        first.join(10_000)
        second.join(10_000)
        assertEquals(2, fake.calls.size)
        assertEquals(1, most.get())
    }

    @Test fun withoutTheEngineNothingLoadsOrParses() {
        val fake = Fake { _, _, _ -> error("must not parse") }
        val parser = RustCaptureParser(false, fake)
        assertEquals(CaptureEngineUnavailable.NotPackaged, parser.unavailable.value)
        assertNull(parser.parse(target, body, null))
        assertEquals(0, fake.loads.get())
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun aFailedLoadIsUnavailableWithItsMessageAndLoadsOnce() {
        val fake =
            Fake(load = "dlopen failed: library \"libfga_ffi.so\" not found") { _, _, _ -> error("must not parse") }
        val parser = RustCaptureParser(true, fake)
        assertNull(parser.unavailable.value)
        assertNull(parser.parse(target, body, null))
        assertNull(parser.parse(target, body, null))
        assertEquals(
            CaptureEngineUnavailable.LoadFailed("dlopen failed: library \"libfga_ffi.so\" not found"),
            parser.unavailable.value,
        )
        assertEquals(1, fake.loads.get())
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun aLoadedEngineLoadsOnceAndStaysAvailable() {
        val fake = Fake { _, _, _ -> byteArrayOf(7) }
        val parser = RustCaptureParser(true, fake)
        assertNull(parser.parse(target, body, null))
        assertNull(parser.parse(target, body, null))
        assertEquals(1, fake.loads.get())
        assertEquals(2, fake.calls.size)
        assertNull(parser.unavailable.value)
    }

    private class Throwing(private val onLoad: () -> String?, private val onParse: () -> ByteArray?) : CaptureNative {
        val loads = AtomicInteger()
        val calls = AtomicInteger()
        override fun loadLibrary(): String? {
            loads.incrementAndGet()
            return onLoad()
        }
        override fun parse(path: String, payload: ByteArray, contentEncoding: String?): ByteArray? {
            calls.incrementAndGet()
            return onParse()
        }
    }

    @Test fun anyLoadErrorIsUnavailableWithItsMessageAndLoadsOnce() {
        val native = Throwing({ throw SecurityException("load refused") }, { error("must not parse") })
        val parser = RustCaptureParser(true, native)
        val previous = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        CaptureTracker.core = KotlinCaptureCore()
        try {
            CaptureTracker.delete()
            CaptureTracker.parser = parser
            CaptureTracker.onGameResponse(target, body, null)
            CaptureTracker.onGameResponse(target, body, null)
            assertEquals(0, CaptureTracker.droppedCount.value)
        } finally {
            CaptureTracker.parser = previous
            CaptureTracker.core = previousCore
            CaptureTracker.delete()
        }
        assertNull(parser.parse(target, body, null))
        assertEquals(CaptureEngineUnavailable.LoadFailed("SecurityException: load refused"), parser.unavailable.value)
        assertEquals(1, native.loads.get())
        assertEquals(0, native.calls.get())
    }

    @Test fun aVirtualMachineErrorFromTheLoadIsNotCaught() {
        val native = Throwing({ throw OutOfMemoryError("synthetic") }, { error("must not parse") })
        val parser = RustCaptureParser(true, native)
        assertFailsWith<OutOfMemoryError> { parser.parse(target, body, null) }
        assertNull(parser.unavailable.value)
        assertEquals(0, native.calls.get())
    }

    @Test fun aMissingSymbolAtCallTimeIsUnavailableOnceAndStopsNativeCalls() {
        val message = "No implementation found for byte[] io.github.fate_grand_automata.capture.RustCapture.parse"
        val native = Throwing({ null }, { throw UnsatisfiedLinkError(message) })
        val parser = RustCaptureParser(true, native)
        val previous = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        CaptureTracker.core = KotlinCaptureCore()
        try {
            CaptureTracker.delete()
            CaptureTracker.parser = parser
            CaptureTracker.onGameResponse(target, body, null)
            CaptureTracker.onGameResponse(target, body, null)
            assertEquals(0, CaptureTracker.droppedCount.value)
            assertTrue(CaptureTracker.accounts.value.isEmpty())
        } finally {
            CaptureTracker.parser = previous
            CaptureTracker.core = previousCore
            CaptureTracker.delete()
        }
        assertNull(parser.parse(target, body, null))
        assertEquals(CaptureEngineUnavailable.LoadFailed(message), parser.unavailable.value)
        assertEquals(1, native.calls.get())
        assertEquals(1, native.loads.get())
    }

    @Test fun guardedCaptureRecordsCodeElevenAsOutOfMemory() {
        CaptureTracker.delete()
        guardedCapture("login/top", 10) { throw RustCaptureOutOfMemory() }
        guardedCapture("login/top", 10) { throw RustCaptureFailure("code 100") }
        assertEquals(1, CaptureTracker.droppedCount(CaptureDropReason.OutOfMemory))
        assertEquals(1, CaptureTracker.droppedCount(CaptureDropReason.HandlerFailure))
        CaptureTracker.delete()
    }

    @Test fun trackerMapsEachReplyToItsDropReason() {
        val previous = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        CaptureTracker.core = KotlinCaptureCore()
        try {
            CaptureTracker.delete()
            val loginTarget = "https://${CaptureNames.GAME_HOST}/login/top"
            for ((reply, reason) in listOf(
                byteArrayOf(5) to null,
                byteArrayOf(11) to CaptureDropReason.OutOfMemory,
                byteArrayOf(100) to CaptureDropReason.HandlerFailure,
                byteArrayOf(101) to CaptureDropReason.HandlerFailure,
            )) {
                CaptureTracker.delete()
                CaptureTracker.parser = RustCaptureParser(true, Fake { _, _, _ -> reply })
                CaptureTracker.onGameResponse(loginTarget, login, null)
                assertEquals(if (reason == null) 0 else 1, CaptureTracker.droppedCount.value, reply.contentToString())
                reason?.let { assertEquals(1, CaptureTracker.droppedCount(it)) }
                assertTrue(CaptureTracker.accounts.value.isEmpty())
            }
            CaptureTracker.delete()
            CaptureTracker.parser = RustCaptureParser(true, Fake { _, _, _ -> golden(loginTarget, login) })
            CaptureTracker.onGameResponse(loginTarget, login, null)
            assertEquals(listOf("7001"), CaptureTracker.accounts.value.map { it.id })
            assertEquals(0, CaptureTracker.droppedCount.value)
        } finally {
            CaptureTracker.parser = previous
            CaptureTracker.core = previousCore
            CaptureTracker.delete()
        }
    }

    @Test fun theDefaultParserWithoutTheEngineRecordsNothingAndSaysWhy() {
        assumeFalse(BuildConfig.NATIVE_READER, "this variant carries the engine")
        assertSame(CaptureTracker.rustParser, CaptureTracker.parser)
        val loginTarget = "https://${CaptureNames.GAME_HOST}/login/top"
        CaptureTracker.delete()
        CaptureTracker.onGameResponse(loginTarget, login, null)
        assertTrue(CaptureTracker.accounts.value.isEmpty())
        assertEquals(0, CaptureTracker.droppedCount.value)
        assertIs<CaptureEngineUnavailable.NotPackaged>(CaptureTracker.engineUnavailable.value)
        KotlinParserFixture.use { CaptureTracker.onGameResponse(loginTarget, login, null) }
        assertEquals(listOf("7001"), CaptureTracker.accounts.value.map { it.id })
        assertSame(CaptureTracker.rustParser, CaptureTracker.parser)
        CaptureTracker.delete()
    }
}
