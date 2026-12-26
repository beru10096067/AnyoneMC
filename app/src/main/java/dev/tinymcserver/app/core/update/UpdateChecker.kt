package dev.tinymcserver.app.core.update

import dev.tinymcserver.app.core.net.Http
import dev.tinymcserver.app.core.storage.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 单个 Release 的更新说明 */
data class ReleaseNote(
    /** 去掉前缀 v 的版本号，如 "1.2.1" */
    val version: String,
    /** 原始 tag，如 "v1.2.1" */
    val tag: String,
    /** Release 标题 */
    val title: String,
    /** 更新说明（Markdown 原文） */
    val body: String,
    /** 发布时间（ISO8601） */
    val publishedAt: String,
)

/** Release に付いている APK */
data class ApkAsset(
    val url: String,
    /** バイト数。不明なら 0 */
    val size: Long,
    /** GitHub が公開している SHA-256。無ければ空 */
    val sha256: String,
)

/** 一次更新检查的结果 */
data class UpdateResult(
    val currentVersion: String,
    /** 最新版本（无更新时等于当前版本） */
    val latestVersion: String,
    val hasUpdate: Boolean,
    /** 最新版的 APK（该 Release 挂了 .apk 资源时才有） */
    val apk: ApkAsset?,
    /** Release 页面地址 */
    val pageUrl: String,
    /** 比当前版本新的所有 Release，从新到旧 */
    val releases: List<ReleaseNote>,
)

/**
 * 应用内更新检查：查询 GitHub Release 列表，与当前版本比较，并收集更新日志。
 *
 * 只用公开 API（未认证，每小时 60 次限额，本场景绰绰有余）。
 */
object UpdateChecker {

    /**
     * 更新源，按顺序尝试，第一个成功的即采用：
     * 目前只有 GitHub 官方 API。
     */
    private val SOURCES = listOf(
        "https://api.github.com/repos/beru10096067/AnyoneMC/releases?per_page=20",
    )

    private const val REPO = "https://github.com/beru10096067/AnyoneMC"

    /** 读取已安装应用的 versionName。 */
    fun currentVersion(ctx: android.content.Context): String =
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "0"

    /**
     * 检查更新。
     *
     * @return 始终返回结果对象；[UpdateResult.hasUpdate] 为 false 表示已是最新。
     * @throws Exception 网络失败 / 解析失败 —— 由调用方决定如何提示。
     */
    fun check(currentVersion: String, ctx: android.content.Context? = null): UpdateResult =
        select(fetchReleaseList(ctx), currentVersion)

    /**
     * Release の一覧（GitHub API の JSON）から、入れるべき版を選ぶ。
     * 実験版を使っている人には実験版も知らせ、安定版の人には安定版だけを知らせる。
     */
    internal fun select(json: String, currentVersion: String): UpdateResult {
        val acceptPrerelease = isPrerelease(currentVersion)
        val newer = Json.parseToJsonElement(json).jsonArray.map { it.jsonObject }
            .filter { !it.flag("draft") && (acceptPrerelease || !it.flag("prerelease")) }
            .filter { o -> o.text("tag_name").let { it.isNotEmpty() && isNewer(it, currentVersion) } }
            .sortedWith { a, b -> compareVersions(b.text("tag_name"), a.text("tag_name")) }
        val notes = newer.map { o ->
            val tag = o.text("tag_name")
            ReleaseNote(
                version = tag.trimStart('v', 'V'),
                tag = tag,
                title = o.text("name").ifBlank { tag },
                body = o.text("body"),
                publishedAt = o.text("published_at"),
            )
        }
        return UpdateResult(
            currentVersion = currentVersion,
            latestVersion = notes.firstOrNull()?.version ?: currentVersion,
            hasUpdate = notes.isNotEmpty(),
            apk = newer.firstOrNull()?.let(::pickApk),
            pageUrl = newer.firstOrNull()?.text("html_url")?.ifBlank { null } ?: "$REPO/releases",
            releases = notes,
        )
    }

    /**
     * 依次尝试各个更新源，返回 Release 列表 JSON 文本。
     *
     * 带 ETag 条件请求：若内容没变，服务端返回 304（0 字节），直接复用上次缓存。
     */
    private fun fetchReleaseList(ctx: android.content.Context?): String {
        var last: Throwable? = null
        val cachedBody = ctx?.let { Settings.updateCacheBody(it) }.orEmpty()
        val cachedEtag = ctx?.let { Settings.updateCacheEtag(it) }.orEmpty()

        for (url in SOURCES) {
            try {
                val (body, etag) = Http.getConditional(url, cachedEtag.ifBlank { null })
                if (body != null) {
                    ctx?.let { Settings.saveUpdateCache(it, etag, body) }
                    return body
                }
                // 304：内容未变，用缓存
                if (cachedBody.isNotBlank()) return cachedBody
                // 有 ETag 但没有缓存（异常情况）：无条件再取一次
                val (b2, e2) = Http.getConditional(url, null)
                if (b2 != null) {
                    ctx?.let { Settings.saveUpdateCache(it, e2, b2) }
                    return b2
                }
            } catch (e: Throwable) {
                last = e
            }
        }
        throw last ?: RuntimeException("no update source available")
    }

    /** latest が current より新しいか。「1.0.0-beta3 < 1.0.0-beta10 < 1.0.0」の順に並べる */
    fun isNewer(latest: String, current: String): Boolean = compareVersions(latest, current) > 0

    /** 「1.0.0-beta3」のように「-」が付く版は実験版（公開の手順と同じ決まり） */
    fun isPrerelease(version: String): Boolean = '-' in version.substringBefore('+')

    internal fun compareVersions(a: String, b: String): Int {
        val (coreA, preA) = split(a)
        val (coreB, preB) = split(b)
        for (i in 0 until maxOf(coreA.size, coreB.size)) {
            val c = coreA.getOrElse(i) { 0 }.compareTo(coreB.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        // 「-」以降が無い方（安定版）が新しい
        if (preA.isEmpty() || preB.isEmpty()) return preB.size.coerceAtMost(1) - preA.size.coerceAtMost(1)
        for (i in 0 until minOf(preA.size, preB.size)) {
            val x = preA[i].toLongOrNull()
            val y = preB[i].toLongOrNull()
            val c = if (x != null && y != null) x.compareTo(y) else preA[i].compareTo(preB[i])
            if (c != 0) return c
        }
        return preA.size.compareTo(preB.size)
    }

    /** 数字の部分と、「-」以降を文字と数字に分けたもの（beta10 → beta, 10） */
    private fun split(v: String): Pair<List<Int>, List<String>> {
        val s = v.trim().trimStart('v', 'V').substringBefore('+').lowercase()
        val core = s.substringBefore('-').split('.')
            .map { seg -> seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val pre = Regex("[0-9]+|[a-z]+").findAll(s.substringAfter('-', "")).map { it.value }.toList()
        return core to pre
    }

    private fun pickApk(release: JsonObject): ApkAsset? =
        release["assets"]?.jsonArray?.map { it.jsonObject }
            ?.firstOrNull { it.text("name").endsWith(".apk", ignoreCase = true) }
            ?.takeIf { it.text("browser_download_url").isNotBlank() }
            ?.let { a ->
                ApkAsset(
                    url = a.text("browser_download_url"),
                    size = a["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                    sha256 = a.text("digest").takeIf { it.startsWith("sha256:") }
                        ?.removePrefix("sha256:").orEmpty(),
                )
            }

    private fun JsonObject.text(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.flag(key: String): Boolean =
        this[key]?.jsonPrimitive?.booleanOrNull ?: false
}
