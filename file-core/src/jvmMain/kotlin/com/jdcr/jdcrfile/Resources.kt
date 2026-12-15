package com.jdcr.jdcrfile

import okio.source

fun ClassLoader.asJdcrAssets() = JdcrAssets { requireNotNull(getResourceAsStream(assetName(it))).source() }
