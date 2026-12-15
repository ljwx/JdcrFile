package com.jdcr.jdcrfile

import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSBundle

fun NSBundle.asJdcrAssets() = JdcrAssets {
    FileSystem.SYSTEM.source(requireNotNull(resourcePath).toPath() / assetName(it))
}
