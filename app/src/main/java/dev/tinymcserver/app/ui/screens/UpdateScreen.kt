package dev.tinymcserver.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.tinymcserver.app.core.i18n.t
import dev.tinymcserver.app.core.update.ReleaseNote
import dev.tinymcserver.app.core.update.UpdateChecker
import dev.tinymcserver.app.core.update.UpdateResult
import dev.tinymcserver.app.core.update.Updater
import dev.tinymcserver.app.ui.components.FieldCard
import dev.tinymcserver.app.ui.components.SectionTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private sealed interface UpdateUiState {
    data object Checking : UpdateUiState
    data class Done(val result: UpdateResult) : UpdateUiState
    data class Failed(val message: String) : UpdateUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateScreen(nav: NavController) {
    val ctx = LocalContext.current
    val currentVersion = remember { UpdateChecker.currentVersion(ctx) }
    var state by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Checking) }
    var nonce by remember { mutableStateOf(0) }

    LaunchedEffect(nonce) {
        state = UpdateUiState.Checking
        state = runCatching {
            withContext(Dispatchers.IO) { UpdateChecker.check(currentVersion, ctx) }
        }.fold(
            onSuccess = { UpdateUiState.Done(it) },
            onFailure = { UpdateUiState.Failed(it.message ?: "") },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("检查更新")) },
                navigationIcon = {
                    IconButton(onClick = { if (nav.previousBackStackEntry != null) nav.popBackStack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
        ) {
            SectionTitle(t("版本"))
            FieldCard {
                Text(
                    t("当前版本 %s", currentVersion),
                    style = MaterialTheme.typography.titleSmall,
                )
            }

            when (val s = state) {
                is UpdateUiState.Checking -> {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp))
                        Spacer(Modifier.size(12.dp))
                        Text(t("检查中…"))
                    }
                }

                is UpdateUiState.Failed -> {
                    SectionTitle(t("检查失败"))
                    FieldCard {
                        Text(
                            t("检查更新失败：%s", s.message),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = { nonce++ },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) { Text(t("重试")) }
                    }
                }

                is UpdateUiState.Done -> {
                    val r = s.result
                    if (!r.hasUpdate) {
                        SectionTitle(t("状态"))
                        FieldCard {
                            Text(
                                t("已是最新版本（%s）", r.currentVersion),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            OutlinedButton(
                                onClick = { nonce++ },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            ) { Text(t("重新检查")) }
                        }
                    } else {
                        SectionTitle(t("发现新版本"))
                        FieldCard {
                            Text(
                                t("当前版本 %s → 最新版本 %s", r.currentVersion, r.latestVersion),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            UpdateSteps(r, onOpenPage = { openPage(ctx, r.pageUrl) })
                        }

                        SectionTitle(t("更新日志"))
                        r.releases.forEach { note -> ReleaseCard(note) }

                        OutlinedButton(
                            onClick = { nonce++ },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) { Text(t("重新检查")) }
                    }
                }
            }

            Text(" ", Modifier.padding(12.dp))
        }
    }
}

/** リリースのページをブラウザで開く。開けなければ false */
private fun openPage(ctx: Context, url: String): Boolean =
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isSuccess

/** 更新の3つの手順。今やることだけにボタンを出す */
@Composable
private fun UpdateSteps(result: UpdateResult, onOpenPage: () -> Unit) {
    val ctx = LocalContext.current
    val state by Updater.state.collectAsState()
    var allowed by remember { mutableStateOf(Updater.canInstall(ctx)) }
    var serverBusy by remember { mutableStateOf(Updater.isServerBusy()) }
    var openFailed by remember { mutableStateOf(false) }

    LaunchedEffect(result) { withContext(Dispatchers.IO) { Updater.restore(ctx, result) } }
    // 設定画面から戻ったときや、サーバーを止めたときに表示を合わせる
    LaunchedEffect(Unit) {
        while (true) {
            allowed = Updater.canInstall(ctx)
            serverBusy = Updater.isServerBusy()
            delay(500)
        }
    }

    val apk = result.apk
    if (apk == null) {
        StepButton(t("打开发布页面"), onClick = onOpenPage)
        return
    }

    val ready = state as? Updater.State.Ready
    UpdateStep(1, t("下载新版本"), done = ready != null, active = ready == null) {
        when (val s = state) {
            is Updater.State.Downloading -> {
                val all = s.totalBytes
                LinearProgressIndicator(
                    progress = { if (all > 0) (s.readBytes.toFloat() / all).coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                StepText(t("下载中 %sMB / %s", s.readBytes / 1048576, if (all > 0) "${all / 1048576}MB" else "?"))
                OutlinedButton(
                    onClick = { Updater.cancel() },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text(t("取消")) }
            }

            else -> {
                if (s is Updater.State.Failed) StepText(t("下载失败：%s", s.message), error = true)
                else StepText(t("约 %sMB，建议连上 Wi-Fi。", (apk.size / 1048576).coerceAtLeast(1)))
                StepButton(if (s is Updater.State.Failed) t("重试") else t("下载")) { Updater.start(ctx, result) }
            }
        }
    }
    UpdateStep(2, t("允许安装（仅首次）"), done = allowed, active = ready != null && !allowed) {
        StepText(t("打开设置页面，把“允许来自此来源的应用”打开，然后返回这里。"))
        if (serverBusy) StepText(t("请先停止服务端。更新时应用会关闭一次。"), error = true)
        StepButton(t("打开设置页面"), enabled = !serverBusy) {
            // 設定画面が無い端末では、インストール画面の側で許可を求められる
            if (!Updater.openPermissionSettings(ctx)) ready?.let { openFailed = !Updater.openInstaller(ctx, it.file) }
        }
    }
    UpdateStep(3, t("安装"), done = false, active = ready != null && allowed) {
        StepText(t("在弹出的画面里点“更新”。世界和设置会原样保留。"))
        if (serverBusy) StepText(t("请先停止服务端。更新时应用会关闭一次。"), error = true)
        StepButton(t("安装"), enabled = !serverBusy) {
            ready?.let { openFailed = !Updater.openInstaller(ctx, it.file) }
        }
    }
    if (openFailed) StepText(t("无法打开安装画面。请从发布页面下载 APK。"), error = true)
    TextButton(onClick = onOpenPage, modifier = Modifier.fillMaxWidth()) { Text(t("改用浏览器下载")) }
}

@Composable
private fun UpdateStep(
    number: Int,
    title: String,
    done: Boolean,
    active: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Surface(
            shape = CircleShape,
            color = if (done || active) colors.primary else colors.surface,
            contentColor = if (done || active) colors.onPrimary else colors.onSurface,
            modifier = Modifier.size(28.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (done) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                else Text("$number", style = MaterialTheme.typography.labelLarge)
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (active) colors.onSurface else colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (active) content()
        }
    }
}

@Composable
private fun StepText(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun StepButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) { Text(text) }
}

@Composable
private fun ReleaseCard(note: ReleaseNote) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "${note.tag}   ${note.title}".trim(),
                style = MaterialTheme.typography.titleSmall,
            )
            if (note.publishedAt.isNotBlank()) {
                Text(
                    note.publishedAt.take(10),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (note.body.isNotBlank()) {
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(
                    // Release 正文是 Markdown，这里做纯文本展示：去掉标题标记，保留内容
                    note.body.replace("\r\n", "\n").lines()
                        .joinToString("\n") { line ->
                            line.removePrefix("### ").removePrefix("## ").removePrefix("# ")
                        },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Default,
                    fontSize = 12.sp,
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}
