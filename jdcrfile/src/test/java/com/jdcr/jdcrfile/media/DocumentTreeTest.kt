package com.jdcr.jdcrfile.media

import android.database.Cursor
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

class DocumentTreeTest {
    @Test fun missingRootCursorFails() {
        assertThrows(IOException::class.java) {
            runBlocking {
                walkDocumentTree("root", { null }) { error("unexpected document") }
            }
        }
    }

    @Test fun emptyCursorSucceedsAndCloses() = runBlocking {
        var closed = false
        walkDocumentTree("root", { cursor { closed = true } }) { error("unexpected document") }
        assertTrue(closed)
    }

    @Test fun cancellationDuringQueryWinsOverMissingCursor() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                walkDocumentTree("root", {
                    cancel()
                    null
                }) { error("unexpected document") }
            }
        }
    }

    @Test fun missingSubdirectoryStopsAfterDeliveredFiles() {
        val events = mutableListOf<String>()
        assertThrows(IOException::class.java) {
            runBlocking {
                walkDocumentTree("root", { id ->
                    events += "query $id"
                    if (id == "root") {
                        cursor(
                            "a.mp3" to "audio/mpeg",
                            "sub" to Document.MIME_TYPE_DIR,
                            "later" to Document.MIME_TYPE_DIR,
                        ) { events += "close root" }
                    } else null
                }) { events += "file ${it.id}" }
            }
        }
        assertEquals(listOf("query root", "file a.mp3", "close root", "query sub"), events)
    }

    @Test fun thousandCompleteRowsRequireOneDirectoryQueryAndNoPerFileLookups() = runBlocking {
        val rows = Array(1000) { "$it.mp4" to "video/mp4" }
        var directoryQueries = 0
        var files = 0
        walkDocumentTree("root", {
            directoryQueries++
            cursor(*rows, includeSizeAndDate = true) {}
        }) { document ->
            val info = requireNotNull(resolveMediaInfo(
                document, "unused",
                queryFile = { error("unexpected per-file query") },
                queryType = { error("unexpected type lookup") },
            ))
            assertEquals("$files.mp4", info.name)
            assertEquals(0L, info.size)
            assertEquals(123L, info.modifiedAt)
            assertEquals(JdcrMediaFileType.VIDEO, info.format.type)
            files++
        }
        assertEquals(1000, files)
        assertEquals(1, directoryQueries)
    }

    @Test fun missingColumnsShareOneQueryAndKeepKnownValues() = runBlocking {
        var fileQueries = 0
        var fileClosed = false
        walkDocumentTree("root", { cursor("audio.mp3" to "audio/mpeg") {} }) { document ->
            val info = requireNotNull(resolveMediaInfo(
                document, "unused",
                queryFile = {
                    fileQueries++
                    cursor("renamed" to "text/plain", includeSizeAndDate = true) { fileClosed = true }
                },
                queryType = { error("known type") },
            ))
            assertEquals("audio.mp3", info.name)
            assertEquals("audio/mpeg", info.format.mime)
            assertEquals(123L, info.modifiedAt)
        }
        assertEquals(1, fileQueries)
        assertTrue(fileClosed)
    }

    @Test fun genericTypeChecksResolverThenFallsBackToSuffixWithoutQueryingKnownColumns() {
        val document = DocumentRow("a", "a.mp4", "application/octet-stream", 0, 80, 10)
        val info = resolveMediaInfo(document, "unused", { error("known columns") }, { "audio/aac" })
        assertEquals(JdcrMediaFileType.AUDIO, info?.format?.type)
        val fromSuffix = resolveMediaInfo(document, "unused", { error("known columns") }, { null })
        assertEquals(JdcrMediaFileType.VIDEO, fromSuffix?.format?.type)
        val text = document.copy(mimeType = "text/plain", size = null)
        assertNull(resolveMediaInfo(text, "unused", { error("non-media") }, { error("known type") }))
    }

    @Test fun selectedDocumentAndIncompleteRowReadMissingNameAndMetadata() {
        val row = DocumentRow("id", null, null, 0, 5, null)
        for (document in listOf(null, row)) {
            val info = requireNotNull(resolveMediaInfo(
                document, "unused",
                queryFile = { cursor("photo.jpg" to "image/jpeg", includeSizeAndDate = true) {} },
                queryType = { null },
            ))
            assertEquals("photo.jpg", info.name)
            assertEquals(123L, info.modifiedAt)
            assertEquals(document?.size ?: 0L, info.size)
            assertEquals(JdcrMediaFileType.IMAGE, info.format.type)
        }
    }

    @Test fun renameProgressReportsFinalCountOnce() = runBlocking {
        val expected = mapOf(
            0 to listOf(0), 49 to listOf(49), 50 to listOf(50),
            51 to listOf(50, 51), 100 to listOf(50, 100),
        )
        for ((count, sequence) in expected) {
            val events = mutableListOf<Int>()
            val progress = RenameProgress { events += it }
            repeat(count) { progress.advance() }
            progress.finish()
            assertEquals(sequence, events)
            assertEquals(count, progress.inspected)
        }
    }

    // JVM 测试只模拟遍历和单文件查询实际用到的 Cursor 接口。
    private fun cursor(
        vararg rows: Pair<String, String>,
        includeSizeAndDate: Boolean = false,
        close: () -> Unit,
    ): Cursor {
        val columns = mutableListOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS,
        )
        if (includeSizeAndDate) {
            columns += Document.COLUMN_SIZE
            columns += Document.COLUMN_LAST_MODIFIED
        }
        var index = -1
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            when (method.name) {
                "getColumnIndexOrThrow" -> columns.indexOf(args[0] as String).also { check(it >= 0) }
                "getColumnIndex" -> columns.indexOf(args[0] as String)
                "moveToFirst" -> rows.isNotEmpty().also { index = 0 }
                "moveToNext" -> ++index < rows.size
                "getString" -> if (args[0] == 2) rows[index].second else rows[index].first
                "getLong" -> if (args[0] == 4) 0L else 123L
                "isNull" -> args[0] == 3
                "close" -> close()
                else -> error("Unexpected Cursor call: $method")
            }
        } as Cursor
    }
}
