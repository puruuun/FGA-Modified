package io.github.fate_grand_automata.sensing

/**
 * The calls of the Rust support-score engine (native/fga-ffi/src/score_engine), the NP level, skill level, NP
 * change turns, bond, weekly route and gift box count reads and the Korean recogniser's load and unload included, as
 * [RustSupportScoreEngine] uses them; a unit test replaces them with a fake.
 */
interface ScoreNative {
    /** Null when the library is loaded, otherwise the loader's message. */
    fun loadLibrary(): String?

    /** `OK: <load ms>` or `ERR: <message>`; a second load without unload is `ERR`. */
    fun load(modelPath: String): String

    /** The reply layout of fga-ffi's `score_engine::wire`, parsed by [ScoreWire]; null on a JNI failure. */
    fun readScore(pixels: ByteArray, width: Int, height: Int): IntArray?

    /** The reply layout of fga-ffi's `score_engine::np_wire`, parsed by [NpLevelWire]; null on a JNI failure. */
    fun readNpLevel(pixels: ByteArray, width: Int, height: Int): IntArray?

    /** The reply layout of fga-ffi's `score_engine::skill_wire`, parsed by [SkillLevelWire]; [crop] is a `SkillLevelCrop.code`; null on a JNI failure. */
    fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray?

    /** The reply layout of fga-ffi's `score_engine::turns_wire`, parsed by [NpTurnsWire]; null on a JNI failure. */
    fun readNpTurns(pixels: ByteArray, width: Int, height: Int): IntArray?

    /** The reply layout of fga-ffi's `score_engine::bond_wire`, parsed by [BondWire]; [crop] is a `BondCrop.code`; null on a JNI failure. */
    fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray?

    /** The reply layout of fga-ffi's `score_engine::weekly_wire`, parsed by [WeeklyWire]; [crop] is a `WeeklyCrop.code`; null on a JNI failure. */
    fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int): IntArray?

    /** The reply layout of fga-ffi's `score_engine::gift_wire`, parsed by [GiftCountWire]; null on a JNI failure. */
    fun readGiftCount(pixels: ByteArray, width: Int, height: Int): IntArray?

    /** 1 dropped, 0 nothing was loaded, negative an error ([ScoreWire.CODE_ERROR], [ScoreWire.CODE_PENDING_EXCEPTION]). */
    fun unload(): Int

    /**
     * Loads the Korean recogniser into the loaded engine for the KR weekly crops (issue #795): `OK: <load ms>` or
     * `ERR: <message>`; refused while the engine is not loaded or a Korean recogniser is.
     */
    fun loadKorean(modelPath: String): String

    /** Drops the Korean recogniser and keeps the engine: 1 dropped, 0 none was loaded, negative an error. */
    fun unloadKorean(): Int

    /** 1 loaded, 0 not, 2 busy (another call holds the engine lock; answered without waiting), negative an error. */
    fun isLoaded(): Int
}

/**
 * JNI binding to libfga_ffi.so for product code (issue #568). Rust keeps this engine in its own
 * slot, apart from the device probes (`qa.NativeProbe`): neither can load over, read from or
 * unload the other's model. Only [RustSupportScoreEngine] calls it, and only in a variant that carries
 * the engine (BuildConfig.NATIVE_READER).
 *
 * The parameters are nullable so that a null reaching Rust is answered there instead of failing here.
 */
object RustSensing {
    external fun load(modelPath: String?): String
    external fun readScore(pixels: ByteArray?, width: Int, height: Int): IntArray?
    external fun readNpLevel(pixels: ByteArray?, width: Int, height: Int): IntArray?
    external fun readSkillLevel(pixels: ByteArray?, crop: Int, width: Int, height: Int): IntArray?
    external fun readNpTurns(pixels: ByteArray?, width: Int, height: Int): IntArray?
    external fun readBond(pixels: ByteArray?, crop: Int, width: Int, height: Int): IntArray?
    external fun readWeekly(pixels: ByteArray?, crop: Int, width: Int, height: Int): IntArray?
    external fun readGiftCount(pixels: ByteArray?, width: Int, height: Int): IntArray?
    external fun unload(): Int
    external fun isLoaded(): Int
    external fun loadKorean(modelPath: String?): String
    external fun unloadKorean(): Int
}

/** [ScoreNative] on the real library. */
object RustScoreNative : ScoreNative {
    override fun loadLibrary(): String? = try {
        System.loadLibrary("fga_ffi")
        null
    } catch (error: UnsatisfiedLinkError) {
        error.message ?: error.toString()
    }

    override fun load(modelPath: String) = RustSensing.load(modelPath)
    override fun readScore(pixels: ByteArray, width: Int, height: Int) = RustSensing.readScore(pixels, width, height)
    override fun readNpLevel(pixels: ByteArray, width: Int, height: Int) =
        RustSensing.readNpLevel(pixels, width, height)
    override fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int) =
        RustSensing.readSkillLevel(pixels, crop, width, height)
    override fun readNpTurns(pixels: ByteArray, width: Int, height: Int) =
        RustSensing.readNpTurns(pixels, width, height)
    override fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int) =
        RustSensing.readBond(pixels, crop, width, height)
    override fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int) =
        RustSensing.readWeekly(pixels, crop, width, height)
    override fun readGiftCount(pixels: ByteArray, width: Int, height: Int) =
        RustSensing.readGiftCount(pixels, width, height)
    override fun unload() = RustSensing.unload()
    override fun isLoaded() = RustSensing.isLoaded()
    override fun loadKorean(modelPath: String) = RustSensing.loadKorean(modelPath)
    override fun unloadKorean() = RustSensing.unloadKorean()
}
