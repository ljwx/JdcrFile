package com.jdcr.jdcrfile.media

import android.content.Context
import android.database.Cursor
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.text.SimpleDateFormat
import java.util.Locale

internal class AndroidMediaReader(private val appContext: Context) {
    private val resolver = appContext.contentResolver

    fun read(uri: Uri, document: DocumentRow? = null): JdcrMediaFile? {
        val info = resolveMediaInfo(
            document,
            fallbackName = uri.lastPathSegment ?: "unknown",
            queryFile = { resolver.query(uri, SELECTED_PROJECTION, null, null, null) },
            queryType = { resolver.getType(uri) },
        ) ?: return null
        val (name, size, modifiedAt, format) = info
        val (mime, type) = format
        val embedded = readEmbeddedMetadata(uri, type)
        val createdAt = embedded.createdAtMs.takeIf { it > 0L }
            ?: modifiedAt.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        return JdcrMediaFile(
            uri = uri.toString(),
            name = name,
            sizeBytes = size,
            suffix = name.substringAfterLast('.', "").lowercase(),
            mimeType = mime,
            type = type,
            createdAtMs = createdAt,
            modifiedAtMs = modifiedAt,
            durationMs = embedded.durationMs,
            width = embedded.width,
            height = embedded.height,
            rotation = embedded.rotation,
        )
    }

    private fun readEmbeddedMetadata(uri: Uri, type: JdcrMediaFileType): EmbeddedMetadata = runCatching {
        when (type) {
            JdcrMediaFileType.IMAGE -> readImageMetadata(uri)
            JdcrMediaFileType.VIDEO, JdcrMediaFileType.AUDIO -> readAvMetadata(uri)
        }
    }.getOrDefault(EmbeddedMetadata())

    private fun readImageMetadata(uri: Uri): EmbeddedMetadata {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val exif = resolver.openInputStream(uri)?.use(::ExifInterface)
        return EmbeddedMetadata(
            createdAtMs = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let(::parseMediaDate) ?: 0L,
            width = bounds.outWidth.coerceAtLeast(0).toLong(),
            height = bounds.outHeight.coerceAtLeast(0).toLong(),
            rotation = orientationToDegrees(exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) ?: 1),
        )
    }

    private fun readAvMetadata(uri: Uri): EmbeddedMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(appContext, uri)
            EmbeddedMetadata(
                createdAtMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                    ?.let(::parseMediaDate) ?: 0L,
                durationMs = retriever.longMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION),
                width = retriever.longMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                height = retriever.longMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                rotation = retriever.longMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 360L,
            )
        } finally {
            retriever.release()
        }
    }

    private data class EmbeddedMetadata(
        val createdAtMs: Long = 0L,
        val durationMs: Long = 0L,
        val width: Long = 0L,
        val height: Long = 0L,
        val rotation: Long = 0L,
    )

    private companion object {
        val SELECTED_PROJECTION = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        fun MediaMetadataRetriever.longMetadata(key: Int): Long =
            extractMetadata(key)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

        fun orientationToDegrees(orientation: Int): Long = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90L
            ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180L
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270L
            else -> 0L
        }

        fun parseMediaDate(value: String): Long {
            val formats = listOf(
                "yyyy:MM:dd HH:mm:ss",
                "yyyyMMdd'T'HHmmss.SSSX",
                "yyyyMMdd'T'HHmmssX",
                "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            )
            return formats.firstNotNullOfOrNull { pattern ->
                runCatching { SimpleDateFormat(pattern, Locale.US).parse(value)?.time }.getOrNull()
            } ?: 0L
        }
    }
}

internal data class MediaInfo(
    val name: String,
    val size: Long,
    val modifiedAt: Long,
    val format: MediaFormat,
)

/** 目录行已给出的列优先，缺少的列共用一次单文件查询。直接选取文件时没有目录行。 */
internal fun resolveMediaInfo(
    document: DocumentRow?,
    fallbackName: String,
    queryFile: () -> Cursor?,
    queryType: () -> String?,
): MediaInfo? {
    var name = document?.name
    var size = document?.size
    var modifiedAt = document?.modifiedAt
    val mime = document?.mimeType.specificMime() ?: queryType().specificMime()
    // 名称或类型足以判断时，尽早排除非媒体文件。
    val knownFormat = if (name != null || mime != null) {
        mediaFormat(name.orEmpty(), mime) ?: return null
    } else null

    if (name == null || size == null || modifiedAt == null) {
        queryFile()?.use { cursor ->
            if (cursor.moveToFirst()) {
                if (name == null) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) name = cursor.getString(index)?.takeIf { it.isNotBlank() }
                }
                size = size ?: cursor.optionalLong(cursor.getColumnIndex(OpenableColumns.SIZE))
                modifiedAt = modifiedAt ?: cursor.optionalLong(
                    cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                )
            }
        }
    }
    val fileName = name ?: fallbackName
    val format = knownFormat ?: mediaFormat(fileName, mime) ?: return null
    return MediaInfo(fileName, size ?: 0L, modifiedAt ?: 0L, format)
}

private fun String?.specificMime(): String? =
    takeUnless { it.isNullOrBlank() || it == "application/octet-stream" || it == "*/*" }
