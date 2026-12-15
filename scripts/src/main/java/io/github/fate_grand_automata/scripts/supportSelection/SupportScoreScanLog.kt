package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import io.github.lib_automata.Region
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.Locale

interface ScoreScanStorage {
    fun freeBytes(): Long

    fun scanNames(): List<String>

    fun delete(name: String)

    fun create(name: String): ScoreScanFolder
}

interface ScoreScanFolder : AutoCloseable {
    val name: String

    fun writeCrop(fileName: String, png: ByteArray)

    fun writeNativeCrop(fileName: String, png: ByteArray)

    fun writeDebug(fileName: String, png: ByteArray)

    fun writeNp(fileName: String, bytes: ByteArray)

    fun writeNpSummary(json: String)

    fun appendLine(json: String)

    fun writeSummary(json: String)

    override fun close() = Unit
}

data class ScoreScanDevice(val appVersion: String, val deviceModel: String, val androidVersion: String)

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

private fun File.usableSpaceOfExistingParent(): Long {
    var dir: File? = absoluteFile
    while (dir != null && !dir.exists()) dir = dir.parentFile
    return dir?.usableSpace ?: 0L
}

data class ScoreScanRecord(
    val time: Long,
    val server: String,
    val screen: Int,
    val row: Int,
    val bounds: SupportBounds,
    val crop: String,
    val cropSha256: String,
    val rust: EngineScore?,
    val notAsked: EngineFieldRefusal? = null,
) {
    init {
        require((rust == null) == (notAsked != null)) { "a row has an engine answer or a reason it has none" }
    }
}

enum class ScoreScanEndReason(val wireName: String) {
    NotSupportListOrDialog("not_support_list_or_dialog"),

    ListNotLoaded("list_not_loaded"),

    NoRows("no_rows"),

    RowsLost("rows_lost"),

    EngineUnavailable("engine_unavailable"),
    LowSpace("low_space"),
    UserStopped("user_stopped"),
    Bottom("bottom"),
    ScreenLimit("screen_limit"),

    NativeRestoreFailed("native_restore_failed"),
}

data class ScoreScanResult(
    val reason: ScoreScanEndReason,
    val folder: String?,
    val screens: Int,
    val rows: Int,
    val read: Int,
    val unknown: Int,
    val detail: String?,
    val np: ScoreScanNpCounts? = null,
)

data class ScoreScanNpCounts(
    val rows: Int = 0,
    val found: Int = 0,
    val notFound: Int = 0,
    val engineAnswered: Int = 0,
    val noAnswer: Int = 0,
    val errors: Int = 0,
    val writeErrors: Int = 0,
    val lastWriteError: String? = null,
)

class ScoreScanNpTally {
    private var counts = ScoreScanNpCounts()
    val elapsedMs = mutableListOf<Long>()

    fun counts() = counts

    fun add(read: NpLevelScanRead) {
        val c = counts
        elapsedMs += read.elapsedMs
        counts = c.copy(
            rows = c.rows + 1,
            found = c.found + if (read.found) 1 else 0,
            notFound = c.notFound + if (read.found) 0 else 1,
            engineAnswered = c.engineAnswered + if (read.answeredBy == "engine") 1 else 0,
            noAnswer = c.noAnswer + if (read.answeredBy == "none") 1 else 0,
        )
    }

    fun error() {
        counts = counts.copy(rows = counts.rows + 1, errors = counts.errors + 1)
    }

    fun writeFailed(why: String) {
        counts = counts.copy(writeErrors = counts.writeErrors + 1, lastWriteError = why)
    }
}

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

class ScoreScanTally {
    var rows = 0
        private set
    var read = 0
        private set
    var unknown = 0
        private set

    var notAsked = 0
        private set
    var classRead = 0
        private set
    var grandRead = 0
        private set
    var rustClass62 = 0
        private set
    var rustGrand16 = 0
        private set
    val rustMicros = mutableListOf<Long>()

    fun add(record: ScoreScanRecord) {
        rows++
        val rust = record.rust
        if (rust == null) {
            notAsked++
            return
        }
        if (rust.classScore.valueOrNull != null) classRead++
        if (rust.grandScore.valueOrNull != null) grandRead++
        if (rust.classScore.valueOrNull != null || rust.grandScore.valueOrNull != null) read++ else unknown++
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
    val reason: String,
    val detail: String?,
    val screens: Int,
    val tally: ScoreScanTally,
    val engineLoadMicros: Long?,
    val engineUnavailableReason: String?,
    val native: ScoreScanNativeTally,
)

object ScoreScanLog {
    const val SCHEMA = 4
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

    const val NP_SCHEMA = 2
    const val KIND_NP = "np"

    const val ERROR = "error"

    const val KEEP_SCANS = 20 // docs/agents/rust-native.md

    const val MIN_FREE_BYTES = 50L * 1024 * 1024 // docs/agents/rust-native.md

    private val scanName = Regex("""\d{8}-\d{6}(-\d{1,3})?""")

    fun isScanName(name: String) = scanName.matches(name)

