package io.github.fate_grand_automata.scripts.capture

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class HttpHead(val raw: ByteArray) {
    private val lines: List<String> = String(raw, Charsets.ISO_8859_1).split("\r\n").filter { it.isNotEmpty() }

    val startLine: String = lines.firstOrNull().orEmpty()
    val headers: List<Pair<String, String>> = lines.drop(1).mapNotNull {
        val i = it.indexOf(':')
        if (i <= 0) null else it.substring(0, i).trim() to it.substring(i + 1).trim()
    }

    fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    val method: String get() = startLine.substringBefore(' ')

    val target: String get() = startLine.split(' ').getOrElse(1) { "" }

    val status: Int get() = startLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
}

enum class DropReason { TooLarge, OutOfMemory }

class BodyResult(
    val rawBytes: Long,
    val payload: ByteArray?,
    val untilClose: Boolean,
    val dropped: DropReason? = null,
    val hadTrailers: Boolean = false,
)

class HttpReader internal constructor(
    input: InputStream,
    private val maxCapture: Int = MAX_CAPTURE,
    private val bufferFactory: (Int) -> ByteArray,
) {
    constructor(input: InputStream, maxCapture: Int = MAX_CAPTURE) : this(input, maxCapture, ::ByteArray)

    private val input = BufferedInputStream(input, 16 * 1024)

    fun inputStream(): InputStream = input

    fun readHead(): HttpHead? {
        val buf = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (buf.size() == 0) return null
                throw EOFException("EOF inside HTTP head")
            }
            if (buf.size() == 0 && (b == '\r'.code || b == '\n'.code)) continue
            buf.write(b)
            matched = when {
                b == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                b == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) return HttpHead(buf.toByteArray())
            if (buf.size() > MAX_HEAD) throw IOException("HTTP head too large")
        }
    }

    fun copyBody(
        head: HttpHead,
        out: OutputStream,
        isResponse: Boolean,
        requestMethod: String? = null,
        captureBody: Boolean = true,
    ): BodyResult {
        if (isResponse) {
            val s = head.status
            if (requestMethod.equals("HEAD", true) || s in 100..199 || s == 204 || s == 304) {
                return BodyResult(0, ByteArray(0), false)
            }
        }
        val chunked = head.header("Transfer-Encoding")?.contains("chunked", ignoreCase = true) == true
        val length = if (chunked) null else head.header("Content-Length")?.toLongOrNull()
        if (captureBody && length != null && length in 0L..BUFFER_SIZE.toLong() && length <= maxCapture) {
            return copySmall(length.toInt(), out)
        }
        val sink = BodySink(captureBody, length)
        return when {
            chunked -> copyChunked(out, sink)

            length != null -> {
                copyExact(length, out, sink, ByteArray(BUFFER_SIZE))
                sink.finish(length, false)
            }

            isResponse -> copyUntilClose(out, sink)

            else -> BodyResult(0, ByteArray(0), false)
        }
    }

    private fun copySmall(length: Int, out: OutputStream): BodyResult {
        val body = try {
            bufferFactory(length)
        } catch (_: OutOfMemoryError) {
            copyExact(length.toLong(), out, BodySink(false, null), ByteArray(BUFFER_SIZE))
            return BodyResult(length.toLong(), null, false, DropReason.OutOfMemory)
        }
        var at = 0
        while (at < length) {
            val n = input.read(body, at, length - at)
            if (n < 0) throw EOFException("EOF inside body")
            out.write(body, at, n)
            at += n
        }
        return BodyResult(length.toLong(), body, false)
    }

    private inner class BodySink(private val capturing: Boolean, private val length: Long?) {
        private var dropped = if (capturing && length != null && length > maxCapture) DropReason.TooLarge else null
        private var blocks: ArrayList<ByteArray>? = null
        private var size = 0
        private var used = 0

        fun add(b: ByteArray, n: Int) {
            if (!capturing || dropped != null) return
            if (n > maxCapture - size) {
                dropped = DropReason.TooLarge
                blocks = null
                return
            }
            try {
                val parts = blocks ?: ArrayList<ByteArray>().also { blocks = it }
                var offset = 0
                while (offset < n) {
                    if (parts.isEmpty() || used == parts.last().size) {
                        grow(parts, n - offset)
                    }
                    val tail = parts.last()
                    val count = minOf(n - offset, tail.size - used)
                    b.copyInto(tail, used, offset, offset + count)
                    used += count
                    offset += count
                    size += count
                }
            } catch (_: OutOfMemoryError) {
                dropped = DropReason.OutOfMemory
                blocks = null
            }
        }

        private fun grow(parts: ArrayList<ByteArray>, incoming: Int) {
            if (length != null && (size + incoming) * 2L >= length) {
                val payload = assemble(length.toInt())
                parts.clear()
                parts.add(payload)
                used = size
            } else {
                val capacity = maxOf(incoming, size.coerceIn(64, 32 * 1024))
                parts.add(bufferFactory(minOf(capacity, maxCapture - size)))
                used = 0
            }
        }

        private fun assemble(capacity: Int): ByteArray {
            val parts = blocks
            if (parts != null && parts.size == 1 && parts[0].size == capacity) return parts[0]
            val result = bufferFactory(capacity)
            var offset = 0
            parts?.forEach { block ->
                val count = minOf(block.size, size - offset)
                block.copyInto(result, offset, 0, count)
                offset += count
            }
            return result
        }

        fun finish(rawBytes: Long, untilClose: Boolean): BodyResult {
            if (!capturing || dropped != null) return BodyResult(rawBytes, null, untilClose, dropped)
            val payload = try {
                assemble(size)
            } catch (_: OutOfMemoryError) {
                dropped = DropReason.OutOfMemory
                null
            } finally {
                blocks = null
            }
            return BodyResult(rawBytes, payload, untilClose, dropped)
        }
    }

    private fun copyExact(length: Long, out: OutputStream, sink: BodySink, buf: ByteArray) {
        require(length >= 0) { "Negative body length" }
        var left = length
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) throw EOFException("EOF inside body")
            out.write(buf, 0, n)
            sink.add(buf, n)
            left -= n
        }
    }

    private fun copyUntilClose(out: OutputStream, sink: BodySink): BodyResult {
        val buf = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            sink.add(buf, n)
            total += n
        }
        return sink.finish(total, true)
    }

    private fun copyChunked(out: OutputStream, sink: BodySink): BodyResult {
        val buf = ByteArray(BUFFER_SIZE)
        var raw = 0L
        var trailers = false
        while (true) {
            val line = readLineRaw()
            out.write(line)
            raw += line.size
            val size = String(line, Charsets.ISO_8859_1).trim().substringBefore(';').trim().toLong(16)
            require(size >= 0) { "Negative chunk size" }
            if (size == 0L) {
                while (true) {
                    val t = readLineRaw()
                    out.write(t)
                    raw += t.size
                    if (String(t, Charsets.ISO_8859_1).isBlank()) break
                    trailers = true
                }
                break
            }
            copyExact(size, out, sink, buf)
            raw += size
            val crlf = readLineRaw()
            out.write(crlf)
            raw += crlf.size
        }
        val result = sink.finish(raw, false)
        return if (trailers) {
            BodyResult(
                result.rawBytes,
                result.payload,
                result.untilClose,
                result.dropped,
                hadTrailers = true,
            )
        } else {
            result
        }
    }

    private fun readLineRaw(): ByteArray {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("EOF inside chunked body")
            buf.write(b)
            if (b == '\n'.code) return buf.toByteArray()
            if (buf.size() > MAX_HEAD) throw IOException("line too long")
        }
    }

    companion object {
        private const val BUFFER_SIZE = 8192
        private const val MAX_CAPTURE = 32 * 1024 * 1024
        const val MAX_HEAD = 64 * 1024
    }
}
