package dev.tinymcserver.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tinymcserver.app.core.i18n.t
import dev.tinymcserver.app.core.update.UpdateResult

/**
 * 发现新版本时的提示对话框：显示版本对照与更新说明。
 *
 * @param onLater 关闭（"稍后"或点外部）
 * @param onUpdate 开始下载并打开「检查更新」页
 */
@Composable
fun UpdateDialog(
    result: UpdateResult,
    onLater: () -> Unit,
    onUpdate: () -> Unit,
) {
    val latestNote = result.releases.firstOrNull()

    AlertDialog(
        onDismissRequest = onLater,
        title = { Text(t("发现新版本 %s", latestNote?.tag ?: result.latestVersion)) },
        text = {
            Column {
                Text(
                    t("当前版本 %s → 最新版本 %s", result.currentVersion, result.latestVersion),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (result.releases.size > 1) {
                    Text(
                        t("（共 %s 个版本可更新）", result.releases.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val info0 = latestNote
                val notes = info0?.body.orEmpty()
                if (notes.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        // Release 正文是 Markdown，这里只做纯文本展示，去掉常见的标记噪音
                        notes
                            .replace("\r\n", "\n")
                            .lines()
                            .joinToString("\n") { it.removePrefix("### ").removePrefix("## ").removePrefix("# ") },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Default,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onUpdate) { Text(t("立即更新")) }
        },
        dismissButton = {
            TextButton(onClick = onLater) { Text(t("稍后")) }
        },
    )
}
