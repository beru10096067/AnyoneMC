package dev.tinymcserver.app.core.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as SystemSettings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import dev.tinymcserver.app.core.i18n.t
import dev.tinymcserver.app.core.net.Http
import dev.tinymcserver.app.core.server.ServerInstaller
import dev.tinymcserver.app.core.server.ServerManager
import dev.tinymcserver.app.core.service.DownloadNotifier
import dev.tinymcserver.app.core.util.HashUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 新しい版の APK をダウンロードし、Android のインストール画面を開く。
 *
 * ダウンロードは画面を移っても続く。終わった APK はキャッシュに残るので、
 * インストールの許可でアプリが閉じても、開き直せば続きから進められる。
 */
@SuppressLint("StaticFieldLeak")
object Updater {

    sealed interface State {
        data object Idle : State
        data class Downloading(val readBytes: Long, val totalBytes: Long) : State
        data class Ready(val file: File) : State
        data class Failed(val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var taskId = 0

    private fun dir(ctx: Context) = File(ctx.cacheDir, "update")

    private fun fileFor(ctx: Context, version: String) = File(dir(ctx), "$PREFIX$version.apk")

    /** 前にダウンロードした APK がそのまま使えるなら、ダウンロード済みの状態にする */
    fun restore(ctx: Context, result: UpdateResult) {
        val apk = result.apk ?: return
        val file = fileFor(ctx, result.latestVersion)
        synchronized(lock) {
            if (_state.value is State.Downloading) return
            val current = _state.value
            if (current is State.Ready && current.file == file && file.exists()) return
        }
        val usable = file.exists() && runCatching { verify(ctx, file, apk) }.isSuccess
        synchronized(lock) {
            if (_state.value !is State.Downloading) {
                _state.value = if (usable) State.Ready(file) else State.Idle
            }
        }
    }

    fun start(context: Context, result: UpdateResult) {
        val apk = result.apk ?: return
        val ctx = context.applicationContext
        val title = "AnyoneMC ${result.latestVersion}"
        val id = synchronized(lock) {
            if (_state.value is State.Downloading) return
            _state.value = State.Downloading(0, apk.size)
            DownloadNotifier.start(ctx, title).also { taskId = it }
        }
        scope.launch {
            val end = try {
                val dest = fileFor(ctx, result.latestVersion)
                dir(ctx).listFiles()?.filter { it != dest }?.forEach { it.delete() }
                if (!dest.exists() || runCatching { verify(ctx, dest, apk) }.isFailure) {
                    var shown = 0L
                    Http.download(
                        ServerInstaller.withMirror(apk.url), dest,
                        isCancelled = { DownloadNotifier.isCancelled(id) },
                        expectedSize = apk.size,
                        verify = { verify(ctx, it, apk) },
                    ) { read, total ->
                        if (read - shown >= PROGRESS_STEP) {
                            shown = read
                            val all = if (total > 0) total else apk.size
                            _state.value = State.Downloading(read, all)
                            DownloadNotifier.progress(
                                ctx, id, title, if (all > 0) read.toFloat() / all else 0f,
                                t("下载中 %sMB / %s", read / 1048576, "${all / 1048576}MB"),
                            )
                        }
                    }
                }
                State.Ready(dest)
            } catch (e: CancellationException) {
                State.Idle
            } catch (e: Throwable) {
                State.Failed(e.message ?: e.javaClass.simpleName)
            }
            DownloadNotifier.finish(ctx, id)
            _state.value = end
        }
    }

    fun cancel() = DownloadNotifier.requestCancel(taskId)

    /** 更新するとアプリが閉じるため、サーバーの稼働中やバックアップ中は入れさせない */
    fun isServerBusy(): Boolean = ServerManager.all().any { it.needsKeepAlive }

    /** この提供元のアプリを入れる許可が済んでいるか */
    fun canInstall(ctx: Context): Boolean =
        runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(true)

    /** 許可の設定画面。開けない端末では false */
    fun openPermissionSettings(ctx: Context): Boolean = runCatching {
        ctx.startActivity(
            Intent(SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
        )
    }.isSuccess

    /** Android のインストール画面を開く。開けない端末では false */
    fun openInstaller(ctx: Context, file: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess

    /** 入れ終わった版の APK を消す（1つ約115MBあるため） */
    fun removeOldFiles(ctx: Context, currentVersion: String) {
        synchronized(lock) {
            if (_state.value !is State.Idle) return
            dir(ctx).listFiles()?.forEach { f ->
                val version = f.name.removePrefix(PREFIX).removeSuffix(".apk")
                if (!f.name.endsWith(".apk") || !UpdateChecker.isNewer(version, currentVersion)) f.delete()
            }
        }
    }

    /** 公開元の SHA-256 と一致し、このアプリの新しい版であることを確かめる */
    private fun verify(ctx: Context, file: File, apk: ApkAsset) {
        val bad = { throw IllegalStateException(t("下载的文件校验失败，请重试")) }
        if (HashUtil.verify(file, apk.sha256, HashUtil.SHA256) == false) bad()
        val pm = ctx.packageManager
        val info = pm.getPackageArchiveInfo(file.path, 0) ?: bad()
        val installed = pm.getPackageInfo(ctx.packageName, 0)
        if (info.packageName != ctx.packageName) bad()
        if (PackageInfoCompat.getLongVersionCode(info) <= PackageInfoCompat.getLongVersionCode(installed)) {
            throw IllegalStateException(t("这个安装包并不比当前版本新，无法更新"))
        }
    }

    private const val PREFIX = "AnyoneMC-"
    private const val PROGRESS_STEP = 512 * 1024L
}
