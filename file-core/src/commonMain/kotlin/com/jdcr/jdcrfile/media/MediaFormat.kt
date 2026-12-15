package com.jdcr.jdcrfile.media

/** 保留提供方的具体类型，仅在类型缺失或未知时检查后缀。 */
data class MediaFormat(val mime: String, val type: JdcrMediaFileType)

fun mediaFormat(name: String, reported: String? = null): MediaFormat? {
    val mime = reported.takeUnless { it.isNullOrBlank() || it == BINARY_MIME } ?: mimeFromName(name)
    return MediaFormat(mime, mediaTypeOf(mime) ?: return null)
}

private const val BINARY_MIME = "application/octet-stream"

private fun mediaTypeOf(mime: String): JdcrMediaFileType? = when {
    mime.startsWith("video/") -> JdcrMediaFileType.VIDEO
    mime.startsWith("image/") -> JdcrMediaFileType.IMAGE
    mime.startsWith("audio/") -> JdcrMediaFileType.AUDIO
    else -> null
}

private fun mimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "mp4", "m4v", "vdat" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "webm" -> "video/webm"
    "mov" -> "video/quicktime"
    "mp3" -> "audio/mpeg"
    "m4a", "aac" -> "audio/aac"
    "wav" -> "audio/wav"
    "ogg" -> "audio/ogg"
    else -> BINARY_MIME
}
