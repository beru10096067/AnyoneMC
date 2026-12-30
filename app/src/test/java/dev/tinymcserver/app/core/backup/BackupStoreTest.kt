package dev.tinymcserver.app.core.backup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Random
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var dir: File
    private lateinit var backups: File
    private lateinit var store: BackupStore
    private val random = Random(1)

    @Before fun setUp() {
        dir = tmp.newFolder("server")
        backups = File(dir, "backups").apply { mkdirs() }
        store = BackupStore(backups, minWaste = 0)
        File(dir, "world/region").mkdirs()
        File(dir, "world/empty").mkdirs()
        File(dir, "world/level.dat").writeText("level 1")
        File(dir, "world/data.json").writeText("{\"a\":1}".repeat(500))
        region("r.0.0.mca", 200)
        region("r.0.1.mca", 100)
        old()
    }

    /** 本物と同じ形の .mca。チャンク1つは 1〜3 区画で、後ろは 0 で埋まる */
    private fun region(name: String, chunks: Int) = RandomAccessFile(File(dir, "world/region/$name"), "rw").use { f ->
        var sector = 2
        repeat(chunks) { i ->
            val body = ByteArray(1000 + random.nextInt(9000)).also { random.nextBytes(it) }
            val sectors = (body.size + 5 + 4095) / 4096
            f.seek(i * 4L); f.writeInt((sector shl 8) or sectors)
            f.seek(4096 + i * 4L); f.writeInt(1000 + i)
            f.seek(sector * 4096L); f.writeInt(body.size + 1); f.write(2); f.write(body)
            sector += sectors
        }
        f.setLength(sector * 4096L)
    }

    /** チャンクを1つ書き換える */
    private fun touch(name: String, chunk: Int) = RandomAccessFile(File(dir, "world/region/$name"), "rw").use { f ->
        f.seek(chunk * 4L)
        val sector = f.readInt() ushr 8
        f.seek(sector * 4096L + 5)
        f.write(ByteArray(900).also { random.nextBytes(it) })
        f.seek(4096 + chunk * 4L); f.writeInt(random.nextInt())
    }

    private fun old() = dir.walkTopDown().filter { it.isFile }.forEach { it.setLastModified(System.currentTimeMillis() - 60_000) }

    private fun backup(name: String): File =
        store.create(dir, listOf(File(dir, "world")), File(backups, name + BackupStore.EXT)).commit()

    private fun files() = File(dir, "world").walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).path to it.readBytes() }

    private fun same(expected: Map<String, ByteArray>) {
        val now = files()
        assertEquals(expected.keys, now.keys)
        expected.forEach { (k, v) -> assertArrayEquals(k, v, now[k]) }
    }

    private fun packs() = File(backups, "store").listFiles().orEmpty().map { it.name }.sorted()

    @Test fun `a restore gives back every byte`() {
        val before = files()
        val a = backup("world_1")
        File(dir, "world/level.dat").writeText("broken")
        File(dir, "world/region/r.0.0.mca").delete()
        File(dir, "world/new.dat").writeText("new")
        BackupArchive.unpack(a, dir)
        same(before)
        assertTrue(File(dir, "world/empty").isDirectory)
    }

    @Test fun `only changed chunks are stored again`() {
        val a = backup("world_1")
        touch("r.0.0.mca", 7)
        val b = backup("world_2")
        val first = store.summary(a)
        val second = store.summary(b)
        assertEquals(first.total, second.total)
        // 変わったチャンク1つ（最大3区画）と、先頭の時刻の表だけ
        assertTrue("${second.added}", second.added in 900..20_000)
        assertTrue(first.added > second.added * 50)
        // 何も変わっていなければ1バイトも増えない
        old()
        backup("world_3")
        assertEquals(0L, store.summary(backup("world_4")).added)
    }

    @Test fun `a change with the same size and an old date is not missed right after a backup`() {
        backup("world_1")
        val f = File(dir, "world/level.dat")
        f.writeText("level 2")
        val now = files()
        val b = backup("world_2")
        f.writeText("x")
        BackupArchive.unpack(b, dir)
        same(now)
    }

    @Test fun `any backup can be deleted without hurting the others`() {
        val states = HashMap<File, Map<String, ByteArray>>()
        repeat(12) { i ->
            states[backup("auto_%02d".format(i))] = files()
            repeat(20) { touch(if (it % 2 == 0) "r.0.0.mca" else "r.0.1.mca", random.nextInt(100)) }
            File(dir, "world/level.dat").writeText("level $i")
        }
        val left = states.keys.sortedBy { it.name }.toMutableList()
        while (left.isNotEmpty()) {
            left.removeAt(random.nextInt(left.size)).delete()
            store.clean()
            left.forEach { BackupArchive.unpack(it, dir); same(states.getValue(it)) }
        }
        assertEquals(emptyList<String>(), packs())
    }

    @Test fun `waste is squeezed out`() {
        backup("auto_1")
        repeat(100) { touch("r.0.0.mca", it); touch("r.0.1.mca", it) }
        repeat(100) { touch("r.0.0.mca", 100 + it) }
        val now = files()
        val b = backup("auto_2")
        fun size() = File(backups, "store").listFiles().orEmpty().sumOf { it.length() }
        val before = size()
        File(backups, "auto_1.snap").delete()
        store.clean()
        assertTrue("$before ${size()}", size() < before * 7 / 10)
        BackupArchive.unpack(b, dir)
        same(now)
    }

    @Test fun `an unreadable list stops the cleaning`() {
        val a = backup("auto_1")
        touch("r.0.0.mca", 1)
        backup("auto_2")
        val bytes = a.readBytes()
        a.writeBytes(bytes.copyOf(bytes.size - 5))
        val before = packs()
        File(backups, "auto_2.snap").delete()
        store.clean()
        assertEquals(before, packs())
        assertThrows(BackupArchive.ArchiveException::class.java) { BackupArchive.unpack(a, dir) }
    }

    @Test fun `damaged data is noticed and the world is left alone`() {
        val a = backup("world_1")
        val pack = File(backups, "store/${packs().single()}")
        RandomAccessFile(pack, "rw").use { it.seek(pack.length() / 2 / 64 * 64); it.write(ByteArray(64)) }
        File(dir, "world/level.dat").writeText("now")
        val now = files()
        assertThrows(BackupArchive.ArchiveException::class.java) { BackupArchive.unpack(a, dir) }
        same(now)
    }

    @Test fun `an aborted backup leaves nothing`() {
        store.create(dir, listOf(File(dir, "world")), File(backups, "world_1.snap")).abort()
        assertEquals(emptyList<File>(), store.list())
        assertEquals(emptyList<String>(), packs())
        assertThrows(IllegalStateException::class.java) {
            store.create(dir, listOf(File(dir, "world")), File(backups, "world_1.snap")) { error("stop") }
        }
        assertEquals(emptyList<String>(), packs())
    }

    @Test fun `the exported zip is an ordinary backup`() {
        val before = files()
        val a = backup("world_1")
        val zip = File(tmp.root, "out.zip")
        zip.outputStream().use { store.exportZip(a, it) }
        File(dir, "world").deleteRecursively()
        BackupArchive.unpack(zip, dir)
        same(before)
        val names = ZipInputStream(zip.inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
        assertTrue("world/empty/" in names)
    }

    @Test fun `the estimate counts changed files only`() {
        val roots = listOf(File(dir, "world"))
        val out = File(backups, "world_9.snap")
        assertEquals(files().values.sumOf { it.size.toLong() }, store.estimate(dir, roots, out))
        backup("world_1")
        assertEquals(0L, store.estimate(dir, roots, out))
        File(dir, "world/level.dat").writeText("12345")
        assertEquals(5L, store.estimate(dir, roots, out))
    }

    @Test fun `old automatic backups are thinned out`() {
        fun at(d: Int, h: Int) = LocalDateTime.of(2026, 12, d, h, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val all = (1..30).flatMap { d -> listOf(9, 12, 18, 21).map { at(d, it) } }
        val keep = AutoBackups.keep(all + Long.MAX_VALUE, ZoneOffset.UTC)
        assertEquals(
            listOf(at(20, 21), at(26, 21), at(27, 21), at(28, 21), at(29, 21), at(30, 12), at(30, 18), at(30, 21), Long.MAX_VALUE),
            keep.sorted(),
        )
        assertEquals(setOf(at(1, 9)), AutoBackups.keep(listOf(at(1, 9)), ZoneOffset.UTC))
    }

    @Test fun `a running server is backed up only after people left`() {
        assertTrue(AutoBackups.due(true, 60_000, 3_600_000))
        assertFalse(AutoBackups.due(false, 60_000, 3_600_000))
        assertFalse(AutoBackups.due(true, 59_000, 3_600_000))
        assertFalse(AutoBackups.due(true, 60_000, 3_599_000))
    }
}
