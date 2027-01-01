package io.github.arcadownloader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.viewer.LangScan
import io.github.arcadownloader.viewer.NoTranslate
import io.github.arcadownloader.viewer.PageFetch
import io.github.arcadownloader.viewer.ViewCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 번역할 책 고르기: 꾹 누르면 고르기/빼기, 그냥 누르면 안을 봄(한국어인지 외국어인지).
 * 번역본이 절반 넘게 있는 책과 "이미 한국어·번역됨" 으로 정한 책은 숨김 ([숨긴 책] 으로 볼 수 있음).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TranslateBookPicker(books: List<ArchivePost>, doneCounts: Map<Long, Int>, action: String, onClose: () -> Unit, onPick: (List<Long>) -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val haptic = LocalHapticFeedback.current
    val marked by NoTranslate.ids.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { NoTranslate.load(app) } }
    val langs by produceState(emptyMap<Long, LangScan.Counts>()) { value = withContext(Dispatchers.IO) { LangScan.saved(app) } }
    fun translated(b: ArchivePost) = (doneCounts[b.id] ?: 0) * 2 >= b.imageCount && (doneCounts[b.id] ?: 0) > 0
    val (hidden, open) = books.partition { it.id in marked || translated(it) }
    var showHidden by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var peek by remember { mutableStateOf<ArchivePost?>(null) }
    fun toggle(id: Long) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); sel = if (id in sel) sel - id else sel + id }
    FullScreenDialog(onDismiss = onClose, background = MaterialTheme.colorScheme.surface, dismissOnClickOutside = false) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("번역할 책 고르기", style = MaterialTheme.typography.titleLarge)
                Text("꾹 누르면 골라지고, 그냥 누르면 안을 볼 수 있어요.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !showHidden, onClick = { showHidden = false }, label = { Text("번역할 책 ${open.size}") })
                    FilterChip(selected = showHidden, onClick = { showHidden = true }, label = { Text("숨긴 책 ${hidden.size}") })
                }
                val list = if (showHidden) hidden else open
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (list.isEmpty()) item {
                        Text(
                            if (books.isEmpty()) "드라이브·텔레그램/메가에 올린 책이 없어요. (폰에 저장한 책은 아직 안 돼요)" else if (showHidden) "숨긴 책이 없어요." else "번역할 책이 없어요.",
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                    items(list, key = { it.id }) { b ->
                        val on = b.id in sel
                        Row(
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                                .combinedClickable(onLongClickLabel = if (on) "고르기 풀기" else "고르기", onLongClick = { toggle(b.id) }, onClickLabel = "안 보기") { peek = b }
                                .padding(8.dp),
                        ) {
                            val cover by produceState<File?>(null, b.id) {
                                value = withContext(Dispatchers.IO) { app.database.archiveDao().images(b.id).minByOrNull { it.idx }?.thumbPath?.let(::File)?.takeIf { it.isFile } }
                            }
                            coil.compose.AsyncImage(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.width(54.dp).height(76.dp).clip(RoundedCornerShape(6.dp)))
                            Column(Modifier.weight(1f)) {
                                Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val n = doneCounts[b.id] ?: 0
                                val info = listOfNotNull(
                                    "${b.imageCount}쪽",
                                    "번역본 ${n}쪽".takeIf { n > 0 },
                                    "이미 한국어·번역됨으로 정함".takeIf { b.id in marked },
                                    langs[b.id]?.takeIf { !it.failed && b.id !in marked }?.let { if (it.video) "영상" else if (it.needsTranslation) "외국어 같음" else "한국어 같음" },
                                )
                                Text(info.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            }
                            if (on) Text("✓", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                // 고른 책들을 한꺼번에 숨기거나 다시 띄우기
                if (sel.isNotEmpty()) {
                    val back = showHidden && sel.all { it in marked }
                    OutlinedButton(onClick = { NoTranslate.set(app, sel, !back); sel = emptySet() }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (back) "고른 ${sel.size}권 다시 띄우기" else "고른 ${sel.size}권은 이미 한국어·번역됨")
                    }
                }
                if (sel.isNotEmpty()) OutlinedButton(
                    onClick = { io.github.arcadownloader.viewer.AutoTranslate.startTitles(app, sel.toList()); onClose() }, modifier = Modifier.fillMaxWidth(),
                ) { Text("고른 ${sel.size}권 제목만 번역") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("닫기") }
                    if (sel.isNotEmpty()) TextButton(onClick = { sel = emptySet() }) { Text("모두 풀기") }
                    Spacer(Modifier.weight(1f))
                    Button(enabled = sel.isNotEmpty(), onClick = { onPick(books.map { it.id }.filter { it in sel }) }) { Text("${sel.size}권 $action") }
                }
            }
        }
    }
    peek?.let { b ->
        BookPeek(
            b, selected = b.id in sel, marked = b.id in marked, onClose = { peek = null },
            onSelect = { toggle(b.id); peek = null },
            onMark = { on -> NoTranslate.set(app, listOf(b.id), on); if (on) sel = sel - b.id; peek = null },
        )
    }
}

