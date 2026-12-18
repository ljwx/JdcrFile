package com.jdcr.jdcrfile

import kotlin.test.*
import kotlinx.coroutines.*
import okio.*
import okio.Path.Companion.toOkioPath
import java.nio.file.Files

class FilesTest {
    @Test fun resultDistinguishesMissingMetadataFromReadAndImportFailure() = runBlocking {
        val root = Files.createTempDirectory("jdcr-result").toOkioPath()
        val path = root / "target"
        val files = JdcrFiles()
        try {
            assertNull(files.result { info(path) }.getOrThrow())
            assertIs<IOException>(files.result { read(path) }.exceptionOrNull())
            assertFailsWith<IOException> { files.read(path) }
            assertEquals(1L, files.result { write(path, byteArrayOf(1)) }.getOrThrow())
            val failed = files.result {
                importFile(path, progress = { error("progress failed") }) { Buffer().writeByte(2) }
            }
            assertIs<IllegalStateException>(failed.exceptionOrNull())
            assertContentEquals(byteArrayOf(1), files.result { read(path) }.getOrThrow())
            assertEquals(listOf(path), files.list(root))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }

    @Test fun resultDoesNotSwallowCancellationOrFatalFailure() = runBlocking {
        val files = JdcrFiles()
        assertFailsWith<CancellationException> {
            files.result { sha256 { throw CancellationException("cancel") } }
        }
        assertFailsWith<AssertionError> {
            files.result { sha256 { throw AssertionError("fatal") } }
        }
        Unit
    }


    @Test fun cleanupFailurePreservesOriginalErrorAndCancellation() = runBlocking {
        // 协程调试模式可能重建异常堆栈，把原始异常保留在 cause 中。
        fun cleanupError(error: Throwable) = generateSequence(error) { it.cause }
            .flatMap { it.suppressedExceptions }
            .single()
        val root = Files.createTempDirectory("jdcr-cleanup").toOkioPath()
        val target = root / "out"
        val files = JdcrFiles(object : ForwardingFileSystem(FileSystem.SYSTEM) {
            override fun delete(path: Path, mustExist: Boolean) {
                throw IOException("cleanup failed")
            }
        })
        try {
            assertEquals(1L, files.write(target, byteArrayOf(1)))
            val failure = assertFailsWith<IllegalArgumentException> {
                files.importFile(target, sha256 = "bad") { Buffer().writeByte(2) }
            }
            assertIs<IOException>(cleanupError(failure))
            val cancelled = assertFailsWith<CancellationException> {
                files.importFile(target, progress = { throw CancellationException("stop") }) {
                    Buffer().writeByte(3)
                }
            }
            assertIs<IOException>(cleanupError(cancelled))
            assertContentEquals(byteArrayOf(1), files.read(target))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }

    @Test fun progressFailureDoesNotCommit() = runBlocking {
        val root = Files.createTempDirectory("progress").toOkioPath()
        val target = root / "out"
        val files = JdcrFiles()
        try {
            val progress = mutableListOf<Long>()
            files.importFile(target, progress = { progress.add(it) }) { Buffer().write(ByteArray(150000)) }
            assertEquals(listOf(65536L, 131072L, 150000L), progress)
            assertFailsWith<IllegalStateException> {
                files.copyAsset(JdcrAssets { Buffer().writeUtf8("new") }, "name", target) { error("stop") }
            }
            assertEquals(150000L, files.info(target)?.size)
            assertEquals(listOf(target), files.list(root))
        } finally { FileSystem.SYSTEM.deleteRecursively(root) }
    }

    @Test fun roundTrip() = runBlocking {
        val root = Files.createTempDirectory("jdcr").toOkioPath()
        val a = root / "a"
        val b = root / "b"
        val files = JdcrFiles()
        try {
            val source = JdcrAssets { Buffer().writeUtf8("abc") }
            files.copyAsset(source, "data/a", a)
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", files.sha256(a))
            assertEquals(3L, files.copy(a, b, files.sha256(a)))
            assertFailsWith<IllegalArgumentException> { files.read(a, 2) }
            assertFailsWith<IllegalArgumentException> { files.readAsset(source, "../a") }
            files.write(b, byteArrayOf(42))
            assertFailsWith<IllegalArgumentException> { files.copy(a, b, "invalid") }
            assertContentEquals(byteArrayOf(42), files.read(b))
            assertEquals(2, files.list(root).size)
            files.delete(b)
            assertNull(files.info(b))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }

    @Test fun moveFailureAfterFullWriteKeepsOldFileAndRemovesPartial() = runBlocking {
        val root = Files.createTempDirectory("jdcr-move").toOkioPath()
        val target = root / "a"
        val files = JdcrFiles(object : ForwardingFileSystem(FileSystem.SYSTEM) {
            override fun atomicMove(source: Path, target: Path) {
                throw IOException("无法替换")
            }
        })
        try {
            JdcrFiles().write(target, byteArrayOf(7))
            assertIs<IOException>(files.result { write(target, byteArrayOf(9)) }.exceptionOrNull())
            assertContentEquals(byteArrayOf(7), files.read(target))
            assertEquals(listOf(target), files.list(root))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }

    @Test fun cancelCopyPreservesDestination() = runBlocking {
        val root = Files.createTempDirectory("jdcr-cancel").toOkioPath()
        val target = root / "original"
        val files = JdcrFiles()
        val read = CompletableDeferred<Unit>()
        val resume = java.util.concurrent.CountDownLatch(1)
        var closed = false
        val assets = JdcrAssets {
            object : ForwardingSource(Buffer().write(ByteArray(100000))) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    read.complete(Unit)
                    check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    return super.read(sink, byteCount)
                }

                override fun close() {
                    closed = true
                    super.close()
                }
            }
        }
        try {
            files.write(target, byteArrayOf(1))
            val job = launch { files.copyAsset(assets, "sample", target) }
            withTimeout(5000) { read.await() }
            job.cancel()
            resume.countDown()
            job.join()
            assertTrue(closed)
            assertContentEquals(byteArrayOf(1), files.read(target))
            assertEquals(listOf(target), files.list(root))
        } finally {
            resume.countDown()
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }
}
