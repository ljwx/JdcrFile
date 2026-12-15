package com.jdcr.jdcrfile

import kotlin.test.*
import kotlinx.coroutines.*
import okio.*
import okio.Path.Companion.toOkioPath
import java.nio.file.Files

class FilesTest {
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