/** 책 안 살짝 보기: 가운데쯤 3쪽을 원본으로 (한국어인지 외국어인지 알아볼 수 있게) */
@Composable
private fun BookPeek(book: ArchivePost, selected: Boolean, marked: Boolean, onClose: () -> Unit, onSelect: () -> Unit, onMark: (Boolean) -> Unit) {
    val app = ArcaApp.from(LocalContext.current)
    var pages by remember { mutableStateOf<List<ArchiveImage>>(emptyList()) }
    var files by remember { mutableStateOf<Map<Long, File>>(emptyMap()) }
    var errors by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    LaunchedEffect(book.id) {
        withContext(Dispatchers.IO) {
            val all = app.database.archiveDao().images(book.id).filter { !FileNames.isVideo(it.fileName) }.sortedBy { it.idx }
            pages = listOf(0.3, 0.5, 0.7).map { (all.size * it).toInt() }.distinct().mapNotNull(all::getOrNull)
            val root = File(app.cacheDir, "peek")
            // 전에 본 책 것은 지워 용량을 안 쌓음
            root.listFiles()?.filter { it.name != book.id.toString() }?.forEach { it.deleteRecursively() }
            val dir = File(root, book.id.toString()).apply { mkdirs() }
            val fetch = PageFetch(app, book)
            for (p in pages) try {
                val f = File(ViewCache.dir(app, book.id), p.fileName).takeIf { it.isFile && it.length() > 0 } ?: fetch.get(p, dir)
                files = files + (p.id to f)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { errors = errors + (p.id to (e.message?.take(60) ?: "받지 못했어요")) }
        }
    }
    FullScreenDialog(onDismiss = onClose, background = MaterialTheme.colorScheme.surface) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("닫기") }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(pages, key = { it.id }) { p ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val f = files[p.id]
                            Text("${p.idx}쪽" + (errors[p.id]?.let { " · $it" } ?: if (f == null) " · 받는 중…" else ""), style = MaterialTheme.typography.bodySmall)
                            if (f == null && p.id !in errors) LinearProgressIndicator(Modifier.fillMaxWidth())
                            coil.compose.AsyncImage(f ?: p.thumbPath?.let(::File), contentDescription = "${p.idx}쪽", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                Button(onClick = onSelect, modifier = Modifier.fillMaxWidth()) { Text(if (selected) "고르기 풀기" else "외국어예요 · 번역할 책으로 고르기") }
                OutlinedButton(onClick = { onMark(!marked) }, modifier = Modifier.fillMaxWidth()) { Text(if (marked) "다시 띄우기" else "이미 한국어·번역됨 (더 안 띄우기)") }
            }
        }
    }
}
