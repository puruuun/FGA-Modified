package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import io.github.lib_automata.Region
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.Locale

/**
 * Where the support score scan (issue #568, the beta and rust build types only) keeps its folders. One folder
 * per scan; the format is in docs/agents/rust-native.md, "Rust test APK".
 */
interface ScoreScanStorage {
    /** Bytes free where the scans are written. */
    fun freeBytes(): Long

    /** The names of the scan folders that exist now. */
    fun scanNames(): List<String>

    /** Deletes one scan folder and everything in it. */
    fun delete(name: String)

    /** Creates the folder [name] with its `crops/` and `native/` folders. */
    fun create(name: String): ScoreScanFolder
}

interface ScoreScanFolder : AutoCloseable {
    val name: String

    fun writeCrop(fileName: String, png: ByteArray)

    fun writeNativeCrop(fileName: String, png: ByteArray)

    /** Writes into `debug/`, created on first use: only a failed list check after a native capture writes there. */
    fun writeDebug(fileName: String, png: ByteArray)

    /**
     * Writes into `np/`, created on first use: the NP level part of the scan (a row's JSON and its suffix
     * crops). It never touches the score files, so those stay as they are without it.
     */
    fun writeNp(fileName: String, bytes: ByteArray)

    /** Writes `np-summary.json`, replacing an earlier one. */
    fun writeNpSummary(json: String)

    /** Appends one line to `scan.jsonl` and flushes it, so a killed scan keeps what it read. */
    fun appendLine(json: String)

    /** Writes `summary.json`, replacing an earlier one. */
    fun writeSummary(json: String)

    override fun close() = Unit
}

/** What the summary says about the device; the app fills it in. Nothing in it identifies an account. */
data class ScoreScanDevice(val appVersion: String, val deviceModel: String, val androidVersion: String)

/** The scan folders below [root]. Only names the scan itself gives are listed or deleted. */
class DirectoryScoreScanStorage(
    private val root: File,
    private val free: () -> Long = { root.usableSpaceOfExistingParent() },
) : ScoreScanStorage {
    override fun freeBytes() = free()

    override fun scanNames(): List<String> =
        root.listFiles()?.filter { it.isDirectory && ScoreScanLog.isScanName(it.name) }?.map { it.name } ?: emptyList()

    override fun delete(name: String) {
        require(ScoreScanLog.isScanName(name)) { "not a scan folder: $name" }
        File(root, name).deleteRecursively()
    }

    override fun create(name: String): ScoreScanFolder {
        require(ScoreScanLog.isScanName(name)) { "not a scan folder name: $name" }
        val dir = File(root, name)
        val crops = File(dir, ScoreScanLog.CROPS)
        check(crops.mkdirs() || crops.isDirectory) { "cannot create $crops" }
        val native = File(dir, ScoreScanNative.FOLDER)
        check(native.mkdirs() || native.isDirectory) { "cannot create $native" }
        return DirectoryScoreScanFolder(dir)
    }

    private class DirectoryScoreScanFolder(private val dir: File) : ScoreScanFolder {
        override val name: String = dir.name
        private val lines: BufferedWriter =
            BufferedWriter(OutputStreamWriter(FileOutputStream(File(dir, ScoreScanLog.LINES), true), Charsets.UTF_8))

        override fun writeCrop(fileName: String, png: ByteArray) =
            File(File(dir, ScoreScanLog.CROPS), fileName).writeBytes(png)

        override fun writeNativeCrop(fileName: String, png: ByteArray) =
            File(File(dir, ScoreScanNative.FOLDER), fileName).writeBytes(png)

        override fun writeNp(fileName: String, bytes: ByteArray) {
            val np = File(dir, ScoreScanLog.NP)
            check(np.mkdirs() || np.isDirectory) { "cannot create $np" }
            File(np, fileName).writeBytes(bytes)
        }

        override fun writeNpSummary(json: String) = writeAtomic(ScoreScanLog.NP_SUMMARY, json)

        override fun writeDebug(fileName: String, png: ByteArray) {
            val debug = File(dir, ScoreScanLog.DEBUG)
            check(debug.mkdirs() || debug.isDirectory) { "cannot create $debug" }
            File(debug, fileName).writeBytes(png)
        }

        override fun appendLine(json: String) {
            lines.write(json)
            lines.write("\n")
            lines.flush()
        }

        override fun writeSummary(json: String) = writeAtomic(ScoreScanLog.SUMMARY, json)

        // Written beside and renamed, so a scan killed while writing never leaves half a summary.
        private fun writeAtomic(fileName: String, json: String) {
            val part = File(dir, "$fileName.part")
            part.writeText(json + "\n", Charsets.UTF_8)
            val target = File(dir, fileName)
            if (!part.renameTo(target)) {
                target.delete()
                check(part.renameTo(target)) { "cannot write $target" }
            }
        }

        override fun close() = lines.close()
    }
}

