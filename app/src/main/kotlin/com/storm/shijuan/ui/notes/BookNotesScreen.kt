package com.storm.shijuan.ui.notes

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storm.shijuan.data.notes.*
import com.storm.shijuan.data.storage.Store
import com.storm.shijuan.data.sync.ObsidianVaultSync
import com.storm.shijuan.ui.theme.AppThemeStyle
import com.storm.shijuan.ui.theme.LocalAppThemeStyle
import com.storm.shijuan.ui.theme.LocalEinkMode
import com.storm.shijuan.ui.theme.prismShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/**
 * 单本书独立笔记页：
 * - 展示本书封面、划线/批注/人物统计
 * - 支持本书内按章节、人物（本书作用域）、标签、颜色、关键词、仅看批注筛选
 * - 支持按章节正序 / 按最近更新切换排序
 * - 支持单书导出 Markdown / 交互式 HTML（分享或保存到本地）与一键同步至 Obsidian
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookNotesScreen(
    store: Store,
    bookUrl: String,
    fallbackTitle: String = "",
    fallbackAuthor: String = "",
    fallbackSourceId: String = "",
    fallbackCover: String = "",
    onBack: () -> Unit,
    onJumpToReader: (bookUrl: String, chapterIndex: Int, fallbackTitle: String, fallbackAuthor: String, fallbackSourceId: String, fallbackCover: String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPrism = LocalAppThemeStyle.current == AppThemeStyle.Prism && !LocalEinkMode.current
    val isEink = LocalEinkMode.current

    val rawNotes = remember(bookUrl, store.notesTick) { store.notesStore.notesForBook(bookUrl) }
    val exportMeta = remember(bookUrl, rawNotes, fallbackTitle, fallbackAuthor, fallbackSourceId, fallbackCover) {
        val resolved = ObsidianVaultSync.resolveBookMeta(store, bookUrl, rawNotes)
        resolved.copy(
            title = resolved.title.takeIf { it != "未命名书籍" } ?: fallbackTitle.ifBlank { "未命名书籍" },
            author = resolved.author.ifBlank { fallbackAuthor },
            cover = resolved.cover.ifBlank { fallbackCover },
        )
    }
    val obsidianCfg = remember(store.obsidianTick) { store.obsidianConfig() }

    var keyword by remember { mutableStateOf("") }
    var selectedChapter by remember { mutableStateOf<Int?>(null) }
    var selectedCharacter by remember { mutableStateOf<String?>(null) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var selectedColor by remember { mutableStateOf<NoteHighlightColor?>(null) }
    var onlyAnnotated by remember { mutableStateOf(false) }
    var sortByChapter by remember { mutableStateOf(true) }

    var showExportMenu by remember { mutableStateOf(false) }
    var showObsidianSheet by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<BookNoteEntry?>(null) }
    var quoteCardNote by remember { mutableStateOf<BookNoteEntry?>(null) }
    var syncing by remember { mutableStateOf(false) }

    val bookCharacters = remember(rawNotes) { rawNotes.flatMap { it.characterNames }.distinct() }
    val bookGeneralTags = remember(rawNotes) { rawNotes.flatMap { it.generalTags }.distinct() }
    val chaptersWithNotes = remember(rawNotes) {
        rawNotes.groupBy { it.chapterIndex }
            .entries
            .sortedBy { it.key }
            .map { (idx, list) ->
                idx to (list.firstNotNullOfOrNull { it.chapterTitle.takeIf(String::isNotBlank) } ?: "第 ${idx + 1} 章")
            }
    }

    val displayedNotes = remember(rawNotes, keyword, selectedChapter, selectedCharacter, selectedTag, selectedColor, onlyAnnotated, sortByChapter) {
        val filtered = NoteQueryEngine.filter(
            entries = rawNotes,
            query = NoteSearchQuery(
                keyword = keyword,
                bookUrl = bookUrl,
                character = selectedCharacter,
                tag = selectedTag,
                chapterIndex = selectedChapter,
                color = selectedColor,
                onlyWithAnnotation = onlyAnnotated,
            ),
        )
        if (sortByChapter) NoteQueryEngine.sortForBook(filtered) else NoteQueryEngine.sortByRecent(filtered)
    }

    // SAF 单书保存 .md / .html
    var pendingSaveBytes by remember { mutableStateOf<ByteArray?>(null) }
    val saveMdLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val bytes = pendingSaveBytes
        pendingSaveBytes = null
        if (uri != null && bytes != null) {
            scope.launch(Dispatchers.IO) {
                val res = NotesExporter.writeBytesToUri(ctx, uri, bytes)
                withContext(Dispatchers.Main) {
                    Toast.makeText(ctx, if (res.isSuccess) "Markdown 笔记已保存" else "保存失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val saveHtmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        val bytes = pendingSaveBytes
        pendingSaveBytes = null
        if (uri != null && bytes != null) {
            scope.launch(Dispatchers.IO) {
                val res = NotesExporter.writeBytesToUri(ctx, uri, bytes)
                withContext(Dispatchers.Main) {
                    Toast.makeText(ctx, if (res.isSuccess) "HTML 笔记已保存" else "保存失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = exportMeta.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${rawNotes.size} 条划线 · ${rawNotes.count { it.hasAnnotation }} 条批注",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (!obsidianCfg.isConfigured) {
                                showObsidianSheet = true
                            } else if (!syncing) {
                                syncing = true
                                scope.launch(Dispatchers.IO) {
                                    val res = ObsidianVaultSync.syncBook(ctx, store, bookUrl)
                                    withContext(Dispatchers.Main) {
                                        syncing = false
                                        Toast.makeText(
                                            ctx,
                                            res.getOrElse { "同步失败：${it.message}" },
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            }
                        },
                    ) {
                        Icon(
                            Icons.Rounded.Hub,
                            contentDescription = "同步至 Obsidian",
                            tint = if (obsidianCfg.isConfigured) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { showExportMenu = true },
                            enabled = rawNotes.isNotEmpty(),
                        ) {
                            Icon(Icons.Rounded.FileDownload, "导出本书笔记")
                        }
                        DropdownMenu(
                            expanded = showExportMenu,
                            onDismissRequest = { showExportMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("分享 Markdown (.md)") },
                                leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showExportMenu = false
                                    val md = NotesExporter.renderBookMarkdown(exportMeta, rawNotes)
                                    val name = NotesExporter.sanitizeBookFileName(exportMeta.title, exportMeta.author, "md")
                                    NotesExporter.shareBytes(ctx, name, "text/markdown", md.toByteArray(Charsets.UTF_8))
                                        .onFailure { Toast.makeText(ctx, "分享失败：${it.message}", Toast.LENGTH_SHORT).show() }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("保存 Markdown 到本地") },
                                leadingIcon = { Icon(Icons.Rounded.Description, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showExportMenu = false
                                    val md = NotesExporter.renderBookMarkdown(exportMeta, rawNotes)
                                    val name = NotesExporter.sanitizeBookFileName(exportMeta.title, exportMeta.author, "md")
                                    pendingSaveBytes = md.toByteArray(Charsets.UTF_8)
                                    saveMdLauncher.launch(name)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("分享交互 HTML (.html)") },
                                leadingIcon = { Icon(Icons.Rounded.Language, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showExportMenu = false
                                    val html = NotesExporter.renderBookHtml(exportMeta, rawNotes)
                                    val name = NotesExporter.sanitizeBookFileName(exportMeta.title, exportMeta.author, "html")
                                    NotesExporter.shareBytes(ctx, name, "text/html", html.toByteArray(Charsets.UTF_8))
                                        .onFailure { Toast.makeText(ctx, "分享失败：${it.message}", Toast.LENGTH_SHORT).show() }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("保存交互 HTML 到本地") },
                                leadingIcon = { Icon(Icons.Rounded.SaveAlt, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showExportMenu = false
                                    val html = NotesExporter.renderBookHtml(exportMeta, rawNotes)
                                    val name = NotesExporter.sanitizeBookFileName(exportMeta.title, exportMeta.author, "html")
                                    pendingSaveBytes = html.toByteArray(Charsets.UTF_8)
                                    saveHtmlLauncher.launch(name)
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (obsidianCfg.isConfigured) "Obsidian Vault 设置" else "绑定 Obsidian Vault") },
                                leadingIcon = { Icon(Icons.Rounded.Hub, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showExportMenu = false
                                    showObsidianSheet = true
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
        ) {
            // 搜索框 + 排序切换
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    placeholder = { Text("搜本书原文、批注、人物、章节", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)) },
                    trailingIcon = if (keyword.isNotBlank()) {
                        {
                            IconButton(onClick = { keyword = "" }) {
                                Icon(Icons.Rounded.Close, "清空", Modifier.size(16.dp))
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = if (isPrism) prismShape(14.dp) else RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = { sortByChapter = !sortByChapter },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    shape = if (isPrism) prismShape(12.dp) else RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.SwapVert, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (sortByChapter) "按章" else "最新", fontSize = 12.sp)
                }
            }

            // 章节快捷筛选行（仅在有多个章节有笔记时显示）
            if (chaptersWithNotes.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedChapter == null,
                        onClick = { selectedChapter = null },
                        label = { Text("全部章节", fontSize = 11.5.sp) },
                    )
                    chaptersWithNotes.forEach { (chIdx, chName) ->
                        val sel = selectedChapter == chIdx
                        FilterChip(
                            selected = sel,
                            onClick = { selectedChapter = if (sel) null else chIdx },
                            label = { Text(chName.take(14), fontSize = 11.5.sp) },
                        )
                    }
                }
            }

            // 多维筛选条：仅看批注 · 颜色 · 本书人物 · 标签
            Box(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
                NoteFilterStrip(
                    onlyAnnotated = onlyAnnotated,
                    onToggleAnnotated = { onlyAnnotated = !onlyAnnotated },
                    selectedColor = selectedColor,
                    onSelectColor = { selectedColor = it },
                    characters = bookCharacters,
                    selectedCharacter = selectedCharacter,
                    onSelectCharacter = { selectedCharacter = it },
                    generalTags = bookGeneralTags,
                    selectedTag = selectedTag,
                    onSelectTag = { selectedTag = it },
                )
            }

            if (displayedNotes.isEmpty()) {
                NotesEmptyState(
                    title = if (rawNotes.isEmpty()) "本书还没有笔记" else "没有匹配的笔记",
                    subtitle = if (rawNotes.isEmpty()) "在阅读本书时，长按正文即可划线、写批注并按人物和标签整理" else "换个关键词或清空筛选试试",
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (sortByChapter) {
                        val grouped = displayedNotes.groupBy { it.chapterIndex }
                        grouped.forEach { (chIdx, list) ->
                            val headerTitle = list.firstNotNullOfOrNull { it.chapterTitle.takeIf(String::isNotBlank) }
                                ?: "第 ${chIdx + 1} 章"
                            item(key = "header_$chIdx") {
                                Text(
                                    text = headerTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp),
                                )
                            }
                            items(list, key = { it.id }) { note ->
                                NoteItemCard(
                                    note = note,
                                    showBookHeader = false,
                                    isPrism = isPrism,
                                    isEink = isEink,
                                    onEdit = { editingNote = note },
                                    onJump = {
                                        onJumpToReader(
                                            note.bookUrl,
                                            note.chapterIndex,
                                            exportMeta.title,
                                            exportMeta.author,
                                            fallbackSourceId.ifBlank { note.sourceId },
                                            exportMeta.cover,
                                        )
                                    },
                                    onQuoteCard = { quoteCardNote = note },
                                    onCopy = { copyNoteToClipboard(ctx, note) },
                                    onDelete = {
                                        store.notesStore.deleteNote(note.id)
                                        Toast.makeText(ctx, "已删除", Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }
                        }
                    } else {
                        items(displayedNotes, key = { it.id }) { note ->
                            NoteItemCard(
                                note = note,
                                showBookHeader = false,
                                isPrism = isPrism,
                                isEink = isEink,
                                onEdit = { editingNote = note },
                                onJump = {
                                    onJumpToReader(
                                        note.bookUrl,
                                        note.chapterIndex,
                                        exportMeta.title,
                                        exportMeta.author,
                                        fallbackSourceId.ifBlank { note.sourceId },
                                        exportMeta.cover,
                                    )
                                },
                                onQuoteCard = { quoteCardNote = note },
                                onCopy = { copyNoteToClipboard(ctx, note) },
                                onDelete = {
                                    store.notesStore.deleteNote(note.id)
                                    Toast.makeText(ctx, "已删除", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    editingNote?.let { note ->
        val bookChars = remember(bookUrl, store.notesTick) { store.notesStore.charactersForBook(bookUrl) }
        val genTags = remember(store.notesTick) { store.notesStore.availableGeneralTags() }
        NoteEditorSheet(
            quote = note.quote,
            chapterTitle = note.chapterTitle.ifBlank { "第 ${note.chapterIndex + 1} 章" },
            existingNote = note,
            initialColor = note.color,
            bookCharacters = bookChars,
            availableGeneralTags = genTags,
            onAddCustomGeneralTag = { store.notesStore.addCustomGeneralTag(it) },
            onSave = { annotation, color, tags ->
                store.notesStore.upsertNote(
                    note.copy(
                        annotation = annotation,
                        color = color,
                        tags = tags,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                editingNote = null
                Toast.makeText(ctx, "笔记已保存", Toast.LENGTH_SHORT).show()
            },
            onDelete = {
                store.notesStore.deleteNote(note.id)
                editingNote = null
                Toast.makeText(ctx, "已删除", Toast.LENGTH_SHORT).show()
            },
            onOpenQuoteCard = { _, anno ->
                editingNote = null
                quoteCardNote = note.copy(annotation = anno)
            },
            onDismiss = { editingNote = null },
        )
    }

    quoteCardNote?.let { note ->
        QuoteCardSheet(
            chapterContent = note.quote,
            bookName = exportMeta.title,
            author = exportMeta.author,
            chapterName = note.chapterTitle.ifBlank { "第 ${note.chapterIndex + 1} 章" },
            initialQuote = note.quote,
            initialAnnotation = note.annotation.takeIf { it.isNotBlank() },
            onDismiss = { quoteCardNote = null },
        )
    }

    if (showObsidianSheet) {
        ObsidianVaultConfigSheet(
            store = store,
            config = obsidianCfg,
            onDismiss = { showObsidianSheet = false },
        )
    }
}

