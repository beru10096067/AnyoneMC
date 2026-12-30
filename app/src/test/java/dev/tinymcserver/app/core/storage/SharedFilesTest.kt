package dev.tinymcserver.app.core.storage

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedFilesTest {

    @get:Rule val tmp = TemporaryFolder()

    private val ctx: Context by lazy {
        object : ContextWrapper(null) {
            override fun getFilesDir(): File = tmp.root
        }
    }
    private val sum = "a".repeat(64)
    private fun jar(id: String) = File(Paths.instanceDir(ctx, id), "server.jar")
    private fun shared() = SharedFiles.jar(ctx, "SHA-256", sum)!!.apply {
        parentFile!!.mkdirs()
        if (!exists()) writeText("jar")
    }
    private val later get() = System.currentTimeMillis() + 7_200_000

    @Test fun `two servers use one file`() {
        jar("a").writeText("old")
        listOf("a", "b").forEach { SharedFiles.link(shared(), jar(it)) }
        assertTrue(Files.isSymbolicLink(jar("a").toPath()))
        assertEquals("jar", jar("a").readText())
        assertEquals("jar", jar("b").readText())
        assertEquals(listOf("server.jar"), Paths.instanceDir(ctx, "a").list()!!.toList())
    }

    @Test fun `the link survives a move of the whole data folder`() {
        SharedFiles.link(shared(), jar("a"))
        val moved = File(tmp.root.parentFile, tmp.root.name + "_moved")
        assertTrue(tmp.root.renameTo(moved))
        assertEquals("jar", File(moved, "instances/a/server.jar").readText())
        moved.renameTo(tmp.root)
    }

    @Test fun `the file goes away with the last server`() {
        listOf("a", "b").forEach { SharedFiles.link(shared(), jar(it)) }
        val run = SharedFiles.claimRunDir(ctx, jar("a"))!!
        SharedFiles.release(run)
        Paths.instanceDir(ctx, "a").deleteRecursively()
        SharedFiles.clean(ctx, later)
        assertEquals("jar", jar("b").readText())
        assertTrue(run.isDirectory)
        Paths.instanceDir(ctx, "b").deleteRecursively()
        SharedFiles.clean(ctx, later)
        assertFalse(shared().parentFile!!.list()!!.size > 1)
        assertFalse(run.exists())
    }

    @Test fun `only one server unpacks at a time and own files are not shared`() {
        listOf("a", "b").forEach { SharedFiles.link(shared(), jar(it)) }
        val run = SharedFiles.claimRunDir(ctx, jar("a"))!!
        assertNull(SharedFiles.claimRunDir(ctx, jar("b")))
        SharedFiles.release(run)
        assertNotNull(SharedFiles.claimRunDir(ctx, jar("b")))
        SharedFiles.release(run)
        jar("c").writeText("own")
        assertNull(SharedFiles.claimRunDir(ctx, jar("c")))
        assertNull(SharedFiles.jar(ctx, "SHA-256", ""))
        assertNull(SharedFiles.jar(ctx, "SHA-256", "../../x"))
    }

    @Test fun `old logs are removed and current ones stay`() {
        val dir = tmp.newFolder("srv")
        val now = System.currentTimeMillis()
        fun put(path: String, days: Int, size: Int = 10) = File(dir, path).apply {
            parentFile!!.mkdirs(); writeBytes(ByteArray(size)); setLastModified(now - days * 86_400_000L)
        }
        val stay = listOf(put("logs/latest.log", 90), put("logs/2026-12-20-1.log.gz", 5), put("crash-reports/new.txt", 1), put("server.properties", 400))
        val go = listOf(put("logs/2026-10-01-1.log.gz", 60), put("crash-reports/old.txt", 40), put("hs_err_1.log", 31), put("logs/android-noise.log", 0, 2 shl 20))
        val big = put("logs/debug-1.log.gz", 10, 51 shl 20)
        OldLogs.clean(dir, now)
        stay.forEach { assertTrue(it.path, it.exists()) }
        (go + big).forEach { assertFalse(it.path, it.exists()) }
    }
}
