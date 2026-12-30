package dev.tinymcserver.app.core.runtime

import android.content.Context
import android.system.Os
import dev.tinymcserver.app.core.net.Http
import dev.tinymcserver.app.core.server.ServerInstaller
import dev.tinymcserver.app.core.storage.Paths
import dev.tinymcserver.app.core.util.HashUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import dev.tinymcserver.app.core.i18n.t

/**
 * サーバーを動かす Java（JRE）。APK には入れず、使う版だけを GitHub から取ってアプリ専用の場所に展開する。
 * 書庫はリポジトリの jre/ にある。
 */
object JreManager {

    /** 配っている書庫。大きさと SHA-256 が合わないものは使わない */
    internal class Archive(val major: Int, val size: Long, val sha256: String) {
        val name get() = "jre$major.tar.xz"
    }

    /** Releases のタグ名で、jre/ の下のフォルダ名でもある。公開済みの中身は変えず、作り直したら番号を上げる */
    internal const val SET = "java-1"

    internal val ARCHIVES = listOf(
        Archive(8, 22997040, "63d81286a1cbf26819870d7f86c3fc2328713a92de4b7a2c553dec6a8313a0b0"),
        Archive(17, 24084940, "65723a5d8d3cd39d6139d916b9623f499f97e02b21202e02341dd997d9592953"),
        Archive(21, 26676244, "25b236c767378df0d75053b7bfd86e796b21a034b0978d927edc8abd1410677f"),
        Archive(25, 27205720, "426ae24a12894530336da6c4e37cd6ea6e70e95cc96fa9707ca8571d6e035097"),
    )

    /** 使える Java の版。8 は 1.16.5 以前用（tools/jre8）、17 / 21 / 25 の作り方は tools/jre */
    val MAJORS = ARCHIVES.map { it.major }

    /** 0755 */
    private const val MODE_EXEC = 493

    private const val REPO = "beru10096067/AnyoneMC"

    /** Releases から取れないときは、リポジトリに置いた同じファイルから取る */
    private fun urls(a: Archive) = listOf(
        "https://github.com/$REPO/releases/download/$SET/${a.name}",
        "https://raw.githubusercontent.com/$REPO/main/jre/$SET/${a.name}",
    )

    /** 同じ Java を同時に2回入れない */
    private val installing = Mutex()

    /** ダウンロードする大きさ（MB） */
    fun downloadMb(major: Int): Long = (ARCHIVES.firstOrNull { it.major == major }?.size ?: 0L) / 1_000_000

    fun isInstalled(ctx: Context, major: Int): Boolean = Paths.jreJava(ctx, major).exists()

    /**
     * 启动前自愈：若 bin/java 不可执行（例如被 copy 丢失执行位），重新 chmod。
     * @return 是否可用
     */
    fun ensureExecutable(ctx: Context, major: Int): Boolean {
        val home = Paths.jreHome(ctx, major)
        val java = Paths.jreJava(ctx, major)
        if (!java.exists()) return false
        if (java.canExecute()) return true
        chmodAll(home)
        return java.canExecute()
    }

    /** 已安装 JRE 的版本描述（读取 release 文件） */
    fun versionLabel(ctx: Context, major: Int): String {
        val rel = File(Paths.jreHome(ctx, major), "release")
        if (rel.exists()) {
            rel.readText().lineSequence().firstOrNull { it.startsWith("JAVA_VERSION") }
                ?.let { return it.substringAfter('"').substringBefore('"') }
        }
        return "JRE $major"
    }

    /** 已安装 JRE 的占用空间 */
    fun installedSize(ctx: Context, major: Int): Long {
        val home = Paths.jreHome(ctx, major)
        if (!home.exists()) return 0
        var total = 0L
        home.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }

