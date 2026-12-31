package io.github.fate_grand_automata.capture.archive

import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal object GrowthTransfer {
    private val marker = Regex("received-([0-9a-f-]{36})-([0-9a-f]{64})[.]gz")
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
                    received(account, region, id, {}).map { it.first }.maxByOrNull { it.last }
                }
                if (report != null) add(report)
            }
        }
    }

    fun received(folder: ArchiveFolder, owner: ArchiveOwner, damaged: (() -> Unit)? = null) =
        received(folder, owner.server, owner.code, damaged)

    private fun received(folder: ArchiveFolder, region: String, id: String, damaged: (() -> Unit)?) =
        folder.names().sorted().mapNotNull { name ->
            val match = marker.matchEntire(name) ?: return@mapNotNull null
            readGrowthPart(damaged) {
                val raw = checkNotNull(folder.read(name)).use { it.shortFile() }
                check(hash(raw) == match.groupValues[2])
                val contents = GZIPInputStream(raw.inputStream()).use { it.shortFile() }
                val report = Json.decodeFromString(
                    GrowthReport.serializer(),
                    contents.decodeToString(throwOnInvalidSequence = true),
                )
                require(report.owner.server == region && report.owner.code == id)
                val layer = checkNotNull(folder.folder("received-" + match.groupValues[1], false))
                report to layer
            }
        }

    private fun InputStream.shortFile(): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            require(n > 0 && out.size() + n <= 4096)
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
        if (received(account, owner, {}).any { it.first.digest == approved.digest }) return false
        val key = "received-" + UUID.randomUUID()
        check(key !in account.names())
        val layer = checkNotNull(account.folder(key, true))
        val staged = mutableListOf<Pair<ArchiveFolder, String>>()
        fun stage(dir: ArchiveFolder, name: String, bytes: ByteArray) {
            check(name !in dir.names())
            staged += dir to name
            dir.create(name, bytes)
            check(ArchivePack.matches(checkNotNull(dir.read(name)), bytes))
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
            val receipt = ByteArrayOutputStream().also { out ->
                GZIPOutputStream(out).use {
                    it.write(Json.encodeToString(GrowthReport.serializer(), actual).toByteArray())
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
