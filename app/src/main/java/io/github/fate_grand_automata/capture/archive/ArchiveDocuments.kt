package io.github.fate_grand_automata.capture.archive

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import io.github.fate_grand_automata.capture.CaptureFolders
import io.github.fate_grand_automata.prefs.core.PrefsCore
import java.io.InputStream

internal class ArchiveDocuments private constructor(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val id: String,
) : ArchiveFolder {
    private data class Entry(val id: String, val directory: Boolean)
    private val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    private val entries by lazy(LazyThreadSafetyMode.NONE) {
        val result = mutableMapOf<String, Entry>()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE)
        checkNotNull(resolver.query(children, columns, null, null, null)).use { cursor ->
            check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            while (cursor.moveToNext()) {
                val name = checkNotNull(cursor.getString(0))
                val child = Entry(checkNotNull(cursor.getString(1)), cursor.getString(2) == Document.MIME_TYPE_DIR)
                check(result.put(name, child) == null)
            }
        }
        result
    }

    private fun document(entry: Entry): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.id)

    private fun add(name: String, mime: String): Entry {
        require(name !in entries && name.isNotEmpty() && '/' !in name && name != "." && name != "..")
        val created = checkNotNull(DocumentsContract.createDocument(resolver, uri, mime, name))
        val entry = Entry(DocumentsContract.getDocumentId(created), mime == Document.MIME_TYPE_DIR)
        check(entry.id != id && entries.values.none { it.id == entry.id })
        try {
            val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
            checkNotNull(resolver.query(created, columns, null, null, null)).use {
                check(it.moveToFirst() && it.getString(0) == name)
                check((it.getString(1) == Document.MIME_TYPE_DIR) == entry.directory)
            }
        } catch (error: Exception) {
            if (!entry.directory) runCatching { DocumentsContract.deleteDocument(resolver, created) }
            throw error
        }
        entries[name] = entry
        return entry
    }

    override fun names(): Set<String> = entries.keys.toSet()

    override fun folder(name: String, create: Boolean): ArchiveFolder? {
        val child = entries[name] ?: if (create) add(name, Document.MIME_TYPE_DIR) else return null
        check(child.directory)
        return ArchiveDocuments(resolver, tree, child.id)
    }

    override fun read(name: String): InputStream? = entries[name]?.let {
        check(!it.directory)
        resolver.openInputStream(document(it))
    }

    override fun create(name: String, bytes: ByteArray) {
        val created = add(name, "application/gzip")
        try {
            checkNotNull(resolver.openOutputStream(document(created), "w")).use { it.write(bytes) }
        } catch (error: Exception) {
            runCatching { remove(name) }
            throw error
        }
    }

    override fun remove(name: String) {
        val file = checkNotNull(entries[name])
        check(!file.directory && DocumentsContract.deleteDocument(resolver, document(file)))
        entries.remove(name)
    }

    companion object {
        private const val LOCAL = "com.android.externalstorage.documents"
        private const val MODE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        fun label(key: String): String? = runCatching {
            val uri = key.toUri()
            require(uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == LOCAL)
            require(uri.query == null && uri.fragment == null && uri.pathSegments.size == 2)
            val id = DocumentsContract.getTreeDocumentId(uri)
            require(id.indexOf(':') > 0 && id.split(':', '/').none { it == "." || it == ".." })
            id
        }.getOrNull()

        fun location(prefs: PrefsCore) = prefs.logRetention.archiveFolder.get().ifBlank { prefs.dirRoot.get() }

        fun select(context: Context, prefs: PrefsCore, uri: Uri): Boolean = runCatching {
            val key = uri.toString()
            requireNotNull(label(key))
            context.contentResolver.takePersistableUriPermission(uri, MODE)
            tree(context, key, true)
            prefs.logRetention.archiveFolder.set(if (key == prefs.dirRoot.get()) "" else key)
            true
        }.getOrDefault(false)

        private fun tree(context: Context, key: String, write: Boolean): ArchiveDocuments {
            val id = requireNotNull(label(key))
            val resolver = context.contentResolver
            val tree = key.toUri()
            check(
                resolver.persistedUriPermissions.any {
                    it.uri == tree && it.isReadPermission &&
                        (!write || it.isWritePermission)
                },
            )
            val root = ArchiveDocuments(resolver, tree, id)
            val columns = arrayOf(Document.COLUMN_MIME_TYPE)
            checkNotNull(resolver.query(root.uri, columns, null, null, null)).use {
                check(it.moveToFirst() && it.getString(0) == Document.MIME_TYPE_DIR)
            }
            return root
        }

        fun available(context: Context, key: String) = runCatching { tree(context, key, true) }.isSuccess

        fun open(context: Context, key: String, create: Boolean) =
            tree(context, key, create).folder(CaptureFolders.DIRECTORY, create)?.folder("archive", create)
    }
}
