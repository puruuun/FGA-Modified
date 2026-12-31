package io.github.fate_grand_automata.ui.script_management

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.archive.AccountArchive
import io.github.fate_grand_automata.capture.archive.ArchiveDocuments
import io.github.fate_grand_automata.capture.archive.ArchiveService
import io.github.fate_grand_automata.capture.archive.GrowthReport
import io.github.fate_grand_automata.capture.archive.GrowthTransfer
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.account.GrowthAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface GrowthPrompt {
    data object Working : GrowthPrompt
    data class Message(val text: Int) : GrowthPrompt
    data class Choose(val accounts: List<GrowthAccount>, val result: CompletableDeferred<GrowthAccount?>) : GrowthPrompt
    data class Confirm(val report: GrowthReport, val result: CompletableDeferred<Boolean>) : GrowthPrompt
    data class Folder(val result: CompletableDeferred<Boolean>) : GrowthPrompt
    enum class Target { Read, Save, Tree }
    data class Document(val target: Target, val result: CompletableDeferred<Uri?>) : GrowthPrompt
}

internal class GrowthController(
    private val prefs: PrefsCore,
    private val scope: CoroutineScope,
    private val archive: () -> ArchiveService? = { AccountArchive.service },
    private val ready: (Context, String) -> Boolean = { app, key -> ArchiveDocuments.available(app, key) },
) {
    var prompt by mutableStateOf<GrowthPrompt?>(null)
        private set
    private var job: Job? = null
    private var pending: GrowthPrompt.Document? = null

    fun start(context: Context, export: Boolean) {
        if (prompt != null || job?.isActive == true) return
        val app = context.applicationContext
        prompt = GrowthPrompt.Working
        job = scope.launch {
            try {
                val service = checkNotNull(archive())
                val key = folder(app) ?: return@launch
                val message = if (export) save(app, service, key) else load(app, service, key)
                prompt = message?.let { GrowthPrompt.Message(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                prompt =
                    GrowthPrompt.Message(if (export) R.string.growth_export_failed else R.string.growth_import_failed)
            } finally {
                pending = null
                if (prompt !is GrowthPrompt.Message) prompt = null
            }
        }
    }

    fun cancel() {
        if (prompt is GrowthPrompt.Message) prompt = null else job?.cancel()
    }

    fun take(document: GrowthPrompt.Document): Boolean {
        if (prompt !== document || pending != null) return false
        pending = document
        return true
    }

    fun result(target: GrowthPrompt.Target, uri: Uri?) {
        val request = pending?.takeIf { it.target == target } ?: return
        pending = null
        request.result.complete(uri)
    }

    private suspend fun <T> ask(request: (CompletableDeferred<T>) -> GrowthPrompt): T {
        val channel = CompletableDeferred<T>()
        prompt = request(channel)
        return channel.await().also { prompt = GrowthPrompt.Working }
    }

    private suspend fun document(target: GrowthPrompt.Target) = ask<Uri?> { GrowthPrompt.Document(target, it) }

    private suspend fun folder(app: Context): String? {
        val key = ArchiveDocuments.location(prefs)
        if (withContext(Dispatchers.IO) { ready(app, key) }) return key
        if (!ask<Boolean> { GrowthPrompt.Folder(it) }) return null
        val uri = document(GrowthPrompt.Target.Tree) ?: return null
        check(withContext(Dispatchers.IO) { ArchiveDocuments.select(app, prefs, uri) })
        return ArchiveDocuments.location(prefs)
    }

    private suspend fun save(app: Context, service: ArchiveService, key: String): Int? {
        withContext(Dispatchers.IO) { CaptureTracker.initSummaries(app) }
        val accounts = GrowthAccount.list(CaptureTracker.accounts.value, service.imported())
        if (accounts.isEmpty()) return R.string.archive_no_identity
        val account = ask<GrowthAccount?> { GrowthPrompt.Choose(accounts, it) } ?: return null
        require(account in accounts)
        return GrowthDocuments.temporary(app.cacheDir) { file ->
            val report = service.exportGrowth(account.owner, account.exportName, file, key)
            check(
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()
                    GrowthTransfer.inspect(file) { job.ensureActive() } == report
                },
            )
            val uri = document(GrowthPrompt.Target.Save) ?: return@temporary null
            check(key == ArchiveDocuments.location(prefs))
            GrowthDocuments.write(app.contentResolver, uri, file)
            R.string.growth_exported
        }
    }

    private suspend fun load(app: Context, service: ArchiveService, key: String): Int? {
        val uri = document(GrowthPrompt.Target.Read) ?: return null
        return GrowthDocuments.temporary(app.cacheDir) { file ->
            val report = GrowthDocuments.read(app.contentResolver, uri, file)
            if (!ask<Boolean> { GrowthPrompt.Confirm(report, it) }) return@temporary null
            if (service.restoreGrowth(file, report, key)) R.string.growth_imported else R.string.growth_duplicate
        }
    }
}