/** usableSpace is 0 for a path that does not exist yet, so ask the nearest folder that does. */
private fun File.usableSpaceOfExistingParent(): Long {
    var dir: File? = absoluteFile
    while (dir != null && !dir.exists()) dir = dir.parentFile
    return dir?.usableSpace ?: 0L
}

/**
 * One row as both readers saw it. [rust] is null exactly when the scan did not give the field to the
 * engine, and [notAsked] then says why.
 */
data class ScoreScanRecord(
    val time: Long,
    val server: String,
    val screen: Int,
    val row: Int,
    val bounds: SupportBounds,
    val crop: String,
    val cropSha256: String,
    val kotlin: SupportScores,
    val kotlinCheckGrand: Boolean,
    val kotlinMicros: Long,
    val rust: EngineScore?,
    val notAsked: EngineFieldRefusal? = null,
) {
    init {
        require((rust == null) == (notAsked != null)) { "a row has an engine answer or a reason it has none" }
    }

    /** Null when the engine was not asked: there is nothing to compare. */
    val agree: Boolean? get() = rust?.let { ScoreScanLog.agree(kotlin, it) }
}

/**
 * Why a scan did not start or how it ended. A scan that started has a folder; one that did not, none.
 * The names follow what the screen checks can tell apart: `SupportScreen.isAnyDialogOpen` is "the
 * SupportExtra tab is not in its region", true on any other screen as well as under a dialog.
 */
enum class ScoreScanEndReason(val wireName: String) {
    /** The SupportExtra tab is not in its region: another screen, or a dialog over the list. */
    NotSupportListOrDialog("not_support_list_or_dialog"),

    /** At the start: the tab is there but the list shows neither a support nor its "not found" text. */
    ListNotLoaded("list_not_loaded"),

    /** No row to read: the list's "not found" text, or only a guest row, which has no confirm-setup button. */
    NoRows("no_rows"),

    /** During the scan: the tab is still there but no support is on screen any more. */
    RowsLost("rows_lost"),

    EngineUnavailable("engine_unavailable"),
    LowSpace("low_space"),
    UserStopped("user_stopped"),
    Bottom("bottom"),
    ScreenLimit("screen_limit"),

    /** The native capture could not put the 720p capture back as it was; the scan ends before any gesture. */
    NativeRestoreFailed("native_restore_failed"),
}

/** What the owner is shown at the end. [folder] is null when the scan never started. */
data class ScoreScanResult(
    val reason: ScoreScanEndReason,
    val folder: String?,
    val screens: Int,
    val rows: Int,
    val agree: Int,
    val differ: Int,
    /**
     * The engine's unavailableReason for an [ScoreScanEndReason.EngineUnavailable] end, what the capture
     * said for a [ScoreScanEndReason.NativeRestoreFailed] end, what the last look measured for a
     * [ScoreScanEndReason.NotSupportListOrDialog] or [ScoreScanEndReason.RowsLost] end after a native
     * capture attempt, else null; an exception is rethrown and never reaches a result.
     */
    val detail: String?,
    /** The NP level part of the scan; null when this scan did not read NP levels or never started. */
    val np: ScoreScanNpCounts? = null,
)

