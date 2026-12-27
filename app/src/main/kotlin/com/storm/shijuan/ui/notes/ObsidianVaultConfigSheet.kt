package com.storm.shijuan.ui.notes

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storm.shijuan.data.notes.ObsidianSyncConfig
import com.storm.shijuan.data.storage.Store
import com.storm.shijuan.data.sync.ObsidianVaultSync
import com.storm.shijuan.ui.components.*
import com.storm.shijuan.ui.theme.AppThemeStyle
import com.storm.shijuan.ui.theme.LocalAppThemeStyle
import com.storm.shijuan.ui.theme.LocalEinkMode
import com.storm.shijuan.ui.theme.prismShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/**
 * Obsidian Vault 本地目录直连配置弹窗
 */
@Composable
fun ObsidianVaultConfigSheet(
    store: Store,
    config: ObsidianSyncConfig,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPrism = LocalAppThemeStyle.current == AppThemeStyle.Prism && !LocalEinkMode.current

    var subDir by remember(config.subDir) { mutableStateOf(config.subDir) }
    var autoSync by remember(config.autoSync) { mutableStateOf(config.autoSync) }
    var syncing by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val label = ObsidianVaultSync.takePersistablePermission(ctx, uri)
            val updated = store.obsidianConfig().copy(
                treeUri = uri.toString(),
                treeLabel = label,
                subDir = subDir.trim(),
                autoSync = autoSync,
                lastSyncOk = true,
                lastSyncMessage = "已绑定目录：$label",
            )
            store.saveObsidianConfig(updated)
            Toast.makeText(ctx, "已绑定 Obsidian Vault：$label", Toast.LENGTH_SHORT).show()
        }
    }

    val shape = if (isPrism) prismShape(14.dp) else RoundedCornerShape(12.dp)

    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        contentScroll = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(
                    rememberScrollState(),
                    enabled = LocalFlClashSheetScrollEnabled.current,
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Hub, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("Obsidian 知识库同步", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, "关闭")
                }
            }

            MiuixCardGroup {
                MiuixPreferenceItem(
                    title = "本地 Vault 文件夹",
                    subtitle = if (config.isConfigured) {
                        config.treeLabel.ifBlank { "已授权目录" }.take(20)
                    } else {
                        "未绑定，点击选择目录"
                    },
                    onClick = { folderPicker.launch(null) },
                )
                MiuixDivider()
                MiuixSwitchPreference(
                    title = "批注变更实时同步",
                    subtitle = "增删改批注后静默增量写入",
                    checked = autoSync,
                    onCheckedChange = { checked ->
                        autoSync = checked
                        store.saveObsidianConfig(store.obsidianConfig().copy(autoSync = checked, subDir = subDir.trim()))
                    },
                )
            }

            OutlinedTextField(
                value = subDir,
                onValueChange = { subDir = it },
                label = { Text("Vault 内子目录（留空则直接写入授权目录）", fontSize = 12.sp) },
                placeholder = { Text("例如 SLIM 或 Reading/SLIM", fontSize = 13.sp) },
                singleLine = true,
                shape = shape,
                modifier = Modifier.fillMaxWidth(),
            )

            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ) {
                Text(
                    text = "同步安全保护：每本书生成「书名 - 作者.md」，仅更新 <!-- SLIM:NOTES:START --> 与 <!-- SLIM:NOTES:END --> 之间的同步区及统计属性，你在 Obsidian 手写的读后感与双向链接会被完整保留。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (config.isConfigured) {
                    OutlinedButton(
                        onClick = {
                            store.saveObsidianConfig(ObsidianSyncConfig(subDir = subDir.trim(), autoSync = autoSync))
                            Toast.makeText(ctx, "已解绑 Obsidian 目录", Toast.LENGTH_SHORT).show()
                        },
                        shape = shape,
                    ) {
                        Text("解绑")
                    }
                }
                Button(
                    onClick = {
                        store.saveObsidianConfig(store.obsidianConfig().copy(subDir = subDir.trim(), autoSync = autoSync))
                        if (!store.obsidianConfig().isConfigured) {
                            folderPicker.launch(null)
                            return@Button
                        }
                        if (syncing) return@Button
                        syncing = true
                        scope.launch(Dispatchers.IO) {
                            val res = ObsidianVaultSync.syncAllBooks(ctx, store)
                            withContext(Dispatchers.Main) {
                                syncing = false
                                val msg = res.fold(
                                    onSuccess = { it.message },
                                    onFailure = { it.message ?: "同步失败" },
                                )
                                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !syncing,
                    shape = shape,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Sync, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            syncing -> "正在同步…"
                            config.isConfigured -> "保存并全量同步"
                            else -> "选择 Vault 目录"
                        }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
