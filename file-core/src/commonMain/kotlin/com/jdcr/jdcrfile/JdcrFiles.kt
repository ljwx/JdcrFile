package com.jdcr.jdcrfile

import kotlinx.coroutines.*
import okio.*
import kotlin.uuid.Uuid

/** 每次调用打开独立的只读流，由读取方关闭。 */
fun interface JdcrAssets {
    fun open(name: String): Source
}

internal fun assetName(name: String): String {
    require(name.isNotBlank() && '\\' !in name && ':' !in name && '\u0000' !in name)
    require(name.split('/').none { it == "." || it == ".." || it.isBlank() })
    return name
}

/** 路径由宿主授权，所有大文件操作均分块执行。 */
class JdcrFiles(private val fs: FileSystem = FileSystem.SYSTEM) {
    /** 例：files.result { read(path) }。保留操作的 IO 调度，失败不回滚此前已完成的文件操作。 */
    suspend fun <T> result(operation: suspend JdcrFiles.() -> T): Result<T> = try {
        Result.success(operation())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        Result.failure(failure)
    }

    suspend fun list(directory: Path) = withContext(Dispatchers.IO) { fs.list(directory) }
    suspend fun info(path: Path) = withContext(Dispatchers.IO) { fs.metadataOrNull(path) }
    suspend fun delete(path: Path) = withContext(Dispatchers.IO) { fs.delete(path, mustExist = true) }

    suspend fun read(path: Path, limit: Int = 4 * 1024 * 1024) =
        withContext(Dispatchers.IO) { fs.source(path).limited(limit) }

    suspend fun readAsset(assets: JdcrAssets, name: String, limit: Int = 4 * 1024 * 1024) =
        withContext(Dispatchers.IO) { assets.open(assetName(name)).limited(limit) }

    private fun Source.limited(limit: Int) = buffer().use {
        require(limit >= 0 && !it.request(limit + 1L)) { "文件超过读取上限" }
        it.readByteArray()
    }

    suspend fun sha256(path: Path): String = sha256 { fs.source(path) }

    /** Opens the source on IO, closes it on every exit and checks cancellation between chunks. */
    suspend fun sha256(open: () -> Source): String = withContext(Dispatchers.IO) {
        open().use { source ->
            val hash = HashingSink.sha256(blackholeSink())
            hash.use { source.transfer(it) }
            hash.hash.hex()
        }
    }

    suspend fun write(path: Path, bytes: ByteArray) = replace(path, null) { Buffer().write(bytes) }

    suspend fun copy(from: Path, to: Path, sha256: String? = null) =
        copy(from, to, sha256) {}

    suspend fun copy(from: Path, to: Path, sha256: String? = null, progress: suspend (Long) -> Unit) =
        replace(to, sha256, progress) { fs.source(from) }

    suspend fun copyAsset(assets: JdcrAssets, name: String, to: Path, sha256: String? = null) =
        copyAsset(assets, name, to, sha256) {}

    suspend fun copyAsset(
        assets: JdcrAssets, name: String, to: Path, sha256: String? = null,
        progress: suspend (Long) -> Unit,
    ) = replace(to, sha256, progress) { assets.open(assetName(name)) }

    /** 由调用方提供打开方式。成功或失败时都会关闭本次打开的流。 */
    suspend fun importFile(
        to: Path, sha256: String? = null, progress: suspend (Long) -> Unit = {}, open: () -> Source,
    ) = replace(to, sha256, progress, open)

    private suspend fun replace(
        to: Path, expected: String?, progress: suspend (Long) -> Unit = {}, open: () -> Source,
    ) = withContext(Dispatchers.IO) {
        val parent = requireNotNull(to.parent) { "目标文件需要父目录" }
        fs.createDirectories(parent)
        val temp = parent / ".jdcr-${Uuid.random()}.part"
        val sink = fs.sink(temp, mustCreate = true)
        try {
            val hash = HashingSink.sha256(sink)
            val count = hash.use { output -> open().use { it.transfer(output, progress) } }
            require(expected == null || expected.equals(hash.hash.hex(), true)) { "SHA-256 不一致" }
            ensureActive()
            fs.atomicMove(temp, to)
            count
        } catch (failure: Throwable) {
            try {
                fs.delete(temp)
            } catch (cleanup: Exception) {
                if (cleanup is CancellationException && failure is Exception && failure !is CancellationException) {
                    cleanup.addSuppressed(failure)
                    throw cleanup
                }
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    private suspend fun Source.transfer(sink: Sink, progress: suspend (Long) -> Unit = {}): Long {
        val buffer = Buffer()
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = read(buffer, 65536)
            if (count == -1L) return total
            sink.write(buffer, count)
            total += count
            progress(total)
        }
    }
}
