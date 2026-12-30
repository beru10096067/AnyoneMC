package dev.tinymcserver.app.core.storage

import android.content.Context
import dev.tinymcserver.app.core.util.replaceTo
import java.io.File
import java.nio.file.Files

/**
 * サーバー本体を、同じ版のサーバーの間で1つだけ持つ。各サーバーの server.jar はここへの入口（シンボリックリンク）になる。
 * Android はアプリに「ハードリンク」（1つの中身に2つの名前を付ける方法）を許さないため、リンクを使う。
 */
object SharedFiles {

    private fun jars(ctx: Context) = File(ctx.filesDir, "shared/jars")
    private fun runs(ctx: Context) = File(ctx.filesDir, "shared/run")

    /** 配布元が公開している照合用の値を名前にする。値が同じなら中身も同じ */
    fun jar(ctx: Context, algorithm: String, checksum: String): File? {
        if (!Regex("[0-9a-fA-F]{32,}").matches(checksum)) return null
        return File(jars(ctx), "${algorithm.lowercase().replace("-", "")}-${checksum.lowercase()}.jar")
    }

    /** [entry] を [shared] への入口に置き換える。リンクを作れない端末では、ふつうに複製する */
    fun link(shared: File, entry: File) {
        val part = File(entry.parentFile, "${entry.name}.part")
        part.delete()
        try {
            val dir = entry.absoluteFile.parentFile!!.toPath()
            val linked = runCatching {
                // アプリのデータごと別の場所へ移されても切れないよう、相対の道筋にする
                Files.createSymbolicLink(part.toPath(), dir.relativize(shared.absoluteFile.toPath()))
            }.isSuccess && part.isFile
            if (!linked) {
                part.delete()
                shared.copyTo(part, overwrite = true)
            }
            part.replaceTo(entry)
        } finally {
            part.delete()
        }
    }

    /** 共有している本体の名前。共有していなければ null */
    private fun nameOf(ctx: Context, jar: File): String? = runCatching {
        jar.canonicalFile.takeIf { it.parentFile == jars(ctx).canonicalFile }?.name
    }.getOrNull()

    private val starting = HashSet<String>()

    /**
     * 公式と Paper 系の本体は、起動時に中身（1つ約60MB）を取り出す。その置き場所も共有する。
     * 取り出しの途中を別のサーバーが読まないよう、同じ版を同時に起動したときは null を返し、2つ目は自分のフォルダに取り出す。
     */
    fun claimRunDir(ctx: Context, jar: File): File? {
        val name = nameOf(ctx, jar) ?: return null
        synchronized(starting) { if (!starting.add(name)) return null }
        return File(runs(ctx), name).apply { mkdirs() }
    }

    /** 起動が終わったら呼ぶ。以後は読むだけなので、同じ場所を同時に使える */
    fun release(dir: File) {
        synchronized(starting) { starting.remove(dir.name) }
    }

    /** どのサーバーも使わなくなったものを消す。サーバーの一覧が壊れていても消しすぎないよう、フォルダの中を直接見る */
    fun clean(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        val used = Paths.instancesRoot(ctx).listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.name.endsWith(".jar") }.mapNotNullTo(HashSet()) { nameOf(ctx, it) }
        synchronized(starting) { used += starting }
        listOf(jars(ctx), runs(ctx)).flatMap { it.listFiles().orEmpty().toList() }
            // 新しいものは、別のサーバーがちょうど入れているところかもしれない
            .filter { it.name !in used && nowMs - it.lastModified() > 3_600_000 }
            .forEach { it.deleteRecursively() }
    }
}