/** What the NP level part of a scan read, for the result shown to the owner and `np-summary.json`. */
data class ScoreScanNpCounts(
    val rows: Int = 0,
    val found: Int = 0,
    val notFound: Int = 0,
    val engineAnswered: Int = 0,
    val tesseractAnswered: Int = 0,
    val noAnswer: Int = 0,
    val agree: Int = 0,
    val disagree: Int = 0,
    val engineOnly: Int = 0,
    val tesseractOnly: Int = 0,
    val neither: Int = 0,
    /** Rows whose NP read threw; their score part is unaffected. */
    val errors: Int = 0,
    /** NP file writes that failed (a row's crops and JSON, or `np-summary.json`); the score files are unaffected. */
    val writeErrors: Int = 0,
    /** The last failed write's exception text, null when none failed. */
    val lastWriteError: String? = null,
)

class ScoreScanNpTally {
    private var counts = ScoreScanNpCounts()
    val elapsedMs = mutableListOf<Long>()

    fun counts() = counts

    fun add(read: NpLevelScanRead) {
        val c = counts
        elapsedMs += read.elapsedMs
        val agreement = read.agreement
        counts = c.copy(
            rows = c.rows + 1,
            found = c.found + if (read.found) 1 else 0,
            notFound = c.notFound + if (read.found) 0 else 1,
            engineAnswered = c.engineAnswered + if (read.answeredBy == "engine") 1 else 0,
            tesseractAnswered = c.tesseractAnswered + if (read.answeredBy == "kotlin") 1 else 0,
            noAnswer = c.noAnswer + if (read.answeredBy == "none") 1 else 0,
            agree = c.agree + if (agreement == NpAgreement.Agree) 1 else 0,
            disagree = c.disagree + if (agreement == NpAgreement.Disagree) 1 else 0,
            engineOnly = c.engineOnly + if (agreement == NpAgreement.EngineOnly) 1 else 0,
            tesseractOnly = c.tesseractOnly + if (agreement == NpAgreement.TesseractOnly) 1 else 0,
            neither = c.neither + if (agreement == NpAgreement.Neither) 1 else 0,
        )
    }

    fun error() {
        counts = counts.copy(rows = counts.rows + 1, errors = counts.errors + 1)
    }

    fun writeFailed(why: String) {
        counts = counts.copy(writeErrors = counts.writeErrors + 1, lastWriteError = why)
    }
}

/** One row's NP part: [read] is null exactly when the read threw, and [error] says what. */
data class ScoreScanNpRecord(
    val time: Long,
    val server: String,
    val screen: Int,
    val row: Int,
    val bounds: SupportBounds,
    val scoreCrop: String,
    val read: NpLevelScanRead?,
    val error: String? = null,
)

/** The counts of summary.json. Holds two lists of at most one time per row read, bounded by the screen limit. */
class ScoreScanTally {
    var rows = 0; private set
    var agree = 0; private set
    var differ = 0; private set
    var kotlinOnly = 0; private set
    var rustOnly = 0; private set
    var bothUnknown = 0; private set

    /** Rows the engine was not given (issue #657); they are in neither [agree] nor [differ]. */
    var notAsked = 0; private set
    var kotlinClass62 = 0; private set
    var rustClass62 = 0; private set
    var kotlinGrand16 = 0; private set
    var rustGrand16 = 0; private set
    val kotlinMicros = mutableListOf<Long>()
    val rustMicros = mutableListOf<Long>()

