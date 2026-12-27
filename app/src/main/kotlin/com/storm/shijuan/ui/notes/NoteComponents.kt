package com.storm.shijuan.ui.notes

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storm.shijuan.data.notes.BookNoteEntry
import com.storm.shijuan.data.notes.BookNoteSummary
import com.storm.shijuan.data.notes.NoteHighlightColor
import com.storm.shijuan.data.notes.ObsidianSyncConfig
import com.storm.shijuan.ui.components.BookCover
import com.storm.shijuan.ui.components.TinyTag
import com.storm.shijuan.ui.theme.AppThemeStyle
import com.storm.shijuan.ui.theme.LocalAppThemeStyle
import com.storm.shijuan.ui.theme.LocalEinkMode
import com.storm.shijuan.ui.theme.prismShape
import java.text.SimpleDateFormat
import java.util.*


internal fun formatNoteTime(ms: Long): String {
    if (ms <= 0L) return ""
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}


internal fun copyNoteToClipboard(ctx: Context, note: BookNoteEntry) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val text = if (note.hasAnnotation) "${note.quote}\n\n批注：${note.annotation}" else note.quote
    cm?.setPrimaryClip(ClipData.newPlainText("shijuan_note", text))
    Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
}

@Composable
internal fun ObsidianStatusBanner(
    config: ObsidianSyncConfig,
    syncing: Boolean,
    onClickConfig: () -> Unit,
    onSyncAll: () -> Unit,
) {
    val isPrism = LocalAppThemeStyle.current == AppThemeStyle.Prism && !LocalEinkMode.current
    val isEink = LocalEinkMode.current
    val shape = if (isPrism) prismShape(16.dp) else RoundedCornerShape(14.dp)

    Surface(
        shape = shape,
        color = if (isEink) MaterialTheme.colorScheme.surface
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isEink) 1.dp else 0.7.dp,
            color = if (isEink) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(shape)
            .clickable(onClick = onClickConfig),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Hub,
                contentDescription = null,
                tint = if (config.isConfigured) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (config.isConfigured) {
                        val sub = config.subDir.trim().ifBlank { "根目录" }
                        "Obsidian · ${config.treeLabel.ifBlank { "Vault" }}/$sub"
                    } else {
                        "连接 Obsidian 知识库"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (config.isConfigured) {
                        when {
                            config.lastSyncMessage.isNotBlank() -> config.lastSyncMessage
                            config.autoSync -> "实时自动同步已开启，保留手写区"
                            else -> "已绑定本地知识库目录"
                        }
                    } else {
                        "绑定本地目录，批注变更自动增量同步"
                    },
                    fontSize = 11.5.sp,
                    color = if (config.isConfigured && !config.lastSyncOk && config.lastSyncAt > 0L) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (config.isConfigured) {
                FilledTonalButton(
                    onClick = onSyncAll,
                    enabled = !syncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = if (isPrism) prismShape(10.dp) else RoundedCornerShape(10.dp),
                ) {
                    Text(if (syncing) "同步中…" else "同步", fontSize = 12.sp)
                }
            } else {
                TextButton(
                    onClick = onClickConfig,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("绑定", fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
internal fun BookSummaryNoteCard(
    summary: BookNoteSummary,
    isPrism: Boolean,
    isEink: Boolean,
    onClick: () -> Unit,
) {
    val shape = if (isPrism) prismShape(16.dp) else RoundedCornerShape(14.dp)
    Surface(
        shape = shape,
        color = if (isEink) MaterialTheme.colorScheme.surface
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isEink) 1.dp else 0.7.dp,
            color = if (isEink) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCover(
                cover = summary.bookCover,
                name = summary.bookTitle,
                modifier = Modifier.size(width = 56.dp, height = 78.dp),
                corner = 8.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = summary.bookTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (summary.bookAuthor.isNotBlank()) {
                    Text(
                        text = summary.bookAuthor,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "${summary.totalCount} 条划线  ${summary.annotationCount} 条批注  更新 ${formatNoteTime(summary.lastUpdatedAt).take(10)}",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (summary.characters.isNotEmpty() || summary.generalTags.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        summary.characters.take(4).forEach { ch ->
                            TinyTag("人物/$ch", MaterialTheme.colorScheme.primary)
                        }
                        summary.generalTags.take(3).forEach { tag ->
                            TinyTag("#$tag", MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun NoteFilterStrip(
    onlyAnnotated: Boolean,
    onToggleAnnotated: () -> Unit,
    selectedColor: NoteHighlightColor?,
    onSelectColor: (NoteHighlightColor?) -> Unit,
    characters: List<String>,
    selectedCharacter: String?,
    onSelectCharacter: (String?) -> Unit,
    generalTags: List<String>,
    selectedTag: String?,
    onSelectTag: (String?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = onlyAnnotated,
            onClick = onToggleAnnotated,
            label = { Text("仅看批注", fontSize = 11.5.sp) },
        )
        NoteHighlightColor.entries.forEach { c ->
            val sel = selectedColor == c
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(c.accentArgb))
                    .border(
                        width = if (sel) 2.2.dp else 0.dp,
                        color = if (sel) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                        shape = CircleShape,
                    )
                    .clickable { onSelectColor(if (sel) null else c) },
                contentAlignment = Alignment.Center,
            ) {
                if (sel) {
                    Icon(Icons.Rounded.Check, c.label, tint = Color.White, modifier = Modifier.size(13.dp))
                }
            }
        }
        characters.forEach { ch ->
            val sel = selectedCharacter == ch
            FilterChip(
                selected = sel,
                onClick = { onSelectCharacter(if (sel) null else ch) },
                label = { Text("人物/$ch", fontSize = 11.5.sp) },
            )
        }
        generalTags.forEach { t ->
            val sel = selectedTag == t
            FilterChip(
                selected = sel,
                onClick = { onSelectTag(if (sel) null else t) },
                label = { Text("#$t", fontSize = 11.5.sp) },
            )
        }
    }
}

@Composable
internal fun NoteItemCard(
    note: BookNoteEntry,
    showBookHeader: Boolean,
    isPrism: Boolean,
    isEink: Boolean,
    onEdit: () -> Unit,
    onJump: () -> Unit,
    onQuoteCard: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    val shape = if (isPrism) prismShape(16.dp) else RoundedCornerShape(14.dp)
    val accent = if (isEink) MaterialTheme.colorScheme.onSurface else Color(note.color.accentArgb)

    Surface(
        shape = shape,
        color = if (isEink) MaterialTheme.colorScheme.surface
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isEink) 1.dp else 0.7.dp,
            color = if (isEink) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onEdit),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 顶部来源行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Spacer(Modifier.width(7.dp))
                val headerText = if (showBookHeader) {
                    val b = note.bookTitle.ifBlank { "未命名书籍" }
                    val c = note.chapterTitle.ifBlank { "第 ${note.chapterIndex + 1} 章" }
                    "《$b》 $c"
                } else {
                    note.chapterTitle.ifBlank { "第 ${note.chapterIndex + 1} 章" }
                }
                Text(
                    text = headerText,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatNoteTime(note.updatedAt).take(16),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }

            // 原文摘录
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = note.quote,
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 22.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            // 个人批注
            if (note.hasAnnotation) {
                Surface(
                    shape = if (isPrism) prismShape(12.dp) else RoundedCornerShape(10.dp),
                    color = if (isEink) MaterialTheme.colorScheme.surface
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = if (isEink) BorderStroke(0.8.dp, MaterialTheme.colorScheme.onSurface) else null,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "批注",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = note.annotation,
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 21.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // 标签与人物 Chips
            if (note.tags.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    note.characterNames.forEach { ch ->
                        TinyTag("人物/$ch", MaterialTheme.colorScheme.primary)
                    }
                    note.generalTags.forEach { t ->
                        TinyTag("#$t", MaterialTheme.colorScheme.secondary)
                    }
                }
            }

            // 底部快捷操作栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onJump,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("原文", fontSize = 12.sp)
                }
                TextButton(
                    onClick = onQuoteCard,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("卡片", fontSize = 12.sp)
                }
                TextButton(
                    onClick = onCopy,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("复制", fontSize = 12.sp)
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun NotesEmptyState(
    title: String,
    subtitle: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Rounded.EditNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

