package dev.tinymcserver.app.core.backup

import dev.tinymcserver.app.core.util.replaceTo
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** 备份包的打包与还原（只依赖 java.io，便于单元测试） */
object BackupArchive {

    enum class Reason { NO_WORLD, BAD_ZIP, NO_SPACE }

    class ArchiveException(val reason: Reason) : RuntimeException(reason.name)

    private const val STAGING = ".restore_new"
    private const val OLD = ".restore_old"

    /** 全量备份时跳过的顶层目录：备份自身、临时文件、还原用的中转目录 */
    private val SKIP = setOf("backups", "tmp", STAGING, OLD)

    /** 世界目录：level-name 的三个维度目录，加上其它含 level.dat 的顶层目录（多世界插件） */
    fun worldRoots(dir: File, levelName: String): List<File> {
        val named = listOf(levelName, "${levelName}_nether", "${levelName}_the_end")
            .map { File(dir, it) }
        val others = dir.listFiles().orEmpty()
            .filter { it.name !in SKIP && File(it, "level.dat").isFile }
        return (named + others).filter { it.isDirectory }.distinctBy { it.absolutePath }
    }

    fun fullRoots(dir: File): List<File> =
        dir.listFiles().orEmpty().filter { it.name !in SKIP }

    /** 中身のある zip として開けるか */
    fun check(zip: File) {
        val files = runCatching { ZipFile(zip).use { zf -> zf.entries().asSequence().any { !it.isDirectory } } }
        if (files.getOrDefault(false) != true) throw ArchiveException(Reason.BAD_ZIP)
    }

    class Item(val name: String, val isDirectory: Boolean, val size: Long, val write: (File) -> Unit)

    /** zip でも差分バックアップでも、同じ手順で戻す */
    fun unpack(file: File, dir: File, onFile: (String) -> Unit = {}) {
        if (!file.name.endsWith(BackupStore.EXT)) return unpackZip(file, dir, onFile)
        val store = BackupStore(file.parentFile!!)
        val entries = try {
            store.entries(file)
        } catch (_: IOException) {
            throw ArchiveException(Reason.BAD_ZIP)
        }
        store.Packs().use { packs ->
            unpack(entries.map { e ->
                Item(e.path, e.isDirectory, e.size) { target ->
                    target.outputStream().buffered().use { out ->
                        try {
                            packs.copy(e) { out.write(it) }
                        } catch (_: BackupStore.DamagedException) {
                            throw ArchiveException(Reason.BAD_ZIP)
                        }
                    }
                }
            }, dir, onFile)
        }
    }

    private fun unpackZip(zip: File, dir: File, onFile: (String) -> Unit) {
        val archive = runCatching { ZipFile(zip) }.getOrNull() ?: throw ArchiveException(Reason.BAD_ZIP)
        archive.use { zf ->
            unpack(zf.entries().toList().map { e ->
                Item(e.name, e.isDirectory, e.size.coerceAtLeast(0)) { extract(zf, e, it) }
            }, dir, onFile)
        }
    }

    /**
     * 还原：先完整解压到中转目录，全部成功后才替换现有内容；替换中途失败会退回原状。
     * 替换以「世界目录 / 顶层条目」为单位，备份之后新增的文件不会混进还原后的世界。
     */
    private fun unpack(entries: List<Item>, dir: File, onFile: (String) -> Unit) {
        recover(dir)
        val staging = File(dir, STAGING)
        val old = File(dir, OLD)
        try {
            val units = LinkedHashSet<String>()
            if (entries.none { !it.isDirectory }) throw ArchiveException(Reason.BAD_ZIP)
            if (entries.sumOf { it.size } > dir.usableSpace) throw ArchiveException(Reason.NO_SPACE)
            val worlds = worldDirs(entries.map { it.name })
            val base = staging.canonicalPath + File.separator
            staging.mkdirs()
            for (e in entries) {
                val target = File(staging, e.name)
                if (!target.canonicalPath.startsWith(base)) throw ArchiveException(Reason.BAD_ZIP)
                if (e.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    e.write(target)
                    onFile(target.name)
                }
                unitOf(e, worlds)?.let { units += it }
            }
            // 备份里有主世界、却没有它的下界 / 末地：说明当时还没生成，现有的也要移走
            worlds.forEach { w ->
                listOf("${w}_nether", "${w}_the_end").forEach { if (File(dir, it).isDirectory) units += it }
            }
            swap(dir, staging, old, units)
        } finally {
            staging.deleteRecursively()
        }
        old.deleteRecursively()
    }

