package io.github.fate_grand_automata.capture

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
