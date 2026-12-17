package com.jdcr.jdcrfile.media

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.ArrayDeque

class JdcrMediaFileStore(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val media = AndroidMediaReader(appContext)

    suspend fun readSelected(uriStrings: Collection<String>): List<JdcrMediaFile> =
        withContext(Dispatchers.IO) {
            uriStrings.distinct().mapNotNull { value ->
                ensureActive()
                val uri = Uri.parse(value)
                persistAccess(uri)
                media.read(uri)
            }
        }

    /** 目录查询无结果游标时抛出 IOException，已回调的批次仍有效。 */
    suspend fun scanTree(
        treeUri: String,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (files: List<JdcrMediaFile>, discovered: Int) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        require(batchSize > 0) { "batchSize must be greater than zero" }
        val tree = Uri.parse(treeUri)
        persistAccess(tree)
        val batch = ArrayList<JdcrMediaFile>(batchSize)
        var discovered = 0
        walkDocuments(tree) { uri, _, _, _ ->
            media.read(uri)?.let { file ->
                batch += file
                discovered++
                if (batch.size == batchSize) {
                    onBatch(batch.toList(), discovered)
                    batch.clear()
                }
            }
        }
        if (batch.isNotEmpty()) onBatch(batch.toList(), discovered)
        discovered
    }

    suspend fun delete(uriText: String): Boolean = withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriText)
        when (uri.scheme) {
            ContentResolver.SCHEME_CONTENT -> runCatching {
                if (DocumentsContract.isDocumentUri(appContext, uri)) {
                    DocumentsContract.deleteDocument(resolver, uri)
                } else {
                    resolver.delete(uri, null, null) > 0
                }
            }.getOrDefault(false)
            ContentResolver.SCHEME_FILE -> uri.path?.let(::File)?.delete() == true
            else -> false
        }
    }

    /** 目录查询无结果游标时抛出 IOException，已完成的改名不会回滚。 */
    suspend fun renameExtension(
        treeUri: String,
        fromExtension: String,
        toExtension: String,
        onProgress: suspend (inspected: Int) -> Unit = {},
    ): JdcrRenameExtensionReport = withContext(Dispatchers.IO) {
        val sourceExtension = normalizeExtension(fromExtension)
        val targetExtension = normalizeExtension(toExtension)
        require(sourceExtension.isNotBlank() && targetExtension.isNotBlank()) { "文件后缀不能为空" }
        val tree = Uri.parse(treeUri)
        persistAccess(tree)
        var inspected = 0
        var matched = 0
        var renamed = 0
        var failed = 0
        walkDocuments(tree) { uri, name, _, flags ->
            inspected++
            if (name.substringAfterLast('.', "").equals(sourceExtension, ignoreCase = true)) {
                matched++
                val targetName = "${name.substringBeforeLast('.')}.$targetExtension"
                val supportsRename = flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0
                val succeeded = supportsRename && runCatching {
                    DocumentsContract.renameDocument(resolver, uri, targetName) != null
                }.getOrDefault(false)
                if (succeeded) renamed++ else failed++
            }
            if (inspected % PROGRESS_INTERVAL == 0) onProgress(inspected)
        }
        onProgress(inspected)
        JdcrRenameExtensionReport(inspected, matched, renamed, failed)
    }

    fun persistAccess(uri: Uri): Boolean = runCatching {
        resolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        true
    }.getOrDefault(false)

    private suspend fun walkDocuments(
        tree: Uri,
        onDocument: suspend (uri: Uri, name: String, mimeType: String, flags: Int) -> Unit,
    ) {
        walkDocumentTree(
            rootId = DocumentsContract.getTreeDocumentId(tree),
            queryChildren = { documentId ->
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
                resolver.query(childrenUri, DOCUMENT_PROJECTION, null, null, null)
            },
        ) { id, name, mime, flags ->
            DocumentsContract.buildDocumentUriUsingTree(tree, id)?.let { uri ->
                onDocument(uri, name, mime, flags)
            }
        }
    }

    private companion object {
        const val DEFAULT_BATCH_SIZE = 50
        const val PROGRESS_INTERVAL = 50

        val DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
        )

        fun normalizeExtension(value: String): String = value.trim().trimStart('.').lowercase()
    }
}

internal suspend fun walkDocumentTree(
    rootId: String,
    queryChildren: (String) -> Cursor?,
    onDocument: suspend (id: String, name: String, mimeType: String, flags: Int) -> Unit,
) {
    val context = currentCoroutineContext()
    val pending = ArrayDeque<String>()
    val visited = mutableSetOf<String>()
    pending += rootId
    while (pending.isNotEmpty()) {
        context.ensureActive()
        val documentId = pending.removeFirst()
        if (!visited.add(documentId)) continue
        val children = queryChildren(documentId) ?: run {
            context.ensureActive()
            throw IOException("无法读取目录内容")
        }
        children.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val flagsIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_FLAGS)
            while (cursor.moveToNext()) {
                context.ensureActive()
                val id = cursor.getString(idIndex)
                val mime = cursor.getString(mimeIndex) ?: "application/octet-stream"
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    pending += id
                } else {
                    onDocument(
                        id,
                        cursor.getString(nameIndex) ?: id.substringAfterLast('/'),
                        mime,
                        if (cursor.isNull(flagsIndex)) 0 else cursor.getInt(flagsIndex),
                    )
                }
            }
        }
    }
}
