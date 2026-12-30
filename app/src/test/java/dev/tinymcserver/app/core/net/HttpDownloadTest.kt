package dev.tinymcserver.app.core.net

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException

class HttpDownloadTest {

    @get:Rule val tmp = TemporaryFolder()
    private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    private val url get() = "http://127.0.0.1:${server.localPort}/f"

    @Before fun up() {
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    s.use {
                        val input = it.getInputStream().bufferedReader()
                        while (!input.readLine().isNullOrEmpty()) Unit
                        it.getOutputStream().write(
                            "HTTP/1.1 200 OK\r\nContent-Length: 3\r\nConnection: close\r\n\r\nnew".toByteArray()
                        )
                    }
                }
            }
        }
    }

    @After fun down() = server.close()

    @Test fun `success replaces the file`() {
        val f = File(tmp.root, "server.jar").apply { writeText("old") }
        Http.download(url, f, expectedSize = 3)
        assertEquals("new", f.readText())
    }

    @Test fun `failure and cancel keep the old file`() {
        val f = File(tmp.root, "server.jar").apply { writeText("old") }
        assertThrows(RuntimeException::class.java) { Http.download(url, f, expectedSize = 99) }
        assertThrows(IllegalStateException::class.java) { Http.download(url, f, verify = { error("hash") }) }
        assertThrows(CancellationException::class.java) { Http.download(url, f, isCancelled = { true }) }
        assertEquals("old", f.readText())
        assertEquals(listOf("server.jar"), tmp.root.list()!!.toList())
    }

    /** 2回に1回、途中で切る。[changed] なら、切れた後に中身が変わる */
    private fun flaky(changed: Boolean): Pair<ServerSocket, MutableList<String>> {
        val body = ByteArray(300_000) { (it * 7).toByte() }
        val ranges = java.util.Collections.synchronizedList(ArrayList<String>())
        val s = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            var n = 0
            while (true) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                runCatching {
                    c.use {
                        val lines = it.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine().orEmpty().ifEmpty { null } }.toList() }
                        fun h(k: String) = lines.firstOrNull { l -> l.startsWith("$k: ", true) }?.substringAfter(": ")
                        val from = h("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                        ranges += h("Range").orEmpty()
                        val tag = if (changed && n > 0) "\"b\"" else "\"a\""
                        val start = if (h("If-Range") == tag) from else 0
                        val data = if (tag == "\"b\"") body.reversedArray() else body
                        val out = it.getOutputStream()
                        val head = if (start > 0) "206 Partial Content\r\nContent-Range: bytes $start-${data.size - 1}/${data.size}" else "200 OK"
                        out.write("HTTP/1.1 $head\r\nETag: $tag\r\nContent-Length: ${data.size - start}\r\nConnection: close\r\n\r\n".toByteArray())
                        val end = if (n++ == 0) 120_000 else data.size
                        out.write(data, start, end - start)
                        out.flush()
                    }
                }
            }
        }
        return s to ranges
    }

    private fun download(s: ServerSocket): ByteArray {
        val f = File(tmp.root, "big.jar")
        s.use { Http.download("http://127.0.0.1:${s.localPort}/f", f, expectedSize = 300_000) }
        assertEquals(listOf("big.jar"), tmp.root.list()!!.toList())
        return f.readBytes()
    }

    @Test fun `a broken download continues where it stopped`() {
        val (s, ranges) = flaky(changed = false)
        assertArrayEquals(ByteArray(300_000) { (it * 7).toByte() }, download(s))
        assertEquals(listOf("", "bytes=120000-"), ranges.toList())
    }

    @Test fun `a file that changed meanwhile is taken from the start`() {
        val (s, _) = flaky(changed = true)
        assertArrayEquals(ByteArray(300_000) { (it * 7).toByte() }.reversedArray(), download(s))
    }
}
