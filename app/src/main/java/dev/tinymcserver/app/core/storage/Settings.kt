package dev.tinymcserver.app.core.storage

import android.content.Context
import dev.tinymcserver.app.core.util.CryptoUtil

/** 全局设置（SharedPreferences） */
object Settings {

    private const val PREF = "tinymc_settings"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    // 下载镜像（可为空，表示使用默认官方源）
    var mirrorBase: String
        get() = ctxHolder?.let { sp(it).getString("mirror_base", "") } ?: ""
        set(v) { ctxHolder?.let { sp(it).edit().putString("mirror_base", v).apply() } }

    /**
     * GitHub 代理前缀（可为空）。
     * Gale 这类只把 jar 放在 GitHub Releases 的服务端，国内直连常常很慢甚至失败，
     * 填一个代理前缀（如 https://gh-proxy.com/）后会自动套在 GitHub 下载地址前面。
     */
    var ghProxy: String
        get() = ctxHolder?.let { sp(it).getString("gh_proxy", "") } ?: ""
        set(v) { ctxHolder?.let { sp(it).edit().putString("gh_proxy", v).apply() } }

    // RCON 密码：Keystore 加密后存储
    fun setRconPassword(ctx: Context, plain: String) {
        val enc = if (plain.isBlank()) "" else CryptoUtil.encrypt(plain)
        sp(ctx).edit().putString("rcon_pwd", enc).apply()
    }

    fun getRconPassword(ctx: Context): String {
        val enc = sp(ctx).getString("rcon_pwd", "") ?: ""
        if (enc.isBlank()) return ""
        return CryptoUtil.decrypt(enc) ?: ""
    }

    // 是否从系统「最近任务」列表中隐藏本应用
    var hideFromRecents: Boolean
        get() = ctxHolder?.let { sp(it).getBoolean("hide_from_recents", false) } ?: false
        set(v) { ctxHolder?.let { sp(it).edit().putBoolean("hide_from_recents", v).apply() } }

    // 分享 / 复制日志时自动脱敏（默认开）：抹掉玩家 IP、UUID 中段与玩家名
    var sanitizeSharedLogs: Boolean
        get() = ctxHolder?.let { sp(it).getBoolean("sanitize_shared_logs", true) } ?: true
        set(v) { ctxHolder?.let { sp(it).edit().putBoolean("sanitize_shared_logs", v).apply() } }

    // 自動で新しい版を確認する（既定で入）。接続先は AnyoneMC 自身の Releases
    var autoCheckUpdate: Boolean
        get() = ctxHolder?.let { sp(it).getBoolean("auto_check_update", true) } ?: true
        set(v) { ctxHolder?.let { sp(it).edit().putBoolean("auto_check_update", v).apply() } }

    // 「あとで」を押した版と、その時刻。同じ版をすぐには知らせ直さない
    fun snoozeUpdate(ctx: Context, version: String) {
        sp(ctx).edit()
            .putString("update_snoozed", version)
            .putLong("update_snoozed_at", System.currentTimeMillis())
            .apply()
    }

    fun isUpdateSnoozed(ctx: Context, version: String): Boolean =
        sp(ctx).getString("update_snoozed", "") == version &&
            System.currentTimeMillis() - sp(ctx).getLong("update_snoozed_at", 0L) in 0 until UPDATE_SNOOZE_MS

    private const val UPDATE_SNOOZE_MS = 24 * 60 * 60 * 1000L

    // 首次启动的「开始之前」提示是否已确认（确认过就不再显示）
    var noticeAccepted: Boolean
        get() = ctxHolder?.let { sp(it).getBoolean("notice_accepted", false) } ?: false
        set(v) { ctxHolder?.let { sp(it).edit().putBoolean("notice_accepted", v).apply() } }

    // 更新检查的 ETag 缓存（避免重复拉取整份 Release 列表）
    fun updateCacheEtag(ctx: Context): String =
        sp(ctx).getString("update_etag", "") ?: ""

    fun updateCacheBody(ctx: Context): String =
        sp(ctx).getString("update_body", "") ?: ""

    fun saveUpdateCache(ctx: Context, etag: String?, body: String) {
        sp(ctx).edit()
            .putString("update_etag", etag ?: "")
            .putString("update_body", body)
            .apply()
    }

    private var ctxHolder: Context? = null
    fun attach(ctx: Context) { ctxHolder = ctx.applicationContext }
}
