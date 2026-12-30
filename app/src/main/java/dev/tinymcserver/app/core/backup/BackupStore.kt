package dev.tinymcserver.app.core.backup

import dev.tinymcserver.app.core.util.replaceTo
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.BitSet
import java.util.Locale
import java.util.TreeSet
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 差分バックアップの入れ物。java.io だけを使う（テストしやすくするため）。
 *
 * 1回分は、ファイルの一覧（backups/〇〇.snap）と、その回に新しく増えた中身（backups/store/番号.pack）に分かれる。
 * ファイルを小さな「かけら」に切り、前の回と同じかけらは前の .pack を指すだけにする。ワールドの .mca はチャンクの境目で切る。
 * どの .snap も1つで全部の一覧を持つので、古い回を消しても他の回はそのまま戻せる。
 */
class BackupStore(private val backups: File, private val minWaste: Long = 16L shl 20) {

    private val packs = File(backups, "store")

    class Summary(val createdAt: Long, val total: Long, val added: Long, val files: Int)

    /** ファイル1つ。[pieces] は [RECORD] バイトずつの並び。フォルダでは null */
    class Entry(val path: String, val size: Long, val modified: Long, val pieces: ByteArray?) {
        val isDirectory get() = pieces == null
    }

    /** 書き終えたが、まだ正式には残していない1回分 */
    inner class Pending internal constructor(
        private val out: File,
        private val snap: File,
        private val pack: File?,
        val summary: Summary,
    ) {
        /** 中身を先に置く。途中で落ちても、一覧だけが残ることはない */
        fun commit(): File {
            pack?.let { it.replaceTo(File(packs, it.name.removeSuffix(PART))) }
            snap.replaceTo(out)
            return out
        }

        fun abort() {
            snap.delete()
            pack?.delete()
        }
    }

