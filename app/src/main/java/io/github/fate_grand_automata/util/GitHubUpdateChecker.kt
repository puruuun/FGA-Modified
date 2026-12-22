package io.github.fate_grand_automata.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.inject.Inject

data class GitHubUpdate(
    val version: String,
    val releaseUrl: String,
    val apkName: String = "",
    val apkUrl: String = "",
    val apkSize: Long = 0,
    val sha256: String? = null,
)

class GitHubHttpException(val code: Int) : IOException("GitHub release check returned HTTP $code") {
    val rateLimited: Boolean get() = code == 403 || code == 429
}

interface UpdateReleaseSource {
    suspend fun releasesJson(beta: Boolean): String
}

class GitHubReleaseSource : UpdateReleaseSource {
    override suspend fun releasesJson(beta: Boolean): String = withContext(Dispatchers.IO) {
        val connection = URL(
            if (beta) GitHubUpdateChecker.BETA_RELEASES_API else GitHubUpdateChecker.LATEST_RELEASE_API,
        ).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "FGA-mod-update-check")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw GitHubHttpException(connection.responseCode)
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readTextLimited() }
        } finally {
            connection.disconnect()
        }
    }

    private fun java.io.Reader.readTextLimited(): String {
        val text = StringBuilder()
        val buffer = CharArray(4096)
        while (true) {
            val count = read(buffer)
            if (count < 0) return text.toString()
            if (text.length + count > 1_048_576) throw IOException("GitHub response too large")
            text.append(buffer, 0, count)
        }
    }
}

class GitHubUpdateChecker @Inject constructor() {
    suspend fun findUpdate(
        installedVersion: String,
        beta: Boolean = false,
        source: UpdateReleaseSource = GitHubReleaseSource(),
        manual: Boolean = false,
    ): GitHubUpdate? {
        val json = source.releasesJson(beta)
        if (!manual) return if (beta) newerBetaRelease(json, installedVersion) else newerRelease(json, installedVersion)
        val response = Json.parseToJsonElement(json)
        if (beta) {
            val releases = response.jsonArray
            return latestBeta(releases, installedVersion) ?: run {
                for (item in releases) {
                    val release = item.jsonObject
                    if (release["prerelease"]?.jsonPrimitive?.booleanOrNull == false) continue
                    val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull
                    if (tag == null || betaParts(tag) == null || isNewerBeta(tag, installedVersion)) {
                        throw IOException("No usable beta release information")
                    }
                }
                null
            }
        }
        val release = response.jsonObject
        val update = releaseUpdate(release, installedVersion, beta = false)
        if (update == null) {
            val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull
            if (tag == null || versionParts(tag) == null || isNewer(tag, installedVersion)) {
                throw IOException("No usable release information")
            }
        }
        return update
    }

    companion object {
        const val LATEST_RELEASE_API = "https://api.github.com/repos/puruuun/FGA-Modified/releases/latest"
        const val BETA_RELEASES_API = "https://api.github.com/repos/puruuun/FGA-Modified/releases?per_page=30"
        private const val REPOSITORY_PATH = "/puruuun/FGA-Modified/releases/"
        private val stableVersion = Regex("""v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:\+[0-9A-Za-z.-]+)?""")
        private val betaVersion = Regex("""v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)-beta\.([1-9]\d*)""")
        private val sha256Digest = Regex("""sha256:([0-9a-f]{64})""")

        fun apkName(version: String, beta: Boolean) =
            if (beta) "FGA-beta-$version-arm.apk" else "FGA-mod-$version-arm.apk"

        private fun betaParts(version: String): List<Int>? {
            val match = betaVersion.matchEntire(version) ?: return null
            return match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
        }

        internal fun isNewerBeta(candidate: String, installed: String): Boolean {
            val next = betaParts(candidate) ?: return false
            val current = betaParts(installed) ?: return false
            return next.zip(current).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } ?: false
        }

        fun isNewerFor(candidate: String, installed: String, beta: Boolean) =
            if (beta) isNewerBeta(candidate, installed) else isNewer(candidate, installed)

        private fun releaseUpdate(release: JsonObject, installedVersion: String, beta: Boolean): GitHubUpdate? {
            if (release["draft"]?.jsonPrimitive?.booleanOrNull != false ||
                release["prerelease"]?.jsonPrimitive?.booleanOrNull != beta
            ) {
                return null
            }
            val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
            if (!isNewerFor(tag, installedVersion, beta)) return null
            val url = release["html_url"]?.jsonPrimitive?.contentOrNull ?: return null
            if (!repositoryUrl(url, "${REPOSITORY_PATH}tag/$tag")) return null
            val version = tag.removePrefix("v")
            val apkName = apkName(version, beta)
            val asset = release["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { asset ->
                asset["name"]?.jsonPrimitive?.contentOrNull == apkName &&
                    asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded" &&
                    (asset["size"]?.jsonPrimitive?.longOrNull ?: 0) > 0 &&
                    asset["browser_download_url"]?.jsonPrimitive?.contentOrNull?.let {
                        repositoryUrl(it, "${REPOSITORY_PATH}download/$tag/$apkName")
                    } == true
            } ?: return null
            val digest = asset["digest"]?.jsonPrimitive?.contentOrNull
                ?.let { sha256Digest.matchEntire(it)?.groupValues?.get(1) }
            return GitHubUpdate(
                version = version,
                releaseUrl = url,
                apkName = apkName,
                apkUrl = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return null,
                apkSize = asset["size"]?.jsonPrimitive?.longOrNull ?: return null,
                sha256 = digest,
            )
        }

        internal fun newerBetaRelease(json: String, installedVersion: String): GitHubUpdate? = runCatching {
            latestBeta(Json.parseToJsonElement(json).jsonArray, installedVersion)
        }.getOrNull()

        private fun latestBeta(releases: JsonArray, installedVersion: String): GitHubUpdate? =
            releases.mapNotNull { item ->
                runCatching { releaseUpdate(item.jsonObject, installedVersion, beta = true) }.getOrNull()
            }.reduceOrNull { latest, next -> if (isNewerBeta(next.version, latest.version)) next else latest }

        private fun versionParts(version: String): List<Int>? {
            val match = stableVersion.matchEntire(version) ?: return null
            return match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
        }

        internal fun isNewer(candidate: String, installed: String): Boolean {
            val next = versionParts(candidate) ?: return false
            val current = versionParts(installed) ?: return false
            return next.zip(current).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } ?: false
        }

        private fun repositoryUrl(url: String, path: String): Boolean {
            val uri = URI(url)
            return uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 &&
                uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null && uri.path == path
        }

        internal fun newerRelease(json: String, installedVersion: String): GitHubUpdate? = runCatching {
            releaseUpdate(Json.parseToJsonElement(json).jsonObject, installedVersion, beta = false)
        }.getOrNull()
    }
}