    fun add(record: ScoreScanRecord) {
        rows++
        if (record.kotlin.classScore == 62) kotlinClass62++
        if (record.kotlin.grandScore == 16) kotlinGrand16++
        kotlinMicros += record.kotlinMicros
        val rust = record.rust
        if (rust == null) {
            notAsked++
            return
        }
        if (record.agree == true) agree++ else differ++
        val kotlinRead = record.kotlin.classScore != null || record.kotlin.grandScore != null
        val rustRead = rust.classScore.valueOrNull != null || rust.grandScore.valueOrNull != null
        when {
            kotlinRead && !rustRead -> kotlinOnly++
            rustRead && !kotlinRead -> rustOnly++
            !kotlinRead && !rustRead -> bothUnknown++
        }
        if (rust.classScore.valueOrNull == 62) rustClass62++
        if (rust.grandScore.valueOrNull == 16) rustGrand16++
        rust.engineTime?.let { rustMicros += it.inWholeMicroseconds }
    }
}

data class ScoreScanSummary(
    val device: ScoreScanDevice,
    val server: String,
    val folder: String,
    val startTime: Long,
    val endTime: Long,
    /** A [ScoreScanEndReason.wireName], or [ScoreScanLog.ERROR]. */
    val reason: String,
    val detail: String?,
    val screens: Int,
    val tally: ScoreScanTally,
    val engineLoadMicros: Long?,
    val engineUnavailableReason: String?,
    val native: ScoreScanNativeTally,
)

object ScoreScanLog {
    /**
     * Every line from schema 2 on has a `kind`; schema 1 lines have none and are all rows. Schema 3
     * (issue #657) adds the row whose field the engine was not given: `rust.status` `not_asked`,
     * `agree` null, and the summary's `counts.notAsked`. A new version because a schema 2 reader
     * may take every row's `rust` part for an engine answer and count every row as agree or differ.
     */
    const val SCHEMA = 3
    const val NOT_ASKED = "not_asked"
    const val KIND_ROW = "row"
    const val KIND_NATIVE = "native"
    const val ROOT = "support-score-scan"
    const val LINES = "scan.jsonl"
    const val SUMMARY = "summary.json"
    const val CROPS = "crops"
    const val DEBUG = "debug"
    const val NP = "np"
    const val NP_SUMMARY = "np-summary.json"

    /** Schema of `np/` and `np-summary.json`, which are separate files from the ones [SCHEMA] describes. */
    const val NP_SCHEMA = 1
    const val KIND_NP = "np"

    /** The summary's reason for an exception the scan did not expect; it is rethrown, so the owner sees the app's error dialog. */
    const val ERROR = "error"

    /**
     * The 20 newest scans are kept. At the screen bound a scan holds at most about 53 MB on a 3040x1904
     * display at full screen (about 25 MB in split screen), so 20 stay below about 1.06 GB
     * (docs/agents/rust-native.md, "Support score scan", "Disk").
     */
    const val KEEP_SCANS = 20

    /**
     * Checked before every screen, and one screen writes well under 1 MB on 3040x1904 (four native crops
     * of at most about 158 KB, four 720p crops and lines: about 0.67 MB), so the scan never takes the
     * device more than one screen below this; 50 MB leaves room for the game, which also writes to
     * this storage.
     */
    const val MIN_FREE_BYTES = 50L * 1024 * 1024

    private val scanName = Regex("""\d{8}-\d{6}(-\d{1,3})?""")

    fun isScanName(name: String) = scanName.matches(name)

    fun cropName(screen: Int, row: Int) = String.format(Locale.ROOT, "s%03d-r%d.png", screen, row)

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { String.format(Locale.ROOT, "%02x", it) }

    /**
     * The scan folders to delete so that, with the one just created (not in [existing]), [KEEP_SCANS] remain.
     * The names are timestamps, so the oldest sort first.
     */
    fun toDelete(existing: List<String>): List<String> {
        val scans = existing.filter(::isScanName).sorted()
        return scans.take((scans.size - (KEEP_SCANS - 1)).coerceAtLeast(0))
    }

    /** [stamp] is `yyyyMMdd-HHmmss`; a second scan in the same second gets a suffix. */
    fun newName(stamp: String, existing: List<String>): String {
        if (stamp !in existing) return stamp
        return (2..999).map { "$stamp-$it" }.first { it !in existing }
    }

