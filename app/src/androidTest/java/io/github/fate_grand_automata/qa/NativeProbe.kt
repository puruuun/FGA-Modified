package io.github.fate_grand_automata.qa

// native/fga-ffi/, docs/design/0025-rust-engine-migration.md
object NativeProbe {
    var loadError: String? = null
        private set

    val loaded: Boolean by lazy {
        try {
            System.loadLibrary("fga_ffi")
            true
        } catch (error: UnsatisfiedLinkError) {
            loadError = error.message ?: error.toString()
            false
        }
    }

    fun skipReason(): String {
        if (loaded) return "libfga_ffi.so is loaded"
        val message = loadError ?: "no error recorded"
        return if (message.contains("couldn't find \"libfga_ffi.so\"")) {
            "libfga_ffi.so is not packaged; build with -Pfga.native=true ($message)"
        } else {
            "libfga_ffi.so is packaged but could not be loaded: $message"
        }
    }

    external fun ping(): String
    external fun panicProbe(): String
    external fun ringProbe(): String
    external fun rustlsProbe(): String
    external fun tractProbe(): String
    external fun cpuProbe(): String

    // #530
    external fun ocrLoad(modelPath: String?): String
    external fun ocrRead(pixels: ByteArray, width: Int, height: Int, allowed: String): String
    external fun ocrUnload(): String
    external fun memoryStatus(): String

    // #549
    external fun ocrLoadTract(modelPath: String?, minWidth: Int, threads: Int): String
    external fun ocrTractFeatures(): String

    // #555
    external fun supportScoreRead(pixels: ByteArray, width: Int, height: Int): String

    // #535
    external fun ocrLoadOrt(modelPath: String?, threads: Int): String
    external fun ocrReadOrt(pixels: ByteArray, width: Int, height: Int, allowed: String): String
    external fun ocrUnloadOrt(): String

    // #924
    external fun ocrStageLoad(modelPath: String?, minWidth: Int, threads: Int): String
    external fun ocrStageLoadKorean(modelPath: String?): String
    external fun ocrStageRead(pixels: ByteArray, width: Int, height: Int, body: Int, crop: Int, allowed: String): String
    external fun ocrStageUnload(): String
    external fun ocrCoreSurvey(): String
    external fun ocrCoreRun(
        modelPath: String?,
        pixels: ByteArray,
        widths: IntArray,
        heights: IntArray,
        threads: Int,
        workers: Int,
        pin: Int,
    ): String
    external fun ocrSharedRun(
        modelPath: String?,
        pixels: ByteArray,
        widths: IntArray,
        heights: IntArray,
        workers: Int,
        model: Int,
    ): String
    external fun ocrSharedKoreanLoad(modelPath: String?): String
}
