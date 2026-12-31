package io.github.fate_grand_automata.capture.archive

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@Serializable
internal data class GrowthReceipt(val report: GrowthReport, val months: Map<String, String>)

internal data class GrowthLayer(val dir: ArchiveFolder, val receipt: GrowthReceipt? = null)

internal object GrowthTransfer {
    private val marker = Regex("received-([0-9a-f]{64})-([0-9]{8})-([0-9a-f]{64})[.]gz")
    private val code = Regex("[0-9a-f]{32}")

    fun export(root: ArchiveFolder, owner: ArchiveOwner, name: String, output: OutputStream, active: () -> Unit = {}) =
        GrowthFile.export(root, owner, name, output, active)

    fun inspect(file: File, active: () -> Unit = {}) = GrowthFile.read(file, active)

    fun imported(root: ArchiveFolder, active: () -> Unit = {}): List<GrowthReport> = buildList {
        for (region in listOf("KR", "JP")) {
            val server = root.folder(region, false) ?: continue
            for (id in server.names().filter(code::matches)) {
                active()
                val report = readGrowthPart({}) {
                    val account = checkNotNull(server.folder(id, false))
                    received(account, region, id, {}).mapNotNull { it.receipt?.report }.maxByOrNull { it.last }
                }
                if (report != null) add(report)
            }
        }
    }

    fun received(folder: ArchiveFolder, owner: ArchiveOwner, damaged: (() -> Unit)? = null) =
        received(folder, owner.server, owner.code, damaged)

    private fun received(folder: ArchiveFolder, region: String, id: String, damaged: (() -> Unit)?) =
        folder.names().mapNotNull(marker::matchEntire).groupBy { it.groupValues[1] }.values.mapNotNull { versions ->
            val match = versions.maxBy { it.groupValues[2] }
            readGrowthPart(damaged) {
                val raw = checkNotNull(folder.read(match.value)).use { it.shortFile() }
                check(hash(raw) == match.groupValues[3])
                val contents = GZIPInputStream(raw.inputStream()).use { it.shortFile() }
                val receipt = Json.decodeFromString(
                    GrowthReceipt.serializer(),
                    contents.decodeToString(throwOnInvalidSequence = true),
                )
                val report = receipt.report
                require(
                    report.owner.server == region && report.owner.code == id && report.digest == match.groupValues[1],
                )
                val layer = checkNotNull(folder.folder(match.value.substringBeforeLast('-'), false))
                GrowthLayer(layer, receipt)
            }
        }

    fun fingerprint(dir: ArchiveFolder) = hash(
        dir.names().filter { it.endsWith(".gz") }.sorted().joinToString("\n").toByteArray(),
    )

    private fun InputStream.shortFile(): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            require(n > 0 && out.size() + n <= 256 * 1024)
            out.write(buf, 0, n)
        }
    }

    private fun hash(value: ByteArray) = MessageDigest.getInstance("SHA-256").digest(value).joinToString("") {
        (it.toInt() and 255).toString(16).padStart(2, '0')
    }

    fun restore(file: File, approved: GrowthReport, root: ArchiveFolder, active: () -> Unit = {}): Boolean {
        active()
        require(inspect(file, active) == approved)
        val owner = approved.owner
        val account = checkNotNull(root.folder(owner.server, true)?.folder(owner.code, true))
        val previous = received(account, owner, {}).firstOrNull { it.receipt?.report == approved }
        if (previous != null &&
            readGrowthPart({}) { GrowthFile.verifyCopy(previous.dir, approved, active) } == previous.receipt
        ) {
            return false
        }
        active()
        val prefix = "received-${approved.digest}-"
        val sequence = account.names().filter { it.startsWith(prefix) }
            .mapNotNull { it.removePrefix(prefix).take(8).toIntOrNull() }.maxOrNull() ?: 0
        require(sequence < 99_999_999)
        val key = prefix + (sequence + 1).toString().padStart(8, '0')
        check(key !in account.names())
        val layer = checkNotNull(account.folder(key, true))
        val staged = mutableListOf<Pair<ArchiveFolder, String>>()
        fun stage(dir: ArchiveFolder, name: String, bytes: ByteArray) {
            check(name !in dir.names())
            staged += dir to name
            dir.create(name, bytes)
            if (dir === account) check(ArchivePack.matches(checkNotNull(dir.read(name)), bytes))
        }

        try {
            var month = ""
            var folder: ArchiveFolder? = null
            val stamp = System.currentTimeMillis().toString().padStart(13, '0')
            val actual = GrowthFile.read(file, active) { pack, bytes ->
                require(pack.owner == owner)
                if (pack.month != month) {
                    month = pack.month
                    folder = checkNotNull(layer.folder(month, true))
                }
                val destination = checkNotNull(folder)
                val name = "${pack.part}-$stamp-${UUID.randomUUID()}.gz"
                stage(destination, name, bytes)
            }
            require(actual == approved)
            val verified = GrowthFile.verifyCopy(checkNotNull(account.folder(key, false)), actual, active)
            val receipt = ByteArrayOutputStream().also { out ->
                GZIPOutputStream(out).use {
                    it.write(Json.encodeToString(GrowthReceipt.serializer(), verified).toByteArray())
                }
            }.toByteArray()
            val name = "$key-${hash(receipt)}.gz"
            active()
            stage(account, name, receipt)
        } catch (error: Exception) {
            for ((dir, name) in staged.asReversed()) {
                val removed = runCatching { if (name in dir.names()) dir.remove(name) }
                if (dir === account && removed.isFailure) break
            }
            throw error
        }
        return true
    }
}