    fun EngineUnknownReason.wireName(): String = when (this) {
        EngineUnknownReason.Blank -> "blank"
        EngineUnknownReason.LowConfidence -> "low_confidence"
        EngineUnknownReason.Format -> "format"
        EngineUnknownReason.Range -> "range"
        EngineUnknownReason.Clipped -> "clipped"
        EngineUnknownReason.NotShown -> "not_shown"
        EngineUnknownReason.CropSize -> "crop_size"
        EngineUnknownReason.EngineError -> "engine_error"
        EngineUnknownReason.Unavailable -> "unavailable"
    }

    fun EngineFieldRefusal.wireName(): String = when (this) {
        EngineFieldRefusal.CropSize -> "crop_size"
        EngineFieldRefusal.BottomBand -> "bottom_band"
    }

    private fun EngineField.reason(): EngineUnknownReason? = (this as? EngineField.Unknown)?.reason

    /** "read" when the engine read the field, else why it could not: "engine_error" or "unavailable". */
    fun status(score: EngineScore): String {
        val reasons = listOfNotNull(score.classScore.reason(), score.grandScore.reason())
        return when {
            EngineUnknownReason.Unavailable in reasons -> "unavailable"
            EngineUnknownReason.EngineError in reasons -> "engine_error"
            else -> "read"
        }
    }

    fun SupportScoreDisplay.wireName() = name.lowercase()
    fun EngineDisplay.wireName() = name.lowercase()

    /** Class, Grand and display equal; an unknown equals only an unknown, whatever its reason. */
    fun agree(kotlin: SupportScores, rust: EngineScore) =
        kotlin.classScore == rust.classScore.valueOrNull &&
            kotlin.grandScore == rust.grandScore.valueOrNull &&
            kotlin.display.wireName() == rust.display.wireName()

    private fun Float?.json(): Float? = this?.takeIf { it.isFinite() }

    fun line(record: ScoreScanRecord): String = DiagnosticJson.write(linkedMapOf(
        "schema" to SCHEMA,
        "kind" to KIND_ROW,
        "time" to record.time,
        "server" to record.server,
        "screen" to record.screen,
        "row" to record.row,
        "bounds" to record.bounds.region.let { linkedMapOf("x" to it.x, "y" to it.y, "w" to it.width, "h" to it.height) },
        "crop" to "$CROPS/${record.crop}",
        "cropSha256" to record.cropSha256,
        "kotlin" to linkedMapOf(
            "classScore" to record.kotlin.classScore,
            "grandScore" to record.kotlin.grandScore,
            "display" to record.kotlin.display.wireName(),
            "checkGrand" to record.kotlinCheckGrand,
            "micros" to record.kotlinMicros,
        ),
        "rust" to record.rust.let { rust ->
            if (rust == null) return@let notAsked(record.notAsked)
            linkedMapOf(
                "status" to status(rust),
                "classScore" to rust.classScore.valueOrNull,
                "grandScore" to rust.grandScore.valueOrNull,
                "display" to rust.display.wireName(),
                "classReason" to rust.classScore.reason()?.wireName(),
                "grandReason" to rust.grandScore.reason()?.wireName(),
                "confidence" to rust.confidence.json(),
                "minCharConfidence" to rust.minCharConfidence.json(),
                "signCorrected" to rust.signCorrected,
                "text" to rust.text,
                "detail" to rust.detail,
                "micros" to rust.engineTime?.inWholeMicroseconds,
                "callMicros" to rust.duration.inWholeMicroseconds,
            )
        },
        "agree" to record.agree,
    ))

    /** The same keys as an engine answer, so a reader of the row finds every field it expects. */
    private fun notAsked(why: EngineFieldRefusal?) = linkedMapOf(
        "status" to NOT_ASKED,
        "classScore" to null,
        "grandScore" to null,
        "display" to EngineDisplay.Unknown.wireName(),
        "classReason" to why?.wireName(),
        "grandReason" to why?.wireName(),
        "confidence" to null,
        "minCharConfidence" to null,
        "signCorrected" to false,
        "text" to "",
        "detail" to null,
        "micros" to null,
        "callMicros" to null,
    )