    /**
     * ダウンロードして展開する。入っていれば何もしない。
     * @param again 入っていても入れ直す。新しい方が用意できるまで、今のものは消さない
     */
    suspend fun install(
        ctx: Context,
        major: Int,
        again: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        installing.withLock {
            if (!again && isInstalled(ctx, major)) return@withLock
            val archive = ARCHIVES.firstOrNull { it.major == major }
                ?: throw RuntimeException(t("没有 JRE %s", major))
            val file = File(ctx.cacheDir, archive.name)
            val staging = File(ctx.cacheDir, "jre_install_$major")
            staging.deleteRecursively()
            staging.mkdirs()
            try {
                download(archive, file, isCancelled, onProgress)
                extract(file, staging, isCancelled) { p -> onProgress(0.7f + p * 0.3f, t("解压 JRE %s…", major)) }
                val home = Paths.jreHome(ctx, major)
                home.deleteRecursively()
                home.parentFile?.mkdirs()
                if (!staging.renameTo(home)) {
                    try {
                        staging.copyRecursively(home, overwrite = true)
                    } catch (e: Exception) {
                        home.deleteRecursively()
                        throw e
                    }
                }
                // copyRecursively は実行の許可を引き継がないので、最後の場所で付ける
                chmodAll(home)
            } finally {
                file.delete()
                staging.deleteRecursively()
            }
        }
    }

    private fun download(
        a: Archive,
        dest: File,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit,
    ) {
        var last: Exception? = null
        for (url in urls(a)) {
            var shown = -PROGRESS_STEP
            try {
                return Http.download(
                    ServerInstaller.withMirror(url), dest, isCancelled, expectedSize = a.size,
                    verify = {
                        if (HashUtil.verify(it, a.sha256, "SHA-256") != true) {
                            throw RuntimeException(t("JRE %s 文件校验失败，已删除，请重试", a.major))
                        }
                    },
                ) { read, _ ->
                    if (read - shown >= PROGRESS_STEP) {
                        shown = read
                        onProgress(
                            read.toFloat() / a.size * 0.7f,
                            t("下载 JRE %s：%sMB / %s", a.major, read / 1_000_000, "${a.size / 1_000_000}MB"),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last!!
    }

    private const val PROGRESS_STEP = 500_000L

    /** 展開する。onProgress は読み終えた割合 */
    internal fun extract(file: File, dest: File, isCancelled: () -> Boolean, onProgress: (Float) -> Unit) {
        val size = file.length().coerceAtLeast(1)
        val counted = object : FilterInputStream(file.inputStream()) {
            var done = 0L
            var shown = 0L
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
                if (isCancelled()) throw CancellationException(t("下载已取消"))
                if (it > 0) done += it
                if (done - shown >= PROGRESS_STEP) {
                    shown = done
                    onProgress(done.toFloat() / size)
                }
            }
        }
        extractTarXz(counted, dest)
    }

    /** 给 bin/ 下所有文件与关键本地工具设置 0755（用 Os.chmod，比 File.setExecutable 可靠） */
    fun chmodAll(home: File) {
        // 目录也需要执行(搜索)权限
        runCatching { Os.chmod(home.absolutePath, MODE_EXEC) }
        val bin = File(home, "bin")
        if (bin.isDirectory) {
            runCatching { Os.chmod(bin.absolutePath, MODE_EXEC) }
            bin.listFiles()?.forEach { chmod(it) }
        }
        listOf("lib/jexec", "lib/jspawnhelper").forEach { chmod(File(home, it)) }
    }

    private fun chmod(f: File) {
        if (!f.exists()) return
        runCatching { Os.chmod(f.absolutePath, MODE_EXEC) }
    }

    private fun extractTarXz(input: InputStream, dest: File) {
        BufferedInputStream(input, 1 shl 16).use { bis ->
            XZInputStream(bis).use { xz ->
                TarArchiveInputStream(xz).use { tar ->
                    var entry = tar.nextEntry
                    while (entry != null) {
                        val name = entry.name.removePrefix("./")
                        if (name.isNotBlank()) {
                            val out = File(dest, name)
                            when {
                                entry.isDirectory -> out.mkdirs()
                                entry.isSymbolicLink -> {
                                    runCatching {
                                        out.parentFile?.mkdirs()
                                        out.delete()
                                        Os.symlink(entry.linkName, out.absolutePath)
                                    }
                                }
                                else -> {
                                    out.parentFile?.mkdirs()
                                    FileOutputStream(out).use { fo -> tar.copyTo(fo) }
                                }
                            }
                        }
                        entry = tar.nextEntry
                    }
                }
            }
        }
    }
}
