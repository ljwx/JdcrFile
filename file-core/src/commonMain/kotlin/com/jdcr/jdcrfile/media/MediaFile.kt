package com.jdcr.jdcrfile.media

enum class JdcrMediaFileType {
    VIDEO,
    IMAGE,
    AUDIO,
}

data class JdcrMediaFile(
    val uri: String,
    val name: String,
    val sizeBytes: Long,
    val suffix: String,
    val mimeType: String,
    val type: JdcrMediaFileType,
    val createdAtMs: Long,
    val modifiedAtMs: Long,
    val durationMs: Long,
    val width: Long,
    val height: Long,
    val rotation: Long,
)

data class JdcrRenameExtensionReport(
    val inspected: Int,
    val matched: Int,
    val renamed: Int,
    val failed: Int,
)