    private fun Region.json() = linkedMapOf("x" to x, "y" to y, "w" to width, "h" to height)

    private fun Double.json(): Double? = takeIf { it.isFinite() }

    /**
     * The native result of one row, written after its screen's row lines (the reads are on disk before
     * the capture is tried); join it to its row by `screen` and `row`.
     */
    fun nativeLine(record: ScoreScanNativeRecord): String = DiagnosticJson.write(linkedMapOf(
        "schema" to SCHEMA,
        "kind" to KIND_NATIVE,
        "time" to record.time,
        "server" to record.server,
        "screen" to record.screen,
        "row" to record.row,
        "cropSha256" to record.cropSha256,
        "native" to record.native?.let { native ->
            linkedMapOf(
                "crop" to "${ScoreScanNative.FOLDER}/${native.crop}",
                "cropSha256" to native.cropSha256,
                "frame" to linkedMapOf("w" to native.frame.width, "h" to native.frame.height),
                "scale" to linkedMapOf("x" to native.scaleX.json(), "y" to native.scaleY.json()),
                "region" to native.region.json(),
                "field" to native.field.json(),
                "clamped" to native.clamped,
                "match" to native.match?.json(),
                "captureMicros" to native.captureMicros,
                "fieldOffset" to native.fieldOffset,
            )
        },
        "reason" to record.reason,
        "detail" to record.detail,
        "captureMicros" to record.captureMicros,
        "postNativeLooks" to record.postNativeLooks,
        "frameCheck" to record.frameCheck?.let { linkedMapOf("match" to it.match?.json(), "best" to it.best?.json(), "offset" to it.offset) },
        "nativeFrames" to record.nativeFrames,
    ))

    /** The lower median, so the value is always one that was measured. */
    private fun times(values: List<Long>) = values.sorted().let { sorted ->
        linkedMapOf(
            "count" to sorted.size,
            "median" to sorted.getOrNull((sorted.size - 1) / 2),
            "max" to sorted.lastOrNull(),
        )
    }

    /** [values] holds only finite numbers: [ScoreScanNativeTally.match] skips the others. */
    private fun matches(values: List<Double>) = values.sorted().let { sorted ->
        linkedMapOf(
            "count" to sorted.size,
            "median" to sorted.getOrNull((sorted.size - 1) / 2),
            "min" to sorted.firstOrNull(),
        )
    }

    private fun native(n: ScoreScanNativeTally) = linkedMapOf(
        "taken" to n.taken,
        "failed" to n.failed,
        "frame" to n.frame?.let { linkedMapOf("w" to it.width, "h" to it.height) },
        "scale" to n.scaleX?.let { x -> linkedMapOf("x" to x.json(), "y" to n.scaleY?.json()) },
        "captureMicros" to times(n.captureMicros),
        "match" to matches(n.matches),
        "lowMatchScreens" to n.lowMatchScreens,
        "nativeFrames" to linkedMapOf(
            "screens" to n.frameScreens,
            "moreThanOne" to n.frameScreensMoreThanOne,
            "validFirst" to n.validFirst,
            "validLater" to n.validLater,
            "noValidFrame" to n.noValidFrame,
            "noCheckableRow" to n.noCheckableRow,
            "refusedRows" to n.refusedRows,
        ),
        "postNativeLooks" to linkedMapOf(
            "screens" to n.lookScreens,
            "moreThanOne" to n.lookScreensMoreThanOne,
            "max" to n.maxLooks.takeIf { n.lookScreens > 0 },
        ),
    )

    fun npStem(screen: Int, row: Int) = String.format(Locale.ROOT, "s%03d-r%d", screen, row)

    /** The file name of a suffix crop of a row: `<stem>-fast.png` or `<stem>-recovery.png`. */
    fun npCropName(screen: Int, row: Int, path: String) = "${npStem(screen, row)}-$path.png"

