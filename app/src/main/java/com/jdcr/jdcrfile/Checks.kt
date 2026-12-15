package com.jdcr.jdcrfile

import android.content.Context
import android.provider.DocumentsContract
import androidx.compose.runtime.*
import androidx.compose.material3.*
import kotlinx.coroutines.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.jdcr.jdcrfile.media.JdcrMediaFileStore
import com.jdcr.jdcrfile.permission.JdcrFilePermissionUtils
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.UUID

internal fun checks(context: Context): List<DemoCase> {
    val files = JdcrFiles()
    val assets = context.assets.asJdcrAssets()
    val name = "samples/message.txt"
    fun sample(group: String, title: String, expected: String, test: suspend (File) -> String) =
        DemoCase(group, title, expected) {
            val dir = File(context.cacheDir, UUID.randomUUID().toString())
            check(dir.mkdir())
            try { test(dir) } finally { check(dir.deleteRecursively()) }
        }
    return listOf(
        sample("打包资源", "文本与复制", "对比资源流、UTF-8 文本和复制结果") {
            val data = files.readAsset(assets, name)
            check(data.decodeToString().trim() == "跨平台文件自测")
            val out = it.toOkioPath() / name
            check(files.copyAsset(assets, name, out) == data.size.toLong())
            check(files.read(out).contentEquals(data))
            files.sha256(out)
        },
        sample("打包资源", "路径限制", "拒绝上级目录、绝对路径和超限读取") {
            for (path in listOf("../a", "/test", "a/../b", name)) {
                try { files.readAsset(assets, path, 1); error("未拒绝 $path") }
                catch (_: IllegalArgumentException) { }
            }
            "已拒绝四种无效输入"
        },
        sample("本地文件", "写入、复制与删除", "跨块复制后核对文件大小、目录和摘要") {
            val dir = it.toOkioPath()
            val a = dir / "source"
            val b = dir / "copy"
            val bytes = ByteArray(200000) { it.toByte() }
            check(files.write(a, bytes) == bytes.size.toLong())
            val hash = files.sha256(a)
            var copied = 0L
            files.copy(a, b, hash) { check(it > copied); copied = it }
            check(copied == bytes.size.toLong())
            check(files.list(dir).size == 2 && files.info(b)?.size == bytes.size.toLong())
            check(files.sha256(b) == hash)
            files.delete(a)
            check(files.info(a) == null)
            hash
        },
        sample("本地文件", "错误摘要", "目标内容不变，无临时文件") {
            val dir = it.toOkioPath()
            val dest = dir / "old"
            files.write(dest, "old".encodeToByteArray())
            try { files.copyAsset(assets, name, dest, "invalid"); error("未拒绝错误摘要") }
            catch (_: IllegalArgumentException) { }
            check(files.read(dest).decodeToString() == "old" && files.list(dir).single() == dest)
            "原文件保留"
        },
        sample("Android 兼容", "路径、权限和临时媒体删除", "只查询权限，仅删除 Demo 自建文件") {
            val file = File(it, "sample.mp3").apply { writeText("demo") }
            check(JdcrMediaFileStore(context).delete(android.net.Uri.fromFile(file).toString()) && !file.exists())
            JdcrFileUtils.getExternalFile(context)
            check(JdcrFileUtils.getSystemCameraPath().startsWith(JdcrFileUtils.getExternalStorageDir()))
            "全部文件访问权限 " + JdcrFilePermissionUtils.hasMaxStoragePermission(context)
        }
    )
}

@Composable
internal fun DeviceActions() {
    val context = LocalContext.current
    val store = remember { JdcrMediaFileStore(context) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("选择后 SDK 会尝试持久化访问授权") }
    fun query(block: suspend () -> String) {
        scope.launch {
            status = try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { e.message ?: "读取失败" }
        }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        query { "可识别媒体 " + store.readSelected(uris.map { it.toString() }).size }
    }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) query {
            var count = 0
            val total = store.scanTree(uri.toString(), 32) { batch, _ -> count += batch.size }
            "扫描 $total，分批收到 $count"
        }
    }
    TextButton({ files.launch(arrayOf("video/*", "audio/*", "image/*")) }) { Text("选择媒体并读取元数据") }
    TextButton({ tree.launch(null) }) { Text("选择目录并分批扫描") }
    val rename = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) query {
            withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                val suffix = UUID.randomUUID().toString().replace("-", "")
                val sample = checkNotNull(DocumentsContract.createDocument(resolver, parent,
                    "application/octet-stream", "jdcr-test.$suffix"))
                try {
                    val report = store.renameExtension(uri.toString(), suffix, "tmp$suffix")
                    check(report.renamed == 1 && report.failed == 0) { report.toString() }
                    report.toString()
                } finally {
                    // 重命名后文档 ID 可能改变。仅删除带有本轮随机标识的测试文档。
                    val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                    val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val owned = mutableListOf<android.net.Uri>()
                    checkNotNull(resolver.query(children, columns, null, null, null)).use { cursor ->
                        while (cursor.moveToNext()) {
                            if (cursor.getString(1) in setOf("jdcr-test.$suffix", "jdcr-test.tmp$suffix")) {
                                owned += DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0))
                            }
                        }
                    }
                    if (owned.isEmpty()) owned += sample
                    owned.forEach { check(store.delete(it.toString())) { "测试样本未清除，请检查所选目录" } }
                }
            }
        }
    }
    TextButton({ rename.launch(null) }) { Text("选择空测试目录，创建、改名并删除随机样本") }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) query {
            val temp = File(context.cacheDir, "import-${UUID.randomUUID()}").toOkioPath()
            val io = JdcrFiles()
            try {
                val count = io.importDocument(context.contentResolver, uri, temp)
                "已导入 $count 字节，摘要 ${io.sha256(temp)}"
            } finally {
                withContext(NonCancellable) { if (io.info(temp) != null) io.delete(temp) }
            }
        }
    }
    TextButton({ document.launch(arrayOf("*/*")) }) { Text("导入到缓存、校验并清理") }
    Text(status)
}
