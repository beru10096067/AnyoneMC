package dev.tinymcserver.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import dev.tinymcserver.app.core.backup.BackupManager
import dev.tinymcserver.app.core.model.InstanceState
import dev.tinymcserver.app.core.server.ServerManager
import dev.tinymcserver.app.core.storage.StorageUsage
import dev.tinymcserver.app.ui.AppViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import dev.tinymcserver.app.core.i18n.t

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(vm: AppViewModel, nav: NavController, id: String) {
    val ctx = LocalContext.current
    val inst = vm.instances.collectAsState().value.firstOrNull { it.id == id }
    if (inst == null) { Text(t("实例不存在"), Modifier.padding(16.dp)); return }

    var exportTarget by remember { mutableStateOf<File?>(null) }
    var pendingRestore by remember { mutableStateOf<File?>(null) }
    val job by vm.backupJob.collectAsState()
    val busy = job != null
    val controller = remember(id) { ServerManager.controller(ctx, inst) }
    val st by controller.state.collectAsState()
    val stopped = st.state == InstanceState.STOPPED || st.state == InstanceState.CRASHED
    // 自動バックアップが裏で増えるので、表示中はときどき読み直す
    val backups by produceState(emptyList<BackupRow>(), busy) {
        while (true) {
            value = withContext(Dispatchers.IO) { BackupManager.list(ctx, id).map { BackupRow(it, BackupManager.label(it), size(it)) } }
            delay(3_000)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val src = exportTarget
        if (uri != null && src != null) {
            vm.exportBackup(inst, src, uri)
        }
        exportTarget = null
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackup(inst, uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("备份")) },
                navigationIcon = {
                    IconButton(onClick = { if (nav.previousBackStackEntry != null) nav.popBackStack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement =
                androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    onClick = { vm.backup(inst, worldOnly = false) },
                    modifier = Modifier.weight(1f),
                ) { Text(t("全量备份")) }
                Button(
                    enabled = !busy,
                    onClick = { vm.backup(inst, worldOnly = true) },
                    modifier = Modifier.weight(1f),
                ) { Text(t("仅世界")) }
            }
            OutlinedButton(
                enabled = !busy,
                onClick = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) { Text(t("从文件导入备份")) }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                Text(
                    job?.second.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
            Text(
                t("服务端停止时，以及玩家都离开后，会自动备份世界（只保存变化的部分，较早的自动备份会逐步清理）。手动备份不会自动删除。") +
                    if (stopped) "" else "\n" + t("恢复备份前请先停止服务端。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            LazyColumn(Modifier.weight(1f)) {
                items(backups, key = { it.file.path }) { row ->
                    val zip = row.file
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${row.label}\n${row.size}",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            IconButton(
                                enabled = !busy && stopped,
                                onClick = { pendingRestore = zip },
                            ) { Icon(Icons.Filled.Restore, contentDescription = t("恢复")) }
                            IconButton(enabled = !busy, onClick = {
                                exportTarget = zip
                                exportLauncher.launch(zip.nameWithoutExtension + ".zip")
                            }) { Icon(Icons.Filled.Download, contentDescription = t("导出")) }
                            IconButton(enabled = !busy, onClick = { vm.deleteBackup(inst, zip) }) { Icon(Icons.Filled.Delete, contentDescription = t("删除")) }
                        }
                    }
                }
            }
        }
    }

    pendingRestore?.let { zip ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text(t("恢复备份")) },
            text = { Text(t("将用「%s」替换当前的世界与文件，备份之后的改动会丢失。", BackupManager.label(zip))) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    vm.restore(inst, zip)
                }) { Text(t("恢复")) }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text(t("取消")) } },
        )
    }
}

private class BackupRow(val file: File, val label: String, val size: String)

private fun size(file: File): String {
    val info = BackupManager.info(file) ?: return StorageUsage.formatBytes(file.length())
    return t("新增 %s，全部 %s", StorageUsage.formatBytes(info.added), StorageUsage.formatBytes(info.total))
}