    fun list(): List<File> = backups.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(EXT) }

    class DamagedException(path: String, cause: Throwable) : IOException(path, cause)

    // ---------------- 作る ----------------

    fun create(dir: File, roots: List<File>, out: File, onFile: (String) -> Unit = {}): Pending {
        if (roots.isEmpty()) throw BackupArchive.ArchiveException(BackupArchive.Reason.NO_WORLD)
        packs.mkdirs()
        leftovers().forEach { it.delete() }
        val startedAt = System.currentTimeMillis()
        val known = previous(out)
        val snap = File(backups, out.name + PART)
        val number = nextPack()
        val packFile = File(packs, name(number) + PART)
        val writer = PackWriter(packFile, number)
        val entries = ArrayList<Entry>()
        try {
            writer.use {
                roots.sortedBy { it.name }.forEach { walk(dir, it, known, writer, entries, onFile) }
            }
            val total = entries.sumOf { it.size }
            val files = entries.count { !it.isDirectory }
            if (writer.size == 0L) packFile.delete()
            val summary = Summary(startedAt, total, writer.size, files)
            write(snap, summary) { sink -> entries.forEach(sink) }
            return Pending(out, snap, packFile.takeIf { writer.size > 0 }, summary)
        } catch (e: Throwable) {
            snap.delete()
            packFile.delete()
            throw e
        }
    }

    /** いま作ると増える量の上限。変わったファイルの大きさの合計 */
    fun estimate(dir: File, roots: List<File>, out: File): Long {
        val known = previous(out)
        return roots.sumOf { r ->
            r.walkTopDown().filter { it.isFile }.sumOf { f -> if (unchanged(f, known[pathOf(dir, f)].orEmpty()) != null) 0L else f.length() }
        }
    }

    private class Known(val entry: Entry, val snapAt: Long)

    /** 比べる相手。一番新しい回と、同じ種類で一番新しい回 */
    private fun previous(out: File): Map<String, List<Known>> {
        val all = list().mapNotNull { f -> runCatching { f to summary(f).createdAt }.getOrNull() }
            .sortedByDescending { it.second }
        val kind = out.name.substringBefore('_')
        val use = listOfNotNull(all.firstOrNull(), all.firstOrNull { it.first.name.substringBefore('_') == kind }).distinct()
        val known = HashMap<String, List<Known>>()
        for ((file, at) in use) {
            // 壊れた一覧は比べる相手にしない。全部を新しく保存し直すだけで済む
            val part = ArrayList<Entry>()
            if (runCatching { read(file) { if (!it.isDirectory) part += it } }.isFailure) continue
            part.forEach { known[it.path] = known[it.path].orEmpty() + Known(it, at) }
        }
        val alive = packs.listFiles().orEmpty().mapTo(HashSet()) { it.name }
        return known.filterValues { list -> list.all { k -> k.entry.packs().all { name(it) in alive } } }
    }

    /** 大きさと更新日時が前の回と同じなら、読まずに済ませる。前の回の直前に変わったものは念のため読む */
    private fun unchanged(f: File, known: List<Known>): Entry? {
        val size = f.length()
        val modified = f.lastModified()
        return known.firstOrNull {
            it.entry.size == size && it.entry.modified == modified && modified < it.snapAt - 2_000
        }?.entry
    }

    private fun walk(
        dir: File, f: File, known: Map<String, List<Known>>, out: PackWriter, entries: MutableList<Entry>, onFile: (String) -> Unit,
    ) {
        val path = pathOf(dir, f)
        if (f.isDirectory) {
            entries += Entry(path, 0, 0, null)
            f.listFiles().orEmpty().sortedBy { it.name }.forEach { walk(dir, it, known, out, entries, onFile) }
            return
        }
        onFile(f.name)
        val before = known[path].orEmpty()
        unchanged(f, before)?.let {
            entries += it
            return
        }
        val modified = f.lastModified()
        val input = try {
            f.inputStream()
        } catch (e: FileNotFoundException) {
            // 動いているサーバーはログの入れ替えなどをする。一覧を取った後に消えたものは飛ばす
            if (!f.exists()) return
            throw e
        }
        val have = HashMap<ByteBuffer, ByteArray>()
        before.forEach { k -> k.entry.records().forEach { r -> have.putIfAbsent(ByteBuffer.wrap(r, 0, HASH), r) } }
        val region = f.extension == "mca" || f.extension == "mcr"
        val cuts = if (region) chunkCuts(f) else LongArray(0)
        val records = ByteArrayOutputStream()
        val buf = ByteArray(PIECE)
        var pos = 0L
        var cut = 0
        input.buffered(1 shl 16).use { ins ->
            while (true) {
                while (cut < cuts.size && cuts[cut] <= pos) cut++
                val want = if (cut < cuts.size) minOf(cuts[cut] - pos, PIECE.toLong()).toInt() else PIECE
                val n = readUpTo(ins, buf, want)
                if (n == 0) break
                val hash = hash(buf, n)
                val record = have.getOrPut(ByteBuffer.wrap(hash)) { out.add(hash, buf, n, region) }
                records.write(record)
                pos += n
            }
        }
        entries += Entry(path, pos, modified, records.toByteArray())
    }

    /** .mca の先頭にある表から、チャンクの始まりと終わりの位置を集める */
    private fun chunkCuts(f: File): LongArray {
        val length = f.length()
        if (length < 8192) return LongArray(0)
        val table = ByteArray(4096)
        runCatching { DataInputStream(f.inputStream()).use { it.readFully(table) } }.onFailure { return LongArray(0) }
        val b = ByteBuffer.wrap(table)
        val cuts = TreeSet<Long>()
        cuts += 4096L
        cuts += 8192L
        repeat(1024) {
            val v = b.int
            val start = (v ushr 8) * 4096L
            val end = start + (v and 0xFF) * 4096L
            if (start >= 8192 && end > start && end <= length) {
                cuts += start
                cuts += end
            }
        }
        return cuts.toLongArray()
    }

    // ---------------- 読む ----------------

    fun summary(snap: File): Summary = DataInputStream(snap.inputStream().buffered()).use { header(it) }

    fun entries(snap: File): List<Entry> = ArrayList<Entry>().also { list -> read(snap) { list += it } }

    /** 中身を取り出す係。開いた .pack を使い回す。かけらを1つずつ照合し、合わなければ [DamagedException] */
    inner class Packs : AutoCloseable {
        private val open = HashMap<Int, RandomAccessFile>()
        private val inflater = Inflater()

        fun copy(entry: Entry, sink: (ByteArray) -> Unit) = entry.records().forEach { r ->
            sink(try { piece(r) } catch (e: IOException) { throw DamagedException(entry.path, e) })
        }

        internal fun piece(r: ByteArray): ByteArray {
            val b = ByteBuffer.wrap(r, HASH, RECORD - HASH)
            val rawLen = b.int
            val storedLen = b.int
            val pack = b.int
            val offset = b.long
            if (rawLen !in 0..PIECE || (storedLen and DEFLATED.inv()) !in 0..rawLen) throw IOException("bad piece")
            val raw = ByteArray(rawLen)
            val n = storedLen and DEFLATED.inv()
            if (n > 0) {
                val file = file(pack)
                file.seek(offset)
                if (storedLen and DEFLATED != 0) {
                    val packed = ByteArray(n).also { file.readFully(it) }
                    inflater.reset()
                    inflater.setInput(packed)
                    var done = 0
                    while (done < rawLen) {
                        val k = try { inflater.inflate(raw, done, rawLen - done) } catch (e: DataFormatException) { throw IOException(e) }
                        if (k == 0) throw IOException("bad piece")
                        done += k
                    }
                } else {
                    file.readFully(raw, 0, n)
                }
            }
            if (!hash(raw, rawLen).contentEquals(r.copyOf(HASH))) throw IOException("piece does not match")
            return raw
        }

        /** 保存してある形のまま読む */
        internal fun stored(r: ByteArray): ByteArray {
            val at = Ref(r)
            val file = file(at.pack)
            file.seek(at.offset)
            return ByteArray(at.length).also { file.readFully(it) }
        }

        private fun file(pack: Int) = open.getOrPut(pack) { RandomAccessFile(File(packs, name(pack)), "r") }

        override fun close() {
            inflater.end()
            open.values.forEach { runCatching { it.close() } }
        }
    }

    /** 普通の zip として書き出す。他のアプリや、この仕組みがない版でも開ける */
    fun exportZip(snap: File, out: OutputStream, onFile: (String) -> Unit = {}) {
        val all = entries(snap)
        ZipOutputStream(out.buffered(1 shl 16)).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)
            Packs().use { p ->
                for (e in all) {
                    zos.putNextEntry(ZipEntry(if (e.isDirectory) e.path + "/" else e.path))
                    if (!e.isDirectory) {
                        onFile(e.path.substringAfterLast('/'))
                        p.copy(e) { zos.write(it) }
                    }
                    zos.closeEntry()
                }
            }
        }
    }

    // ---------------- 片付け ----------------

    /**
     * どの回からも使われていない中身を消す。半分以上が不要になった .pack は、要る分だけを新しい .pack に移す。
     * 読めない一覧が1つでもあれば、何が要るか分からないので何も消さない。
     */
    fun clean() {
        leftovers().forEach { it.delete() }
        val files = packs.listFiles().orEmpty().filter { it.name.endsWith(PACK) }
        if (files.isEmpty()) return
        val snaps = list()
        val used = HashMap<Int, BitSet>()
        val live = HashMap<Int, Long>()
        val uses = HashMap<File, MutableSet<Int>>()
        for (s in snaps) {
            val mine = uses.getOrPut(s) { HashSet() }
            val ok = runCatching {
                read(s) { e ->
                    e.records().forEach { r ->
                        val at = Ref(r)
                        if (at.length > 0) {
                            mine += at.pack
                            val bits = used.getOrPut(at.pack) { BitSet() }
                            val slot = (at.offset / ALIGN).toInt()
                            if (!bits[slot]) {
                                bits.set(slot)
                                live[at.pack] = (live[at.pack] ?: 0L) + aligned(at.length)
                            }
                        }
                    }
                }
            }.isSuccess
            if (!ok) return
        }
        used.clear()
        val thin = ArrayList<File>()
        for (f in files) {
            val keep = live[numberOf(f)] ?: 0L
            if (keep == 0L) f.delete() else if (keep * 2 < f.length()) thin += f
        }
        val need = thin.sumOf { live[numberOf(it)] ?: 0L }
        val waste = thin.sumOf { it.length() } - need
        // 移し替えはスマホの書き込みを増やすので、まとまった量が空くときだけ行う
        if (thin.isEmpty() || waste < maxOf(minWaste, live.values.sum() / 10) || backups.usableSpace < need * 2) return
        val numbers = thin.mapTo(HashSet()) { numberOf(it) }
        compact(snaps.filter { s -> uses.getValue(s).any { it in numbers } }, thin, numbers)
    }

    private fun compact(snaps: List<File>, thin: List<File>, numbers: Set<Int>) {
        val number = nextPack()
        val part = File(packs, name(number) + PART)
        val moved = HashMap<Pair<Int, Long>, Long>()
        val rewritten = ArrayList<Pair<File, File>>()
        try {
            PackWriter(part, number).use { w ->
                Packs().use { p ->
                    for (s in snaps) read(s) { e ->
                        e.records().forEach { r ->
                            val at = Ref(r)
                            if (at.length > 0 && at.pack in numbers) {
                                // 照合してから移す。壊れていれば例外になり、元のまま残る
                                moved.getOrPut(at.pack to at.offset) { p.piece(r); w.copy(p.stored(r)) }
                            }
                        }
                    }
                }
            }
            for (s in snaps) {
                val next = File(backups, s.name + PART)
                rewritten += next to s
                write(next, summary(s)) { sink ->
                    read(s) { e ->
                        e.pieces?.let { move(it, numbers, moved, number) }
                        sink(e)
                    }
                }
            }
            part.replaceTo(File(packs, name(number)))
        } catch (e: Throwable) {
            part.delete()
            rewritten.forEach { it.first.delete() }
            if (e is IOException) return
            throw e
        }
        // ここで落ちても、新旧どちらの .pack も残っているので、どの一覧も読める
        rewritten.forEach { (from, to) ->
            val time = to.lastModified()
            from.replaceTo(to)
            to.setLastModified(time)
        }
        thin.forEach { it.delete() }
    }

    private fun move(pieces: ByteArray, from: Set<Int>, moved: Map<Pair<Int, Long>, Long>, to: Int) {
        val b = ByteBuffer.wrap(pieces)
        for (i in pieces.indices step RECORD) {
            val pack = b.getInt(i + PACK_AT)
            if (pack !in from || b.getInt(i + PACK_AT - 4) and DEFLATED.inv() == 0) continue
            b.putLong(i + PACK_AT + 4, moved.getValue(pack to b.getLong(i + PACK_AT + 4)))
            b.putInt(i + PACK_AT, to)
        }
    }

    // ---------------- 形式 ----------------

    private class Ref(r: ByteArray) {
        private val b = ByteBuffer.wrap(r)
        val length = b.getInt(HASH + 4) and DEFLATED.inv()
        val pack = b.getInt(PACK_AT)
        val offset = b.getLong(PACK_AT + 4)
    }

    private fun Entry.records(): Sequence<ByteArray> {
        val p = pieces ?: return emptySequence()
        return (p.indices step RECORD).asSequence().map { p.copyOfRange(it, it + RECORD) }
    }

    private fun Entry.packs(): Set<Int> = records().map { Ref(it) }.filter { it.length > 0 }.mapTo(HashSet()) { it.pack }

    private inner class PackWriter(file: File, private val number: Int) : AutoCloseable {
        private val raw = FileOutputStream(file)
        private val out = BufferedOutputStream(raw, 1 shl 17)
        private val deflater = Deflater(Deflater.BEST_SPEED)
        private val packed = ByteArray(PIECE)
        var size = 0L
            private set

        /** かけらを足して、その場所を表す記録を返す */
        fun add(hash: ByteArray, buf: ByteArray, n: Int, region: Boolean): ByteArray {
            var length = n
            // チャンクの後ろは4KBの区切りまで 0 で埋まっているので、0 は保存しない
            while (length > 0 && buf[length - 1] == 0.toByte()) length--
            var data = buf
            var flag = 0
            // チャンクはもともと圧縮済み（5バイト目が 3 なら無圧縮）
            if (length > 64 && (!region || buf[4].toInt() == 3)) {
                deflater.reset()
                deflater.setInput(buf, 0, n)
                deflater.finish()
                val k = deflater.deflate(packed, 0, length - length / 10)
                if (deflater.finished()) {
                    data = packed
                    length = k
                    flag = DEFLATED
                }
            }
            val at = if (length > 0) append(data, length) else 0L
            return ByteBuffer.allocate(RECORD).put(hash).putInt(n).putInt(length or flag)
                .putInt(if (length > 0) number else 0).putLong(at).array()
        }

        fun copy(stored: ByteArray): Long = append(stored, stored.size)

        private fun append(data: ByteArray, length: Int): Long {
            val at = size
            out.write(data, 0, length)
            out.write(ZEROS, 0, aligned(length) - length)
            size += aligned(length)
            return at
        }

        override fun close() {
            deflater.end()
            raw.use {
                out.flush()
                it.fd.sync()
            }
        }
    }

    private fun write(file: File, s: Summary, body: ((Entry) -> Unit) -> Unit) {
        FileOutputStream(file).use { raw ->
            val sha = MessageDigest.getInstance("SHA-256")
            val out = BufferedOutputStream(raw, 1 shl 16)
            val signed = DigestOutputStream(out, sha)
            DataOutputStream(signed).apply {
                write(MAGIC)
                writeLong(s.createdAt)
                writeLong(s.total)
                writeLong(s.added)
                writeInt(s.files)
                flush()
            }
            val z = DeflaterOutputStream(signed, Deflater(Deflater.BEST_SPEED), 1 shl 16)
            val d = DataOutputStream(z)
            body { e ->
                val name = e.path.toByteArray()
                d.writeByte(if (e.isDirectory) 1 else 2)
                d.writeInt(name.size)
                d.write(name)
                e.pieces?.let {
                    d.writeLong(e.size)
                    d.writeLong(e.modified)
                    d.writeInt(it.size)
                    d.write(it)
                }
            }
            d.writeByte(0)
            d.flush()
            z.finish()
            out.write(sha.digest())
            out.flush()
            raw.fd.sync()
        }
    }

    private fun header(d: DataInputStream): Summary {
        val magic = ByteArray(MAGIC.size).also { d.readFully(it) }
        if (!magic.contentEquals(MAGIC)) throw IOException("not a backup")
        return Summary(d.readLong(), d.readLong(), d.readLong(), d.readInt())
    }

    /** 最後の照合が合わなければ例外にする。呼ぶ側は、終わるまで中身を信用しない */
    private fun read(file: File, each: (Entry) -> Unit) {
        val body = file.length() - 32
        if (body < MAGIC.size + 28) throw EOFException()
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1 shl 16).use { all ->
            val signed = DigestInputStream(Limited(all, body), sha)
            header(DataInputStream(signed))
            val d = DataInputStream(InflaterInputStream(signed, Inflater(), 1 shl 16).buffered(1 shl 16))
            while (true) {
                val type = d.readByte().toInt()
                if (type == 0) break
                val size = d.readInt()
                if (size !in 1..65_536) throw IOException("bad name")
                val path = String(ByteArray(size).also { d.readFully(it) })
                if (type == 1) {
                    each(Entry(path, 0, 0, null))
                } else {
                    val length = d.readLong()
                    val modified = d.readLong()
                    val n = d.readInt()
                    if (n < 0 || n % RECORD != 0 || n > file.length() * 1100) throw IOException("bad entry")
                    each(Entry(path, length, modified, ByteArray(n).also { d.readFully(it) }))
                }
            }
            val rest = ByteArray(8192)
            while (signed.read(rest) >= 0) Unit
            val expected = ByteArray(32).also { DataInputStream(all).readFully(it) }
            if (!expected.contentEquals(sha.digest())) throw IOException("list does not match")
        }
    }

    private class Limited(private val ins: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int = if (left <= 0) -1 else ins.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            return ins.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }
    }

    private fun leftovers() = (backups.listFiles().orEmpty().filter { it.name.endsWith(EXT + PART) } +
        packs.listFiles().orEmpty().filter { it.name.endsWith(PART) })

    private fun nextPack(): Int = (packs.listFiles().orEmpty().maxOfOrNull { numberOf(it) } ?: 0) + 1

    companion object {
        const val EXT = ".snap"
        private const val PART = ".part"
        private const val PACK = ".pack"
        private const val PIECE = 1 shl 20
        private const val HASH = 12
        private const val RECORD = HASH + 4 + 4 + 4 + 8
        private const val PACK_AT = HASH + 8
        private const val DEFLATED = 1 shl 30
        private const val ALIGN = 64
        private val ZEROS = ByteArray(ALIGN)
        private val MAGIC = "AnyoneMC backup 1\n".toByteArray()

        private fun aligned(n: Int) = (n + ALIGN - 1) / ALIGN * ALIGN
        private fun name(number: Int) = "%08d".format(Locale.ROOT, number) + PACK
        private fun numberOf(f: File) = f.name.substringBefore('.').toIntOrNull() ?: 0
        private fun pathOf(dir: File, f: File) = f.relativeTo(dir).invariantSeparatorsPath

        private fun hash(buf: ByteArray, n: Int): ByteArray =
            MessageDigest.getInstance("SHA-256").apply { update(buf, 0, n) }.digest().copyOf(HASH)

        private fun readUpTo(ins: InputStream, buf: ByteArray, want: Int): Int {
            var n = 0
            while (n < want) {
                val k = ins.read(buf, n, want - n)
                if (k < 0) break
                n += k
            }
            return n
        }
    }
}
