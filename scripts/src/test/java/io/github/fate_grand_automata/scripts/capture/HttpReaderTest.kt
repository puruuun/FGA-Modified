package io.github.fate_grand_automata.scripts.capture

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.time.LocalDateTime
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpReaderTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o ->
        GZIPOutputStream(o).use { it.write(b) }
    }.toByteArray()

    @Test
    fun contentLengthResponse() {
        val msg = bytes("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello")
        val r = HttpReader(ByteArrayInputStream(msg))
        val out = ByteArrayOutputStream()
        val head = r.readHead()!!
        out.write(head.raw)
        val body = r.copyBody(head, out, isResponse = true, requestMethod = "GET")
        assertEquals(200, head.status)
        assertEquals(5L, body.rawBytes)
        assertEquals("hello", String(body.payload!!))
        assertFalse(body.untilClose)
        assertContentEquals(msg, out.toByteArray())
    }

    @Test
    fun chunkedWithTrailersIsForwardedVerbatimAndDechunked() {
        val msg = bytes(
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" +
                "4;ext=1\r\nWiki\r\n5\r\npedia\r\n0\r\nX-Trailer: a\r\nY-Trailer: b\r\n\r\n",
        )
        val r = HttpReader(ByteArrayInputStream(msg))
        val out = ByteArrayOutputStream()
        val head = r.readHead()!!
        out.write(head.raw)
        val body = r.copyBody(head, out, isResponse = true, requestMethod = "GET")
        assertEquals("Wikipedia", String(body.payload!!))
        assertContentEquals(msg, out.toByteArray())
        assertNull(r.readHead())
    }

    @Test
    fun gzipBodyIsDecodedOnlyForCapture() {
        val json = """{"a":1}"""
        val gz = gzip(json.toByteArray())
        val head = bytes("HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: ${gz.size}\r\n\r\n")
        val msg = head + gz
        val r = HttpReader(ByteArrayInputStream(msg))
        val out = ByteArrayOutputStream()
        val h = r.readHead()!!
        out.write(h.raw)
        val body = r.copyBody(h, out, isResponse = true)
        assertContentEquals(msg, out.toByteArray())
        assertEquals(json, String(BodyDecoder.decode(body.payload!!, h.header("content-encoding"))))
    }

    @Test
    fun keepAliveTwoExchangesAndUntilClose() {
        val req1 = bytes("POST /a/b?x=1 HTTP/1.1\r\nHost: h\r\nContent-Length: 3\r\n\r\nabc")
        val req2 = bytes("GET /c HTTP/1.1\r\nHost: h\r\n\r\n")
        val input = req1 + req2
        val r = HttpReader(ByteArrayInputStream(input))
        val out = ByteArrayOutputStream()

        val h1 = r.readHead()!!
        out.write(h1.raw)
        assertEquals("POST", h1.method)
        assertEquals("/a/b", CaptureNames.stripQuery(h1.target))
        assertEquals("abc", String(r.copyBody(h1, out, isResponse = false).payload!!))

        val h2 = r.readHead()!!
        out.write(h2.raw)
        assertEquals("GET", h2.method)
        assertEquals(0L, r.copyBody(h2, out, isResponse = false).rawBytes)

        assertNull(r.readHead())
        assertContentEquals(input, out.toByteArray())

        val resp = bytes("HTTP/1.1 200 OK\r\n\r\nstreamed")
        val r2 = HttpReader(ByteArrayInputStream(resp))
        val o2 = ByteArrayOutputStream()
        val rh = r2.readHead()!!
        o2.write(rh.raw)
        val b = r2.copyBody(rh, o2, isResponse = true)
        assertTrue(b.untilClose)
        assertContentEquals(resp, o2.toByteArray())
    }

    @Test
    fun noBodyForHeadAnd304() {
        val msg = bytes("HTTP/1.1 304 Not Modified\r\nContent-Length: 99\r\n\r\n")
        val r = HttpReader(ByteArrayInputStream(msg))
        val h = r.readHead()!!
        assertEquals(0L, r.copyBody(h, ByteArrayOutputStream(), isResponse = true).rawBytes)
    }

    @Test
    fun namesAndAccountSkip() {
        assertTrue(CaptureNames.isAccountPath("/NMAccount/login?a=1"))
        assertTrue(CaptureNames.isAccountPath("/NetmarbleService/x"))
        assertTrue(CaptureNames.isAccountPath("/NetmarbleUserDataService/x"))
        assertFalse(CaptureNames.isAccountPath("/battle/result"))
    }

    @Test
    fun outOfMemoryWhileWritingDropsCaptureAndForwardsWireBytesForFixedLength() {
        val oomOnWrite: (Int) -> ByteArray = { throw OutOfMemoryError() }
        val msg = bytes("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello")
        val r = HttpReader(ByteArrayInputStream(msg), bufferFactory = oomOnWrite)
        val out = ByteArrayOutputStream()
        val head = r.readHead()!!
        out.write(head.raw)
        val body = r.copyBody(head, out, isResponse = true, requestMethod = "GET")

        assertContentEquals(msg, out.toByteArray())
        assertNull(body.payload)
        assertEquals(DropReason.OutOfMemory, body.dropped)
    }

    @Test
    fun outOfMemoryWhileWritingDropsCaptureAndForwardsWireBytesForChunked() {
        val oomOnWrite: (Int) -> ByteArray = { throw OutOfMemoryError() }
        val chunkedMsg = bytes(
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" +
                "4\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n",
        )
        val r = HttpReader(ByteArrayInputStream(chunkedMsg), bufferFactory = oomOnWrite)
        val out = ByteArrayOutputStream()
        val head = r.readHead()!!
        out.write(head.raw)
        val body = r.copyBody(head, out, isResponse = true, requestMethod = "GET")

        assertContentEquals(chunkedMsg, out.toByteArray())
        assertNull(body.payload)
        assertEquals(DropReason.OutOfMemory, body.dropped)
    }

    @Test
    fun outOfMemoryWhileWritingDropsCaptureAndForwardsWireBytesForUntilClose() {
        val oomOnWrite: (Int) -> ByteArray = { throw OutOfMemoryError() }
        val untilCloseMsg = bytes("HTTP/1.1 200 OK\r\n\r\nstreamed data until disconnect")
        val r = HttpReader(ByteArrayInputStream(untilCloseMsg), bufferFactory = oomOnWrite)
        val out = ByteArrayOutputStream()
        val head = r.readHead()!!
        out.write(head.raw)
        val body = r.copyBody(head, out, isResponse = true)

        assertContentEquals(untilCloseMsg, out.toByteArray())
        assertTrue(body.untilClose)
        assertNull(body.payload)
        assertEquals(DropReason.OutOfMemory, body.dropped)
    }

    @Test
    fun outOfMemoryAssemblingUnknownLengthReportsDroppedAndPreservesForwarding() {
        val msg = bytes("HTTP/1.1 200 OK\r\n\r\n") + ByteArray(40001) { it.toByte() }
        val r = HttpReader(msg.inputStream()) { size ->
            if (size == 40001) throw OutOfMemoryError()
            ByteArray(size)
        }
        val out = ByteArrayOutputStream()
        val head = r.readHead()!!
        out.write(head.raw)
        val body = r.copyBody(head, out, isResponse = true)

        assertContentEquals(msg, out.toByteArray())
        assertNull(body.payload)
        assertEquals(DropReason.OutOfMemory, body.dropped)
    }

    @Test
    fun readerSurvivesOutOfMemoryAndNextMessageOnSameReaderSucceeds() {
        var failFirst = true
        val factory: (Int) -> ByteArray = { size ->
            if (failFirst) {
                failFirst = false
                throw OutOfMemoryError()
            }
            ByteArray(size)
        }
        val msg1 = bytes("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nfirst")
        val msg2 = bytes("HTTP/1.1 200 OK\r\nContent-Length: 6\r\n\r\nsecond")
        val r = HttpReader(ByteArrayInputStream(msg1 + msg2), bufferFactory = factory)

        val out1 = ByteArrayOutputStream()
        val head1 = r.readHead()!!
        out1.write(head1.raw)
        val body1 = r.copyBody(head1, out1, isResponse = true)
        assertContentEquals(msg1, out1.toByteArray())
        assertNull(body1.payload)
        assertEquals(DropReason.OutOfMemory, body1.dropped)

        val out2 = ByteArrayOutputStream()
        val head2 = r.readHead()!!
        out2.write(head2.raw)
        val body2 = r.copyBody(head2, out2, isResponse = true)
        assertContentEquals(msg2, out2.toByteArray())
        assertEquals("second", String(body2.payload!!))
        assertNull(body2.dropped)
    }

    @Test
    fun overflowAboveMaxCaptureReportsTooLarge() {
        val msg = bytes("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n0123456789")
        val r = HttpReader(ByteArrayInputStream(msg), maxCapture = 5)
        val out = ByteArrayOutputStream()
        val head = r.readHead()!!
        out.write(head.raw)
        val body = r.copyBody(head, out, isResponse = true)

        assertContentEquals(msg, out.toByteArray())
        assertNull(body.payload)
        assertEquals(DropReason.TooLarge, body.dropped)
    }

    @Test
    fun oversizedFixedBodyForwardsWithoutUsingCaptureMemory() {
        val data = ByteArray(40001) { it.toByte() }
        val wire = bytes("HTTP/1.1 200 OK\r\nContent-Length: 40001\r\n\r\n") + data +
            bytes("HTTP/1.1 204 No Content\r\n\r\n")
        val reader = HttpReader(wire.inputStream(), maxCapture = 40000) { throw OutOfMemoryError() }
        val out = ByteArrayOutputStream()
        val result = reader.copyBody(reader.readHead()!!, out, isResponse = true)
        assertContentEquals(data, out.toByteArray())
        assertEquals(40001L, result.rawBytes)
        assertNull(result.payload)
        assertEquals(DropReason.TooLarge, result.dropped)
        assertEquals(204, reader.readHead()!!.status)
    }

    @Test
    fun fixedBodyUsesBoundedAllocationAndSurvivesShortReads() {
        val data = ByteArray(40001) { (it * 13).toByte() }
        val wire = bytes("HTTP/1.1 200 OK\r\nContent-Length: 40001\r\n\r\n") + data
        val input = object : ByteArrayInputStream(wire) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 113))
            override fun available() = 0
        }
        val out = ByteArrayOutputStream()
        var allocated = 0
        val reader = HttpReader(input, maxCapture = data.size) { size ->
            assertTrue(size <= maxOf(64, out.size() * 2))
            allocated += size
            ByteArray(size)
        }
        val result = reader.copyBody(reader.readHead()!!, out, isResponse = true)
        assertContentEquals(data, result.payload)
        assertContentEquals(data, out.toByteArray())
        assertNull(result.dropped)
        assertTrue(allocated in data.size..2 * data.size)
    }

    @Test
    fun chunkedTrailersIgnoreLengthAndKeepNextResponse() {
        val head = bytes("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nContent-Length: 9999999999\r\n\r\n")
        val first = ByteArray(12001) { it.toByte() }
        val second = ByteArray(25314) { (255 - it).toByte() }
        val data = first + second
        val wire =
            bytes("2ee1;ext=1\r\n") + first + bytes("\r\n62e2\r\n") + second + bytes("\r\n0\r\nX-Test: 1\r\n\r\n")
        for (limit in listOf(data.size, data.size - 1)) {
            val reader = HttpReader((head + wire + bytes("HTTP/1.1 204 No Content\r\n\r\n")).inputStream(), limit)
            val out = ByteArrayOutputStream()
            val result = reader.copyBody(reader.readHead()!!, out, isResponse = true)
            assertTrue(result.hadTrailers)
            assertEquals(wire.size.toLong(), result.rawBytes)
            assertContentEquals(wire, out.toByteArray())
            if (limit == data.size) {
                assertContentEquals(data, result.payload)
                assertNull(result.dropped)
            } else {
                assertNull(result.payload)
                assertEquals(DropReason.TooLarge, result.dropped)
            }
            assertEquals(204, reader.readHead()!!.status)
        }
    }

    @Test
    fun disabledAndTruncatedBodiesDoNotReserveDeclaredLength() {
        val data = ByteArray(1000) { it.toByte() }
        for (capture in listOf(false, true)) {
            val input = bytes("HTTP/1.1 200 OK\r\nContent-Length: 33554432\r\n\r\n") + data
            val out = ByteArrayOutputStream()
            val reader = HttpReader(input.inputStream()) { size ->
                assertTrue(capture && size <= 2000)
                ByteArray(size)
            }
            assertFailsWith<EOFException> {
                reader.copyBody(reader.readHead()!!, out, isResponse = true, captureBody = capture)
            }
            assertContentEquals(data, out.toByteArray())
        }
    }

    @Test
    fun failureGrowingToFinalLengthStillForwardsRestAndNextBody() {
        val data = ByteArray(40001) { it.toByte() }
        val first = bytes("HTTP/1.1 200 OK\r\nContent-Length: 40001\r\n\r\n") + data
        val second = bytes("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok")
        val reader = HttpReader((first + second).inputStream()) { size ->
            if (size == 40001) throw OutOfMemoryError()
            ByteArray(size)
        }
        val out = ByteArrayOutputStream()
        val result = reader.copyBody(reader.readHead()!!, out, isResponse = true)
        assertNull(result.payload)
        assertEquals(DropReason.OutOfMemory, result.dropped)
        assertContentEquals(data, out.toByteArray())
        val next = reader.copyBody(reader.readHead()!!, out, isResponse = true)
        assertContentEquals(bytes("ok"), next.payload)
        assertNull(next.dropped)
    }

    @Test
    fun forwardingOnlySkipsCaptureLimitAndAllocation() {
        for (size in listOf(5000, 20000)) {
            val data = ByteArray(size) { it.toByte() }
            val header = bytes("HTTP/1.1 200 OK\r\nContent-Length: $size\r\n\r\n")
            val reader = HttpReader((header + data).inputStream(), maxCapture = 1) { error("unexpected allocation") }
            val out = ByteArrayOutputStream()
            val result = reader.copyBody(reader.readHead()!!, out, isResponse = true, captureBody = false)
            assertContentEquals(data, out.toByteArray())
            assertEquals(size.toLong(), result.rawBytes)
            assertNull(result.payload)
            assertNull(result.dropped)
        }
    }

    @Test
    fun shortFixedBodyForwardsEachFragmentWithoutWaitingForTheRest() {
        for (size in listOf(1, 8191, 8192, 8193)) {
            val data = ByteArray(size) { (it * 71).toByte() }
            val out = ByteArrayOutputStream()
            val input = object : ByteArrayInputStream(data) {
                override fun available() = 0
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    assertEquals(pos, out.size())
                    return super.read(b, off, minOf(len, 137))
                }
            }
            val reader = HttpReader(input)
            val head = HttpHead(bytes("HTTP/1.1 200 OK\r\nContent-Length: $size\r\n\r\n"))
            val result = reader.copyBody(head, out, isResponse = true)
            assertContentEquals(data, out.toByteArray())
            assertContentEquals(data, result.payload)
            assertEquals(size.toLong(), result.rawBytes)
            assertNull(result.dropped)
        }
    }

    @Test
    fun shortFixedBodyPropagatesEofWithPartialForwarding() {
        val data = bytes("first")
        val out = ByteArrayOutputStream()
        val reader = HttpReader(data.inputStream())
        val head = HttpHead(bytes("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n"))
        assertFailsWith<EOFException> { reader.copyBody(head, out, isResponse = true) }
        assertContentEquals(data, out.toByteArray())
    }
}
