package dev.tinymcserver.app.core.net

import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import dev.tinymcserver.app.core.i18n.t
import dev.tinymcserver.app.core.util.replaceTo

/** 统一网络访问（含下载与进度回调） */
object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** 大きいファイル用。電波が切れたことに早く気づけるよう、待つ時間を短くする */
    private val downloads: OkHttpClient by lazy { client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build() }

    /** PaperMC 等平台要求 API 客户端提供可识别的 User-Agent。 */
    private const val UA = "AnyoneMC/1.0 (+https://github.com/beru10096067/AnyoneMC)"

    /** HTTP 状态码异常；[retriable] = true 表示值得重试（429 / 5xx）。 */
    class HttpException(val code: Int, val retriable: Boolean, message: String) :
        RuntimeException(message)

    /**
     * GET 文本，失败时**自动重试**。
     *
     * 会重试：连接 / DNS / 超时等网络异常，以及 429、5xx（服务端暂时性错误）。
     * 不重试：其余 4xx —— 请求本身有问题，重试没意义。
     * 退避：300ms → 600ms → 1200ms …
     *
     * @param attempts 总尝试次数（默认 3：首次 + 最多 2 次重试）
     */
    fun get(url: String, attempts: Int = 3): String {
        var last: Throwable? = null
        for (i in 1..attempts) {
            try {
                return getOnce(url)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                last = e
                if (e is HttpException && !e.retriable) throw e
                if (i < attempts) runCatching { Thread.sleep(300L shl (i - 1)) }
            }
        }
        throw last ?: RuntimeException("GET failed: $url")
    }

    /**
     * 条件 GET：带上 [etag] 作为 If-None-Match。
     *
     * @return (body, etag)：命中缓存（304）时 body 为 null；否则 body 为响应正文、etag 为响应头。
     * @throws HttpException 状态码异常（429 / 5xx 标记为可重试）
     */
    fun getConditional(url: String, etag: String?, timeoutSec: Long = 12L): Pair<String?, String?> {
        val c = client.newBuilder()
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .build()
        val b = Request.Builder().url(url).header("User-Agent", UA)
        if (!etag.isNullOrBlank()) b.header("If-None-Match", etag)
        c.newCall(b.build()).execute().use { r ->
            return when {
                r.code == 304 -> null to etag
                r.isSuccessful -> (r.body?.string() ?: "") to r.header("ETag")
                else -> throw HttpException(
                    r.code,
                    r.code == 429 || r.code in 500..599,
                    "HTTP ${r.code} @ $url",
                )
            }
        }
    }

    private fun getOnce(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) {
                val retriable = r.code == 429 || r.code in 500..599
                throw HttpException(r.code, retriable, "HTTP ${r.code} @ $url")
            }
            return r.body?.string() ?: ""
        }
    }

    /**
     * 下载到文件：先写到同目录的 `.part`，长度与 [verify] 都通过后才替换 [dest]。
     * 任何一步失败或取消都只删除 `.part`，已有的 [dest] 原样保留。
     * 途中で切れたときは、続きから取り直す。配布元のファイルが変わっていれば最初から。
     * @param isCancelled 每读一块前轮询；返回 true 则抛 CancellationException 终止。
     * @param expectedSize 期望字节数（>0 时校验）。
     * @param verify 对下载完的临时文件做额外校验，不通过时抛异常。
     */
    fun download(
        url: String,
        dest: File,
        isCancelled: () -> Boolean = { false },
        expectedSize: Long = 0L,
        verify: (File) -> Unit = {},
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        val part = File(dest.parentFile, "${dest.name}.part")
        val state = Resume()
        var failures = 0
        var retries = 0
        try {
            while (true) {
                val before = state.have
                try {
                    downloadOnce(url, part, state, isCancelled, onProgress)
                    break
                } catch (e: IOException) {
                    // 少しでも進んだら数え直す。最初からつながらないときは、待たせずに伝える
                    failures = if (state.have > before) 1 else failures + 1
                    val limit = if (state.have > 0) 6 else 1
                    if (failures > limit || ++retries > 50 || (part.parentFile?.usableSpace ?: 0L) < 1L shl 20) throw e
                    val until = System.nanoTime() + minOf(1_000L shl (failures - 1), 15_000L) * 1_000_000
                    while (System.nanoTime() < until) {
                        if (isCancelled()) throw CancellationException(t("下载已取消"))
                        Thread.sleep(100)
                    }
                }
            }
            val got = part.length()
            if (expectedSize > 0 && got != expectedSize) {
                throw RuntimeException(t("下载不完整（%s / %s 字节），已删除，请重试", got, expectedSize))
            }
            verify(part)
            part.replaceTo(dest)
        } finally {
            part.delete()
        }
    }

    /** 進み具合を知らせる間隔 */
    private const val PROGRESS_NANOS = 200_000_000L

    /** 続きから取るための覚え書き */
    private class Resume {
        /** `.part` に書けた量 */
        var have = 0L
        /** 同じファイルかどうかの印（ETag か更新日時）。なければ続きからは取らない */
        var tag: String? = null
    }

    private fun downloadOnce(
        url: String, part: File, state: Resume, isCancelled: () -> Boolean, onProgress: (Long, Long) -> Unit,
    ) {
        val req = Request.Builder().url(url).header("User-Agent", UA)
        val tag = state.tag
        if (state.have > 0 && tag != null) req.header("Range", "bytes=${state.have}-").header("If-Range", tag)
        downloads.newCall(req.build()).execute().use { r ->
            val resumed = r.code == 206 && r.header("Content-Range").orEmpty().startsWith("bytes ${state.have}-")
            if (!r.isSuccessful || (r.code == 206 && !resumed)) {
                throw HttpException(r.code, false, "HTTP ${r.code} @ $url")
            }
            val body = r.body ?: throw RuntimeException("empty body @ $url")
            if (!resumed) state.have = 0
            state.tag = r.header("ETag")?.takeIf { !it.startsWith("W/") } ?: r.header("Last-Modified")
            val total = body.contentLength().let { if (it < 0) it else it + state.have }
            part.parentFile?.mkdirs()
            body.byteStream().use { ins ->
                RandomAccessFile(part, "rw").use { outs ->
                    outs.setLength(state.have)
                    outs.seek(state.have)
                    val buf = ByteArray(128 * 1024)
                    // 1回に読めるのは8KBほど。毎回知らせると、画面と通知の更新を待って受け取りが遅くなるので、間を空ける
                    var shown = System.nanoTime() - PROGRESS_NANOS
                    while (true) {
                        if (isCancelled()) throw CancellationException(t("下载已取消"))
                        val n = ins.read(buf)
                        if (n < 0) break
                        outs.write(buf, 0, n)
                        state.have += n
                        if (System.nanoTime() - shown >= PROGRESS_NANOS || state.have == total) {
                            onProgress(state.have, total)
                            shown = System.nanoTime()
                        }
                    }
                }
            }
        }
    }

    fun exists(url: String): Boolean = try {
        val req = Request.Builder().url(url).head().header("User-Agent", UA).build()
        client.newCall(req).execute().use { it.isSuccessful }
    } catch (e: Exception) {
        false
    }
}
