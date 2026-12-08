package io.github.arcadownloader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.viewer.PageTranslator
import io.github.arcadownloader.viewer.TranslateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * [번역] 탭 = 번역 맡기기 칸: 책을 맡기면 백그라운드에서 끝까지 역식해 두고, 다 되면 [번역본 읽기].
 * 읽을 때 위 [번역본]/[원본] 으로 바꿔 볼 수 있음.
 */
@Composable
fun TranslateScreen(archiveVm: ArchiveViewModel, onRead: (Long) -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val scope = rememberCoroutineScope()
    val ready by app.settings.trReady.collectAsState(initial = false)
    val books by archiveVm.translatable.collectAsStateWithLifecycle()
    val infos by remember { WorkManager.getInstance(context).getWorkInfosByTagFlow(TranslateWorker.TAG_ALL) }.collectAsState(initial = emptyList())
    /** 책 → 역식해 둔 쪽 수 (폰에 저장된 것) */
    var doneCounts by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    LaunchedEffect(infos) {
        doneCounts = withContext(Dispatchers.IO) {
            File(app.filesDir, "translations").listFiles()?.mapNotNull { d ->
                d.name.removePrefix("a").toLongOrNull()?.let { it to (d.list()?.count { n -> n.endsWith(".jpg") && n.removeSuffix(".jpg").all(Char::isDigit) } ?: 0) }
            }?.toMap().orEmpty()
        }
    }
    var picking by remember { mutableStateOf(false) }
    var askingKey by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Long?>(null) }
    /** 기록을 펼친 책 */
    var showLog by remember { mutableStateOf<Set<Long>>(emptySet()) }

    // 책마다 가장 최근 작업
    val latest = infos.mapNotNull { i -> TranslateWorker.archiveOf(i.tags)?.let { it to i } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, l) -> l.firstOrNull { !it.state.isFinished } ?: l.last() }
    val ids = (latest.keys + doneCounts.filterValues { it > 0 }.keys).filter { id -> books.any { it.id == id } }
    val rows = books.filter { it.id in ids }.sortedByDescending { b -> latest[b.id]?.state?.isFinished == false }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("번역 맡기기", style = MaterialTheme.typography.titleLarge)
                Text(
                    "책을 맡기면 처음부터 끝까지 말풍선을 찾아 한국어로 역식해 둬요 (앱을 닫아도 계속). " +
                        "다 되면 [번역본 읽기], 읽는 중에도 위 [번역본]/[원본] 으로 바꿔 볼 수 있어요. 설정에서 키를 넣은 무료 AI(Gemini·Mistral·OpenRouter·내 PC)를 쓰고, 하나가 바쁘면 다음 것으로 넘겨요.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { if (ready) picking = true else askingKey = true }) { Text("+ 책 맡기기") }
                    if (!ready) OutlinedButton(onClick = { askingKey = true }) { Text("AI 키 넣기") }
                }
            }
        }
        if (rows.isEmpty()) item {
            Text("맡긴 책이 없어요. 드라이브·텔레그램/메가에 올린 책을 맡길 수 있어요.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 24.dp))
        }
        items(rows, key = { it.id }) { b ->
            val info = latest[b.id]
            val pages = b.imageCount
            val saved = doneCounts[b.id] ?: 0
            val p = info?.progress
            val running = info != null && !info.state.isFinished
            val done = if (running && p != null && p.getInt(TranslateWorker.KEY_TOTAL, 0) > 0) p.getInt(TranslateWorker.KEY_DONE, 0) else saved
            val data = if (running) p else info?.outputData
            val failed = data?.getInt(TranslateWorker.KEY_FAILED, 0) ?: 0
            val lastError = data?.getString(TranslateWorker.KEY_ERROR)
            val status = when {
                info == null -> "역식 $saved/${pages}쪽"
                info.state == WorkInfo.State.ENQUEUED -> "대기 중 (인터넷 연결되면 시작)"
                info.state == WorkInfo.State.RUNNING -> p?.getString(TranslateWorker.KEY_MESSAGE) ?: "시작하는 중…"
                info.state == WorkInfo.State.SUCCEEDED -> info.outputData.getString(TranslateWorker.KEY_MESSAGE) ?: "다 했어요"
                info.state == WorkInfo.State.FAILED -> "멈춤: " + (info.outputData.getString(TranslateWorker.KEY_MESSAGE) ?: "오류")
                info.state == WorkInfo.State.CANCELLED -> "취소함"
                else -> ""
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(b.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("역식한 쪽 $done / $pages" + (if (failed > 0) " · 실패 ${failed}쪽" else "") + " · $status", style = MaterialTheme.typography.bodySmall)
                    if (failed > 0 && lastError != null) Text("실패 이유: $lastError", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    // 게이지 = 지나간 쪽 (성공 + 실패)
                    if (running) LinearProgressIndicator(progress = { if (pages > 0) (done + failed).toFloat() / pages else 0f }, modifier = Modifier.fillMaxWidth())
                    if (b.id in showLog) TranslateLogView(b.id, running)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { onRead(b.id) }, enabled = done > 0) { Text("번역본 읽기") }
                        if (running) TextButton(onClick = { TranslateWorker.cancel(context, b.id) }) { Text("멈추기") }
                        else TextButton(onClick = { if (ready) TranslateWorker.enqueue(context, b.id) else askingKey = true }) { Text(if (done in 1 until pages) "이어서" else "다시") }
                        TextButton(onClick = { removing = b.id }) { Text("번역 지우기") }
                    }
                    TextButton(onClick = { showLog = if (b.id in showLog) showLog - b.id else showLog + b.id }) {
                        Text(if (b.id in showLog) "기록 닫기" else "기록 보기")
                    }
                }
            }
        }
    }

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("맡길 책 고르기") },
            text = {
                if (books.isEmpty()) Text("드라이브·텔레그램/메가에 올린 책이 없어요. (폰에 저장한 책은 아직 안 돼요)")
                else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(books, key = { it.id }) { b ->
                        val n = doneCounts[b.id] ?: 0
                        Text(
                            b.title + if (n > 0) "  (역식 $n/${b.imageCount})" else "",
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable {
                                picking = false
                                TranslateWorker.enqueue(context, b.id)
                            }.padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("닫기") } },
        )
    }
    if (askingKey) {
        TextInputDialog(
            title = "번역용 Gemini API 키 (다른 AI 는 설정에서)",
            initial = "",
            label = "API 키",
            hint = "무료예요: 크롬에서 aistudio.google.com 에 구글 로그인 → [Get API key] → [Create API key] → 복사해서 붙여넣기. 키는 이 폰에만 저장되고, 역식할 그림만 Google 로 보내져요.",
            confirm = "저장",
            onDismiss = { askingKey = false },
            onConfirm = { v -> askingKey = false; if (v.isNotBlank()) scope.launch { app.settings.setTrKey(io.github.arcadownloader.core.TrProvider.GEMINI, v) } },
        )
    }
    removing?.let { id ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("번역을 지울까요?") },
            text = { Text("역식해 둔 결과를 지워요 (원본 책은 그대로). 다시 맡기면 처음부터 해요.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    TranslateWorker.cancel(context, id)
                    scope.launch {
                        withContext(Dispatchers.IO) { PageTranslator.clear(app, id) }
                        WorkManager.getInstance(context).pruneWork()
                        doneCounts = doneCounts - id
                    }
                }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("취소") } },
        )
    }
}

/** 번역 기록 (최근 것이 위). 돌아가는 중이면 2초마다 새로 읽음 */
@Composable
private fun TranslateLogView(archiveId: Long, running: Boolean) {
    val context = LocalContext.current
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(archiveId, running) {
        while (true) {
            lines = withContext(Dispatchers.IO) { io.github.arcadownloader.viewer.TranslateLog.read(context, archiveId) }
            if (!running) break
            kotlinx.coroutines.delay(2000)
        }
    }
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxWidth().heightIn(max = 220.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(8.dp),
    ) {
        Text(
            if (lines.isEmpty()) "아직 기록이 없어요" else lines.asReversed().joinToString("\n"),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
        )
    }
}
