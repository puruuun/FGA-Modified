package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.ParsedResponse
import io.github.fate_grand_automata.scripts.capture.ParsedResponseJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// #879, docs/design/0027-capture-rust.md
object RustCapture {
    external fun parse(path: String?, payload: ByteArray?, contentEncoding: String?): ByteArray?
}

interface CaptureNative {
    fun loadLibrary(): String?
    fun parse(path: String, payload: ByteArray, contentEncoding: String?): ByteArray?
}

object RustCaptureNative : CaptureNative {
    override fun loadLibrary(): String? = try {
        System.loadLibrary("fga_ffi")
        null
    } catch (error: UnsatisfiedLinkError) {
        error.message ?: error.toString()
    }

    override fun parse(path: String, payload: ByteArray, contentEncoding: String?): ByteArray? =
        RustCapture.parse(path, payload, contentEncoding)
}

sealed interface CaptureEngineUnavailable {
    data object NotPackaged : CaptureEngineUnavailable
    data class LoadFailed(val message: String) : CaptureEngineUnavailable
    data class Stopped(val call: String?) : CaptureEngineUnavailable
}

class RustCaptureOutOfMemory : RuntimeException("the capture engine ran out of memory (code 11)")

class RustCaptureFailure(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class RustCaptureParser(private val nativeReader: Boolean, private val native: CaptureNative) : ICaptureParser {
    private val loadLock = Any()
    private val callLock = Any()

    @Volatile private var checked = !nativeReader
    private val _unavailable = MutableStateFlow<CaptureEngineUnavailable?>(
        if (nativeReader) null else CaptureEngineUnavailable.NotPackaged,
    )
    val unavailable: StateFlow<CaptureEngineUnavailable?> = _unavailable.asStateFlow()

    fun available(): Boolean {
        if (!checked) {
            synchronized(loadLock) {
                if (!checked) {
                    val failure = try {
                        native.loadLibrary()
                    } catch (error: Throwable) {
                        rethrowIfFatal(error)
                        "${error.javaClass.simpleName}: ${error.message}"
                    }
                    failure?.let { _unavailable.value = CaptureEngineUnavailable.LoadFailed(it) }
                    checked = true
                }
            }
        }
        return _unavailable.value == null
    }

    override fun parse(target: String, payload: ByteArray, contentEncoding: String?): ParsedResponse? {
        if (!available()) return null
        val path = CaptureNames.path(target)
        val reply = synchronized(callLock) {
            if (_unavailable.value != null) return null
            try {
                native.parse(path, payload, contentEncoding)
            } catch (error: UnsatisfiedLinkError) {
                _unavailable.value = CaptureEngineUnavailable.LoadFailed(error.message ?: error.toString())
                return null
            }
        }
        return fromReply(reply)
    }

    companion object {
        const val CODE_OUT_OF_MEMORY = 11
        const val CODE_PANIC = 100
        const val CODE_BAD_ARGUMENT = 101
        val REFUSED = 2..10

        @Suppress("DEPRECATION")
        private fun rethrowIfFatal(error: Throwable) {
            if (error is VirtualMachineError || error is ThreadDeath) throw error
        }

        fun fromReply(reply: ByteArray?): ParsedResponse? {
            reply ?: throw RustCaptureFailure("the capture engine gave no reply")
            if (reply.size == 1) {
                val code = reply[0].toInt() and 0xFF
                return when (code) {
                    in REFUSED -> null
                    CODE_OUT_OF_MEMORY -> throw RustCaptureOutOfMemory()
                    else -> throw RustCaptureFailure("the capture engine failed with code $code")
                }
            }
            if (reply.isEmpty() || reply[0] != '{'.code.toByte()) {
                throw RustCaptureFailure("the capture engine gave a reply of ${reply.size} bytes that is not JSON")
            }
            val parsed = try {
                ParsedResponseJson.decode(reply)
            } catch (error: Exception) {
                throw RustCaptureFailure("the capture engine's JSON did not decode", error)
            }
            return parsed ?: throw RustCaptureFailure("the capture engine's JSON was null")
        }
    }
}
