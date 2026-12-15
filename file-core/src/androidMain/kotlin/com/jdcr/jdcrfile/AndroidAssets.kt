package com.jdcr.jdcrfile

import android.content.res.AssetManager
import okio.source

fun AssetManager.asJdcrAssets() = JdcrAssets { open(assetName(it), AssetManager.ACCESS_STREAMING).source() }

/** 使用调用方已有的 URI 授权，导入后不请求或续期权限。 */
suspend fun JdcrFiles.importDocument(
    resolver: android.content.ContentResolver, uri: android.net.Uri, to: okio.Path,
    sha256: String? = null, progress: suspend (Long) -> Unit = {},
) = importFile(to, sha256, progress) {
    (resolver.openInputStream(uri) ?: throw java.io.IOException("无法打开文档")).source()
}
