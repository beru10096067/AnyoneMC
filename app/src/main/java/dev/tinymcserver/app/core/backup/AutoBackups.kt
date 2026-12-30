package dev.tinymcserver.app.core.backup

import android.content.Context
import dev.tinymcserver.app.core.i18n.t
import dev.tinymcserver.app.core.model.ServerInstance
import dev.tinymcserver.app.core.storage.StorageUsage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields

/** ワールドの自動バックアップ。手動で作ったものには触らない */
object AutoBackups {

    const val KIND = "auto"

    /** これより空きが減るなら作らない。サーバーやほかのアプリの分を残す */
    private const val MIN_FREE = 1L shl 30

    private const val EMPTY_MS = 60_000L
    private const val AGAIN_MS = 3_600_000L

    /** 動いているサーバーで作るか。人がいる間は、保存の一瞬の重さを避けて作らない */
    fun due(played: Boolean, emptyMs: Long, sinceLastMs: Long): Boolean =
        played && emptyMs >= EMPTY_MS && sinceLastMs >= AGAIN_MS

    /**
     * 作って、古い自動バックアップを間引く。[guard] の中で実行している間は、ワールドが書き換わらない。
     * @return コンソールに出す文。何もしなかったときは null
     */
    suspend fun run(ctx: Context, inst: ServerInstance, guard: suspend (suspend () -> Unit) -> Unit): String? {
        var text: String? = null
        val made = BackupManager.create(ctx, inst, KIND, guard = guard, allow = { need, free ->
            (free - need >= MIN_FREE).also { if (!it) text = t("空间不足，已跳过自动备份") }
        }) ?: return text
        val autos = BackupManager.list(ctx, inst.id).filter { BackupManager.kind(it) == KIND }
        val times = autos.associateWith { BackupManager.info(it)?.createdAt ?: Long.MAX_VALUE }
        val keep = keep(times.values.toList(), ZoneId.systemDefault())
        BackupManager.delete(ctx, inst.id, autos.filter { times.getValue(it) !in keep })
        val info = BackupManager.info(made)
        return t("已自动备份世界（新增 %s，全部 %s）", StorageUsage.formatBytes(info?.added ?: 0), StorageUsage.formatBytes(info?.total ?: 0))
    }

    /** 残す回: 新しい3回、最近の5日は1日1回、最近の3週は週1回 */
    internal fun keep(times: List<Long>, zone: ZoneId): Set<Long> {
        val sorted = times.sortedDescending()
        fun day(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        fun week(t: Long) = day(t).let { it.get(IsoFields.WEEK_BASED_YEAR) to it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
        // Long.MAX_VALUE = 読めない一覧。自動では消さない
        val known = sorted.filter { it != Long.MAX_VALUE }
        return (sorted - known.toSet() + known.take(3) + known.distinctBy { day(it) }.take(5) + known.distinctBy { week(it) }.take(3)).toSet()
    }
}
