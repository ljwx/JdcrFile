package com.jdcr.jdcrfile.media

import android.database.Cursor
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

class DocumentTreeTest {
    @Test fun missingRootCursorFails() {
        assertThrows(IOException::class.java) {
            runBlocking {
                walkDocumentTree("root", { null }) { _, _, _, _ -> error("unexpected document") }
            }
        }
    }

    @Test fun emptyCursorSucceedsAndCloses() = runBlocking {
        var closed = false
        walkDocumentTree("root", { cursor { closed = true } }) { _, _, _, _ -> error("unexpected document") }
        assertTrue(closed)
    }

    @Test fun cancellationDuringQueryWinsOverMissingCursor() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                walkDocumentTree("root", {
                    cancel()
                    null
                }) { _, _, _, _ -> error("unexpected document") }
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
                }) { id, _, _, _ -> events += "file $id" }
            }
        }
        assertEquals(listOf("query root", "file a.mp3", "close root", "query sub"), events)
    }

    // JVM 宿主测试只模拟遍历用到的 Cursor 接口，不依赖 Android 的 MatrixCursor 实现。
    private fun cursor(vararg rows: Pair<String, String>, close: () -> Unit): Cursor {
        val columns = listOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS,
        )
        var index = -1
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            when (method.name) {
                "getColumnIndexOrThrow" -> columns.indexOf(args[0] as String).also { check(it >= 0) }
                "moveToNext" -> ++index < rows.size
                "getString" -> if (args[0] == 2) rows[index].second else rows[index].first
                "isNull" -> true
                "close" -> close()
                else -> error("Unexpected Cursor call: $method")
            }
        } as Cursor
    }
}
