package io.github.fate_grand_automata.update

import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.util.GitHubUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

interface UpdateStore {
    val checkEnabled: Boolean
    val automatic: Boolean
    val mobileData: Boolean
    var lastCheckAt: Long?
    var lastResult: GitHubUpdate?
    var laterVersion: String
    var laterUntil: Long?
    var skippedVersion: String
    var declinedVersion: String
    var declinedUntil: Long?
    var failedVersion: String
    var pendingVersion: String
    var pendingPath: String
    var unknownSourcesExplained: Boolean
    fun checkEnabledChanges(): Flow<Boolean>
    fun automaticChanges(): Flow<Boolean>
}

class PrefsUpdateStore(private val prefs: PrefsCore) : UpdateStore {
    override val checkEnabled get() = prefs.checkForUpdates.get()
    override val automatic get() = prefs.updateAutomatically.get()
    override val mobileData get() = prefs.updateOnMobileData.get()
    override var lastCheckAt: Long?
        get() = prefs.updateLastCheckAt.get().toLongOrNull()
        set(value) = prefs.updateLastCheckAt.set(value?.toString() ?: "")
    override var lastResult: GitHubUpdate?
        get() = decodeUpdate(prefs.updateLastResult.get())
        set(value) = prefs.updateLastResult.set(value?.let(::encodeUpdate) ?: "")
    override var laterVersion: String
        get() = prefs.updateLaterVersion.get()
        set(value) = prefs.updateLaterVersion.set(value)
    override var laterUntil: Long?
        get() = prefs.updateLaterUntil.get().toLongOrNull()
        set(value) = prefs.updateLaterUntil.set(value?.toString() ?: "")
    override var skippedVersion: String
        get() = prefs.updateSkippedVersion.get()
        set(value) = prefs.updateSkippedVersion.set(value)
    override var declinedVersion: String
        get() = prefs.updateDeclinedVersion.get()
        set(value) = prefs.updateDeclinedVersion.set(value)
    override var declinedUntil: Long?
        get() = prefs.updateDeclinedUntil.get().toLongOrNull()
        set(value) = prefs.updateDeclinedUntil.set(value?.toString() ?: "")
    override var failedVersion: String
        get() = prefs.updateFailedVersion.get()
        set(value) = prefs.updateFailedVersion.set(value)
    override var pendingVersion: String
        get() = prefs.updatePendingVersion.get()
        set(value) = prefs.updatePendingVersion.set(value)
    override var pendingPath: String
        get() = prefs.updatePendingPath.get()
        set(value) = prefs.updatePendingPath.set(value)
    override var unknownSourcesExplained: Boolean
        get() = prefs.updateUnknownSourcesExplained.get()
        set(value) = prefs.updateUnknownSourcesExplained.set(value)

    override fun checkEnabledChanges(): Flow<Boolean> = prefs.checkForUpdates.asFlow()

    override fun automaticChanges(): Flow<Boolean> = prefs.updateAutomatically.asFlow()

    companion object {
        fun encodeUpdate(update: GitHubUpdate): String = buildJsonObject {
            put("version", update.version)
            put("releaseUrl", update.releaseUrl)
            put("apkName", update.apkName)
            put("apkUrl", update.apkUrl)
            put("apkSize", update.apkSize)
            update.sha256?.let { put("sha256", it) }
        }.toString()

        fun decodeUpdate(text: String): GitHubUpdate? = runCatching {
            if (text.isEmpty()) return null
            val obj = Json.parseToJsonElement(text).jsonObject
            GitHubUpdate(
                version = obj["version"]?.jsonPrimitive?.contentOrNull ?: return null,
                releaseUrl = obj["releaseUrl"]?.jsonPrimitive?.contentOrNull ?: return null,
                apkName = obj["apkName"]?.jsonPrimitive?.contentOrNull ?: "",
                apkUrl = obj["apkUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                apkSize = obj["apkSize"]?.jsonPrimitive?.longOrNull ?: 0,
                sha256 = obj["sha256"]?.jsonPrimitive?.contentOrNull,
            )
        }.getOrNull()
    }
}