    /** ZipFile 自己不校验 CRC，损坏的数据可能被悄悄解出来，这里逐个比对 */
    private fun extract(zf: ZipFile, e: ZipEntry, target: File) {
        val crc = CRC32()
        try {
            CheckedInputStream(zf.getInputStream(e), crc).use { ins ->
                target.outputStream().use { ins.copyTo(it) }
            }
        } catch (_: ZipException) {
            throw ArchiveException(Reason.BAD_ZIP)
        }
        if (e.crc != -1L && e.crc != crc.value) throw ArchiveException(Reason.BAD_ZIP)
    }

    /** 上次还原在替换途中被杀掉时，把移走的原文件放回去 */
    fun recover(dir: File) {
        val old = File(dir, OLD)
        val journal = File(old, JOURNAL)
        if (journal.isFile) {
            rollback(dir, old, journal.readLines().filter { it.isNotEmpty() })
        }
        old.deleteRecursively()
        File(dir, STAGING).deleteRecursively()
    }

    private const val JOURNAL = ".units"

    private fun swap(dir: File, staging: File, old: File, units: Set<String>) {
        old.mkdirs()
        val journal = File(old, JOURNAL)
        journal.writeText("")
        try {
            for (u in units) {
                val current = File(dir, u)
                val backup = File(old, u)
                // 「-」= 原来没有这一项，回滚时直接删掉即可
                journal.appendText((if (current.exists()) "+" else "-") + u + "\n")
                if (current.exists()) {
                    backup.parentFile?.mkdirs()
                    current.replaceTo(backup)
                }
                val fresh = File(staging, u)
                if (fresh.exists()) {
                    current.parentFile?.mkdirs()
                    fresh.replaceTo(current)
                }
            }
            journal.delete()
        } catch (e: Throwable) {
            rollback(dir, old, journal.readLines().filter { it.isNotEmpty() })
            old.deleteRecursively()
            throw e
        }
    }

    private fun rollback(dir: File, old: File, journal: List<String>) {
        journal.asReversed().forEach { line ->
            val unit = line.drop(1)
            val current = File(dir, unit)
            val backup = File(old, unit)
            if (backup.exists()) {
                current.deleteRecursively()
                backup.replaceTo(current)
            } else if (line.startsWith("-")) {
                current.deleteRecursively()
            }
        }
    }

    /** 含 level.dat 的目录；嵌套时只保留最外层 */
    private fun worldDirs(names: List<String>): List<String> {
        val out = ArrayList<String>()
        names.filter { it.endsWith("/level.dat") }
            .map { it.removeSuffix("/level.dat") }
            .sortedBy { it.length }
            .forEach { d -> if (out.none { d.startsWith("$it/") }) out += d }
        return out
    }

    private fun unitOf(e: Item, worlds: List<String>): String? {
        val name = e.name.trimEnd('/')
        worlds.firstOrNull { name == it || name.startsWith("$it/") }?.let { return it }
        val first = name.substringBefore('/')
        // 世界放在子目录里（level-name=worlds/a）：上级目录不能整个替换，否则会误删同级的其它世界
        if (worlds.any { it.startsWith("$first/") }) return if (e.isDirectory) null else name
        return first
    }
}
