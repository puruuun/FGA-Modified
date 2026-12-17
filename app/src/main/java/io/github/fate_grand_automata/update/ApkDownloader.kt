package io.github.fate_grand_automata.update

import io.github.fate_grand_automata.util.GitHubUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class ApkDownloader(private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) {
    suspend fun download(update: GitHubUpdate, dir: File, seamFile: File?, onProgress: (Long, Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            clear(dir)
            dir.mkdirs()
            val part = File(dir, "${update.apkName}.part")
            val target = File(dir, update.apkName)
            try {
                if (seamFile != null) {
                    seamFile.inputStream().use { copy(it, part, seamFile.length(), update.apkSize, onProgress) }
                } else {
                    val connection = openAsset(update.apkUrl)
                    try {
                        connection.inputStream.use {
                            copy(it, part, connection.contentLengthLong, update.apkSize, onProgress)
                        }
                    } finally {
                        connection.disconnect()
                    }
                }
                if (!part.renameTo(target)) throw IOException("Could not move the downloaded update")
                target
            } catch (e: Throwable) {
                part.delete()
                target.delete()
                throw e
            }
        }

    internal fun openAsset(url: String): HttpURLConnection {
        val start = URI(url)
        if (start.scheme != "https" || start.host != "github.com" || start.port != -1 || start.userInfo != null) {
            throw IOException("Update download must start on github.com")
        }
        var current = start
        repeat(MAX_REDIRECTS + 1) {
            val connection = open(current.toURL())
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "FGA-mod-update")
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> return connection

                in 300..399 -> {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    val next = runCatching { current.resolve(location ?: "") }.getOrNull()
                    if (next == null || !UpdatePolicy.allowedRedirect(next.toString())) {
                        throw IOException("Update download redirected outside GitHub release assets: ${next?.host}")
                    }
                    current = next
                }

                else -> {
                    connection.disconnect()
                    throw IOException("Update download returned HTTP $code")
                }
            }
        }
        throw IOException("Update download redirected too often")
    }

    private suspend fun copy(
        input: InputStream,
        part: File,
        announced: Long,
        expected: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        if (announced >= 0 && announced != expected) {
            throw IOException("Update size $announced does not match the release asset size $expected")
        }
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        part.outputStream().use { out ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > expected) throw IOException("Update is larger than the release asset size $expected")
                out.write(buffer, 0, count)
                onProgress(total, expected)
            }
        }
        if (total != expected) throw IOException("Update download ended at $total of $expected bytes")
    }

    companion object {
        private const val MAX_REDIRECTS = 5

        fun clear(dir: File) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }
}
