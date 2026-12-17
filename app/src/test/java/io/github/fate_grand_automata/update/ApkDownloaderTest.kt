package io.github.fate_grand_automata.update

import io.github.fate_grand_automata.util.GitHubUpdate
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.URL
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ApkDownloaderTest {
    private val body = ByteArray(1000) { it.toByte() }
    private val assetUrl = "https://github.com/puruuun/FGA-Modified/releases/download/v1.8.7/FGA-mod-1.8.7-arm.apk"
    private val update = GitHubUpdate("1.8.7", "https://github.com/x", "FGA-mod-1.8.7-arm.apk", assetUrl, 1000, "00")

    private fun downloader(vararg hops: (URL) -> FakeConnection): Pair<ApkDownloader, MutableList<URL>> {
        val opened = mutableListOf<URL>()
        return ApkDownloader { url ->
            opened += url
            hops[opened.size - 1](url)
        } to opened
    }

    @Test fun `a redirect to the release asset host is followed`() = runBlocking<Unit> {
        val (d, opened) = downloader(
            { FakeConnection(it, 302, "https://release-assets.githubusercontent.com/github-production/a?sig=1") },
            { FakeConnection(it, 200, body = body) },
        )
        val dir = Files.createTempDirectory("dl").toFile()
        val file = d.download(update, dir, null) { _, _ -> }
        assertContentEquals(body, file.readBytes())
        assertEquals("release-assets.githubusercontent.com", opened[1].host)
        assertEquals(listOf(file), dir.listFiles()!!.toList())
        dir.deleteRecursively()
    }

    @Test fun `a redirect to any other host is refused and nothing is left behind`() {
        for (location in listOf(
            "https://evil.example/a.apk",
            "http://release-assets.githubusercontent.com/a",
            "https://release-assets.githubusercontent.com.evil.example/a",
        )) {
            val (d, opened) = downloader(
                { FakeConnection(it, 302, location) },
                { FakeConnection(it, 200, body = body) },
            )
            val dir = Files.createTempDirectory("dl").toFile()
            assertFailsWith<IOException> { runBlocking { d.download(update, dir, null) { _, _ -> } } }
            assertEquals(1, opened.size, location)
            assertTrue(dir.listFiles()!!.isEmpty())
            dir.deleteRecursively()
        }
    }

    @Test fun `a download that starts on github dot com with an explicit port is refused`() {
        val (d, opened) = downloader({ FakeConnection(it, 200, body = body) })
        assertFailsWith<IOException> {
            runBlocking<Unit> {
                d.download(
                    update.copy(apkUrl = "https://github.com:8443/puruuun/FGA-Modified/releases/download/v1.8.7/a.apk"),
                    Files.createTempDirectory("dl").toFile(),
                    null,
                ) {
                        _,
                        _,
                    ->
                }
            }
        }
        assertTrue(opened.isEmpty())
    }

    @Test fun `a download that does not start on github dot com is refused`() {
        val (d, opened) = downloader({ FakeConnection(it, 200, body = body) })
        assertFailsWith<IOException> {
            runBlocking<Unit> {
                d.download(
                    update.copy(apkUrl = "https://evil.example/a.apk"),
                    Files.createTempDirectory("dl").toFile(),
                    null,
                ) {
                        _,
                        _,
                    ->
                }
            }
        }
        assertTrue(opened.isEmpty())
    }

    @Test fun `a size that differs from the release asset is refused`() {
        for (served in listOf(ByteArray(999), ByteArray(1001))) {
            val (d, _) = downloader({ FakeConnection(it, 200, body = served, announcedLength = -1) })
            val dir = Files.createTempDirectory("dl").toFile()
            assertFailsWith<IOException> { runBlocking { d.download(update, dir, null) { _, _ -> } } }
            assertTrue(dir.listFiles()!!.isEmpty())
            dir.deleteRecursively()
        }
    }

    @Test fun `a second download replaces the first so at most one file stays`() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("dl").toFile()
        dir.resolve("FGA-mod-1.8.6-arm.apk").writeBytes(ByteArray(3))
        val (d, _) = downloader({ FakeConnection(it, 200, body = body) })
        val file = d.download(update, dir, null) { _, _ -> }
        assertEquals(listOf(file), dir.listFiles()!!.toList())
        dir.deleteRecursively()
    }
}