    fun cropName(screen: Int, row: Int) = String.format(Locale.ROOT, "s%03d-r%d.png", screen, row)

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { String.format(Locale.ROOT, "%02x", it) }

    fun toDelete(existing: List<String>): List<String> {
        val scans = existing.filter(::isScanName).sorted()
        return scans.take((scans.size - (KEEP_SCANS - 1)).coerceAtLeast(0))
    }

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

    private fun Float?.json(): Float? = this?.takeIf { it.isFinite() }

    fun line(record: ScoreScanRecord): String = DiagnosticJson.write(
        linkedMapOf(
            "schema" to SCHEMA,
            "kind" to KIND_ROW,
            "time" to record.time,
            "server" to record.server,
            "screen" to record.screen,
            "row" to record.row,
            "bounds" to record.bounds.region.let {
                linkedMapOf("x" to it.x, "y" to it.y, "w" to it.width, "h" to it.height)
            },
            "crop" to "$CROPS/${record.crop}",
            "cropSha256" to record.cropSha256,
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
                    "slashCorrected" to rust.slashCorrected,
                    "text" to rust.text,
                    "detail" to rust.detail,
                    "micros" to rust.engineTime?.inWholeMicroseconds,
                    "callMicros" to rust.duration.inWholeMicroseconds,
                )
            },
        ),
    )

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
        "slashCorrected" to false,
        "text" to "",
        "detail" to null,
        "micros" to null,
        "callMicros" to null,
    )

    private fun Region.json() = linkedMapOf("x" to x, "y" to y, "w" to width, "h" to height)

    private fun Double.json(): Double? = takeIf { it.isFinite() }

    fun nativeLine(record: ScoreScanNativeRecord): String = DiagnosticJson.write(
        linkedMapOf(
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
            "frameCheck" to record.frameCheck?.let {
                linkedMapOf("match" to it.match?.json(), "best" to it.best?.json(), "offset" to it.offset)
            },
            "nativeFrames" to record.nativeFrames,
        ),
    )

    private fun times(values: List<Long>) = values.sorted().let { sorted ->
        linkedMapOf(
            "count" to sorted.size,
            "median" to sorted.getOrNull((sorted.size - 1) / 2),
            "max" to sorted.lastOrNull(),
        )
    }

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

    fun npCropName(screen: Int, row: Int, path: String) = "${npStem(screen, row)}-$path.png"

    fun npRow(record: ScoreScanNpRecord): String {
        val read = record.read
        val last = read?.attempts?.lastOrNull()
        val attempts = read?.attempts.orEmpty().map { a ->
            LinkedHashMap(a.json).also {
                it["crop"] = a.crop?.let { _ -> "$NP/${npCropName(record.screen, record.row, a.path)}" }
                it["engineLevel"] = a.engineLevel
            }
        }
        return DiagnosticJson.write(
            linkedMapOf(
                "schema" to NP_SCHEMA,
                "kind" to KIND_NP,
                "time" to record.time,
                "server" to record.server,
                "screen" to record.screen,
                "row" to record.row,
                "bounds" to record.bounds.region.let {
                    linkedMapOf("x" to it.x, "y" to it.y, "w" to it.width, "h" to it.height)
                },
                "scoreCrop" to "$CROPS/${record.scoreCrop}",
                "error" to record.error,
                "found" to read?.found,
                "stopped" to read?.stopped,
                "attempts" to attempts,
                "level" to read?.level,
                "answeredBy" to (read?.answeredBy ?: "none"),
                "engineLevel" to last?.engineLevel,
                "elapsedMs" to read?.elapsedMs,
            ),
        )
    }

    fun npSummary(counts: ScoreScanNpCounts, tally: ScoreScanNpTally, folder: String, reason: String): String =
        DiagnosticJson.write(
            linkedMapOf(
                "schema" to NP_SCHEMA,
                "folder" to folder,
                "endReason" to reason,
                "rows" to counts.rows,
                "found" to counts.found,
                "notFound" to counts.notFound,
                "answeredBy" to linkedMapOf(
                    "engine" to counts.engineAnswered,
                    "none" to counts.noAnswer,
                ),
                "errors" to counts.errors,
                "writeErrors" to counts.writeErrors,
                "lastWriteError" to counts.lastWriteError,
                "elapsedMs" to times(tally.elapsedMs),
            ),
        )

    fun summary(s: ScoreScanSummary): String = DiagnosticJson.write(
        linkedMapOf(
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
                "read" to s.tally.read,
                "unknown" to s.tally.unknown,
                "notAsked" to s.tally.notAsked,
                "classRead" to s.tally.classRead,
                "grandRead" to s.tally.grandRead,
                "rustClass62" to s.tally.rustClass62,
                "rustGrand16" to s.tally.rustGrand16,
            ),
            "engineLoadMicros" to s.engineLoadMicros,
            "rustMicros" to times(s.tally.rustMicros),
            "engineUnavailableReason" to s.engineUnavailableReason,
            "native" to native(s.native),
        ),
    )
}
