package dev.tinymcserver.app.core.backup

import android.content.Context
import android.net.Uri
import dev.tinymcserver.app.core.datapack.Datapacks
import dev.tinymcserver.app.core.i18n.t
import dev.tinymcserver.app.core.model.InstanceState
import dev.tinymcserver.app.core.model.ServerInstance
import dev.tinymcserver.app.core.server.ServerManager
import dev.tinymcserver.app.core.storage.Paths
import dev.tinymcserver.app.core.util.replaceTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 实例备份 / 恢复。新しく作るものは差分（[BackupStore]）、取り込んだものと beta13 以前に作ったものは zip。
 * 一覧には両方が並び、どちらも同じように戻せる。
 */
object BackupManager {

    /** 差分は中身を分け合うので、作る・消す・書き出すを同じサーバーで同時に行わない */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lock(id: String) = locks.getOrPut(id) { Mutex() }

    private fun store(ctx: Context, id: String) = BackupStore(Paths.backupsDir(ctx, id))

    /**
     * 备份实例（排除 backups 自身），仅世界 或 全量。
     * 运行中：先暂停自动保存并把世界完整写盘再打包，结束后恢复自动保存；
     * 已停止：打包期间禁止启动。
     */
    suspend fun backup(
        ctx: Context,
        inst: ServerInstance,
        worldOnly: Boolean,
        onFile: (String) -> Unit = {},
    ): File {
        val controller = ServerManager.controller(ctx, inst)
        controller.cancelAutoBackup()
        return create(ctx, inst, if (worldOnly) "world" else "full", onFile, guard = { block ->
            if (controller.state.value.state == InstanceState.RUNNING) {
                controller.withSavingPaused(block)
            } else {
                controller.withMaintenance(block)
            }
        })!!
    }

    /** @param allow 増える量の見込みと空き容量（バイト）を渡す。false なら作らずに null を返す */
    internal suspend fun create(
        ctx: Context,
        inst: ServerInstance,
        kind: String,
        onFile: (String) -> Unit = {},
        guard: suspend (suspend () -> Unit) -> Unit,
        allow: (Long, Long) -> Boolean = { _, _ -> true },
    ): File? = withContext(Dispatchers.IO) {
        val dir = Paths.instanceDir(ctx, inst.id)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(Paths.backupsDir(ctx, inst.id), "${kind}_$stamp${BackupStore.EXT}")
        lock(inst.id).withLock {
            val store = store(ctx, inst.id)
            var pending: BackupStore.Pending? = null
            try {
                guard {
                    val roots = if (kind == "full") {
                        BackupArchive.fullRoots(dir)
                    } else {
                        BackupArchive.worldRoots(dir, Datapacks.levelName(ctx, inst.id))
                    }
                    if (allow(store.estimate(dir, roots, out), dir.usableSpace)) {
                        pending = explained {
                            store.create(dir, roots, out) {
                                ensureActive()
                                onFile(it)
                            }
                        }
                    }
                }
                pending?.commit()
            } catch (e: Throwable) {
                pending?.abort()
                throw e
            }
        }
    }

    fun list(ctx: Context, id: String): List<File> =
        Paths.backupsDir(ctx, id).listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".zip") || it.name.endsWith(BackupStore.EXT)) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun kind(file: File): String = file.name.substringBefore('_')

    /** 一覧に出す名前。「自動 12/30 18:05」のように、種類と日時だけにする */
    fun label(file: File): String {
        val at = info(file)?.createdAt ?: return file.name
        val name = when (kind(file)) {
            AutoBackups.KIND -> t("自动")
            "full" -> t("全量备份")
            else -> t("仅世界")
        }
        return "$name  ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(at))}"
    }

    /** 差分バックアップの大きさなど。zip と読めないファイルでは null */
    fun info(file: File): BackupStore.Summary? =
        if (file.name.endsWith(".zip")) null else runCatching { BackupStore(file.parentFile!!).summary(file) }.getOrNull()

    /** 外部（以前のアプリや別の端末）で書き出したバックアップを、このサーバーの一覧へ取り込む。復元はしない */
    suspend fun import(ctx: Context, id: String, uri: Uri): File = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(Paths.backupsDir(ctx, id), "imported_$stamp.zip")
        val part = File(out.parentFile, "${out.name}.part")
        try {
            val input = ctx.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
            input.use { i -> part.outputStream().use { i.copyTo(it) } }
            explained { BackupArchive.check(part) }
            part.replaceTo(out)
            out
        } finally {
            part.delete()
        }
    }

    /** 1つの普通の zip として書き出す。ほかの端末や、以前の版のアプリでも取り込める */
    suspend fun export(ctx: Context, id: String, file: File, uri: Uri, onFile: (String) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            lock(id).withLock {
                val out = ctx.contentResolver.openOutputStream(uri) ?: throw FileNotFoundException(uri.toString())
                out.use {
                    if (file.name.endsWith(".zip")) file.inputStream().use { i -> i.copyTo(it) }
                    else explained { store(ctx, id).exportZip(file, it, onFile) }
                }
            }
        }

    /** 恢复备份；服务端必须已停止，恢复期间禁止启动 */
    suspend fun restore(
        ctx: Context,
        inst: ServerInstance,
        file: File,
        onFile: (String) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        ServerManager.controller(ctx, inst).withMaintenance {
            lock(inst.id).withLock {
                explained { BackupArchive.unpack(file, Paths.instanceDir(ctx, inst.id), onFile) }
            }
        }
    }

    /** 消して、どのバックアップからも使われなくなった中身を片付ける */
    suspend fun delete(ctx: Context, id: String, files: List<File>) = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext
        lock(id).withLock {
            files.forEach { it.delete() }
            store(ctx, id).clean()
        }
    }

    private inline fun <T> explained(block: () -> T): T = try {
        block()
    } catch (e: BackupStore.DamagedException) {
        throw RuntimeException(t("备份包已损坏，现有文件未改动"))
    } catch (e: BackupArchive.ArchiveException) {
        throw RuntimeException(
            when (e.reason) {
                BackupArchive.Reason.NO_WORLD -> t("没有找到世界目录，未生成备份")
                BackupArchive.Reason.BAD_ZIP -> t("备份包已损坏，现有文件未改动")
                BackupArchive.Reason.NO_SPACE -> t("存储空间不足，现有文件未改动")
            }
        )
    }
}
