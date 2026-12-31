package io.github.fate_grand_automata.ui.script_management

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import io.github.fate_grand_automata.capture.archive.GrowthFile
import io.github.fate_grand_automata.capture.archive.GrowthReport
import io.github.fate_grand_automata.capture.archive.GrowthTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

internal object GrowthDocuments {
    private val session = UUID.randomUUID().toString()

    suspend fun <T> temporary(cache: File, block: suspend (File) -> T): T {
        val dir = File(cache, "growth-transfer")
        val file = File(dir, "$session-${UUID.randomUUID()}.tmp")
        var created = false
        try {
            withContext(Dispatchers.IO) {
                check(dir.isDirectory || dir.mkdirs())
                for (stale in dir.listFiles().orEmpty()) {
                    if (stale.isFile && !stale.name.startsWith(session) && stale.name.endsWith(".tmp")) stale.delete()
                }
                check(file.createNewFile())
                created = true
            }
            return block(file)
        } finally {
            if (created) withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }

    private fun checkDocument(uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
    }

    internal fun transfer(input: InputStream, output: OutputStream?, limit: Long, active: () -> Unit): ByteArray {
        val buffer = ByteArray(64 * 1024)
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        while (true) {
            active()
            val n = input.read(buffer)
            if (n == -1) break
            require(n > 0 && n <= limit - total)
            digest.update(buffer, 0, n)
            output?.write(buffer, 0, n)
            total += n
        }
        check(total > 0)
        return digest.digest()
    }

    suspend fun read(resolver: ContentResolver, uri: Uri, file: File): GrowthReport = withContext(Dispatchers.IO) {
        checkDocument(uri)
        val job = currentCoroutineContext()
        checkNotNull(resolver.openInputStream(uri)).use { input ->
            file.outputStream().use { transfer(input, it, GrowthFile.MAX_FILE_BYTES) { job.ensureActive() } }
        }
        GrowthTransfer.inspect(file) { job.ensureActive() }
    }

    suspend fun write(resolver: ContentResolver, uri: Uri, file: File) = withContext(Dispatchers.IO) {
        checkDocument(uri)
        val job = currentCoroutineContext()
        val columns = arrayOf(OpenableColumns.SIZE)
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            resolver.query(uri, columns, null, null)
        } else {
            resolver.query(uri, columns, null, null, null)
        }
        result?.use { cursor ->
            check(cursor.moveToFirst() && (cursor.isNull(0) || cursor.getLong(0) == 0L))
        }
        checkNotNull(resolver.openInputStream(uri)).use { check(it.read() == -1) }
        val expected = file.inputStream().use { input ->
            checkNotNull(resolver.openOutputStream(uri, "w")).use { output ->
                transfer(input, output, file.length()) { job.ensureActive() }
            }
        }
        val actual = checkNotNull(resolver.openInputStream(uri)).use { input ->
            transfer(input, null, file.length()) { job.ensureActive() }
        }
        check(expected.contentEquals(actual))
    }
}
