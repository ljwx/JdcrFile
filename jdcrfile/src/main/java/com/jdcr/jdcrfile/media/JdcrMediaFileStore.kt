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
        walkDocuments(tree, SCAN_PROJECTION) { uri, document ->
            media.read(uri, document)?.let { file ->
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
        val progress = RenameProgress(onProgress)
        var matched = 0
        var renamed = 0
        var failed = 0
        walkDocuments(tree, DOCUMENT_PROJECTION) { uri, document ->
            val name = document.name ?: document.id.substringAfterLast('/')
            if (name.substringAfterLast('.', "").equals(sourceExtension, ignoreCase = true)) {
                matched++
                val targetName = "${name.substringBeforeLast('.')}.$targetExtension"
                val supportsRename = document.flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0
                val succeeded = supportsRename && runCatching {
                    DocumentsContract.renameDocument(resolver, uri, targetName) != null
                }.getOrDefault(false)
                if (succeeded) renamed++ else failed++
            }
            progress.advance()
        }
        progress.finish()
        JdcrRenameExtensionReport(progress.inspected, matched, renamed, failed)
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
        projection: Array<String>,
        onDocument: suspend (uri: Uri, document: DocumentRow) -> Unit,
    ) {
        walkDocumentTree(
            rootId = DocumentsContract.getTreeDocumentId(tree),
            queryChildren = { documentId ->
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
                try {
                    resolver.query(childrenUri, projection, null, null, null)
                } catch (invalid: IllegalArgumentException) {
                    // 部分提供方会拒绝扩展投影，保留原有目录查询作为兼容路径。
                    if (projection === DOCUMENT_PROJECTION) throw invalid
                    resolver.query(childrenUri, DOCUMENT_PROJECTION, null, null, null)
                }
            },
        ) { document ->
            DocumentsContract.buildDocumentUriUsingTree(tree, document.id)?.let { uri ->
                onDocument(uri, document)
            }
        }
    }

    private companion object {
        const val DEFAULT_BATCH_SIZE = 50

        val DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
        )

        val SCAN_PROJECTION = DOCUMENT_PROJECTION + arrayOf(
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        fun normalizeExtension(value: String): String = value.trim().trimStart('.').lowercase()
    }
}

internal class RenameProgress(private val emit: suspend (Int) -> Unit) {
    var inspected = 0
        private set

    suspend fun advance() {
        inspected++
        if (inspected % INTERVAL == 0) emit(inspected)
    }

    suspend fun finish() {
        if (inspected == 0 || inspected % INTERVAL != 0) emit(inspected)
    }

    private companion object {
        const val INTERVAL = 50
    }
}

internal data class DocumentRow(
    val id: String,
    val name: String?,
    val mimeType: String?,
    val flags: Int,
    val size: Long?,
    val modifiedAt: Long?,
)

internal fun Cursor.optionalLong(index: Int): Long? =
    if (index < 0 || isNull(index)) null else getLong(index).takeIf { it >= 0 }

internal suspend fun walkDocumentTree(
    rootId: String,
    queryChildren: (String) -> Cursor?,
    onDocument: suspend (DocumentRow) -> Unit,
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
            val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val flagsIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                context.ensureActive()
                val id = cursor.getString(idIndex)
                val mime = cursor.getString(mimeIndex)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    pending += id
                } else {
                    onDocument(
                        DocumentRow(
                            id = id,
                            name = if (nameIndex < 0) null else cursor.getString(nameIndex)?.takeIf { it.isNotBlank() },
                            mimeType = mime,
                            flags = if (flagsIndex < 0 || cursor.isNull(flagsIndex)) 0 else cursor.getInt(flagsIndex),
                            size = cursor.optionalLong(sizeIndex),
                            modifiedAt = cursor.optionalLong(modifiedIndex),
                        ),
                    )
                }
            }
        }
    }
}