    /**
     * One row's NP part, `np/<stem>.json`, beside its suffix crops. The row id is the score part's
     * (`screen`, `row`); `scoreCrop` is the score crop of the same row.
     */
    fun npRow(record: ScoreScanNpRecord): String {
        val read = record.read
        val last = read?.attempts?.lastOrNull()
        val attempts = read?.attempts.orEmpty().map { a ->
            LinkedHashMap(a.json).also {
                it["crop"] = a.crop?.let { _ -> "$NP/${npCropName(record.screen, record.row, a.path)}" }
                it["engineLevel"] = a.engineLevel
                it["tesseractLevel"] = a.tesseractLevel
            }
        }
        return DiagnosticJson.write(linkedMapOf(
            "schema" to NP_SCHEMA,
            "kind" to KIND_NP,
            "time" to record.time,
            "server" to record.server,
            "screen" to record.screen,
            "row" to record.row,
            "bounds" to record.bounds.region.let { linkedMapOf("x" to it.x, "y" to it.y, "w" to it.width, "h" to it.height) },
            "scoreCrop" to "$CROPS/${record.scoreCrop}",
            "error" to record.error,
            "found" to read?.found,
            "stopped" to read?.stopped,
            "attempts" to attempts,
            "level" to read?.level,
            "answeredBy" to (read?.answeredBy ?: "none"),
            "engineLevel" to last?.engineLevel,
            "tesseractLevel" to last?.tesseractLevel,
            "agreement" to read?.agreement?.wireName,
            "elapsedMs" to read?.elapsedMs,
        ))
    }

    fun npSummary(counts: ScoreScanNpCounts, tally: ScoreScanNpTally, folder: String, reason: String): String =
        DiagnosticJson.write(linkedMapOf(
            "schema" to NP_SCHEMA,
            "folder" to folder,
            "endReason" to reason,
            "rows" to counts.rows,
            "found" to counts.found,
            "notFound" to counts.notFound,
            "answeredBy" to linkedMapOf(
                "engine" to counts.engineAnswered,
                "kotlin" to counts.tesseractAnswered,
                "none" to counts.noAnswer,
            ),
            "agreement" to linkedMapOf(
                "agree" to counts.agree,
                "disagree" to counts.disagree,
                "engineOnly" to counts.engineOnly,
                "tesseractOnly" to counts.tesseractOnly,
                "neither" to counts.neither,
            ),
            "errors" to counts.errors,
            "writeErrors" to counts.writeErrors,
            "lastWriteError" to counts.lastWriteError,
            "elapsedMs" to times(tally.elapsedMs),
        ))

    fun summary(s: ScoreScanSummary): String = DiagnosticJson.write(linkedMapOf(
        "schema" to SCHEMA,
        "appVersion" to s.device.appVersion,
        "deviceModel" to s.device.deviceModel,
        "androidVersion" to s.device.androidVersion,
        "server" to s.server,
        "folder" to s.folder,
        "startTime" to s.startTime,
        "endTime" to s.endTime,
        "endReason" to s.reason,
        "detail" to s.detail,
        "screens" to s.screens,
        "rows" to s.tally.rows,
        "counts" to linkedMapOf(
            "agree" to s.tally.agree,
            "differ" to s.tally.differ,
            "kotlinOnly" to s.tally.kotlinOnly,
            "rustOnly" to s.tally.rustOnly,
            "bothUnknown" to s.tally.bothUnknown,
            "notAsked" to s.tally.notAsked,
            "kotlinClass62" to s.tally.kotlinClass62,
            "rustClass62" to s.tally.rustClass62,
            "kotlinGrand16" to s.tally.kotlinGrand16,
            "rustGrand16" to s.tally.rustGrand16,
        ),
        "engineLoadMicros" to s.engineLoadMicros,
        "kotlinMicros" to times(s.tally.kotlinMicros),
        "rustMicros" to times(s.tally.rustMicros),
        "engineUnavailableReason" to s.engineUnavailableReason,
        "native" to native(s.native),
    ))
}
