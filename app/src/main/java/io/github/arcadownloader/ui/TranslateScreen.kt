package io.github.arcadownloader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import io.github.arcadownloader.viewer.AiZipExchange
import io.github.arcadownloader.viewer.LangScan
import androidx.compose.material3.HorizontalDivider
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
    /** 책 고르기 창의 용도: 번역 맡기기 / ZIP 만들기 / 가져온 ZIP 의 책 정하기 */
    var pickMode by remember { mutableStateOf(PickMode.TRANSLATE) }
    var chunkFor by remember { mutableStateOf<Long?>(null) }
    val exportState by AiZipExchange.export.collectAsState()
    var importState by remember { mutableStateOf<AiZipExchange.Import?>(null) }
    var importBusy by remember { mutableStateOf(false) }
    val scanState by LangScan.state.collectAsState()
    var savingZip by remember { mutableStateOf<File?>(null) }
    val saveLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        val f = savingZip
        savingZip = null
        if (uri != null && f != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null }.getOrDefault(false)
            }
            android.widget.Toast.makeText(context, if (ok) "저장했어요" else "저장하지 못했어요", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) scope.launch {
            importBusy = true
            try {
                val imp = AiZipExchange.readZip(app, uri)
                importState = imp
                if (imp.archiveId == null) { pickMode = PickMode.IMPORT; picking = true }
            } catch (e: Exception) {
                android.widget.Toast.makeText(context, e.message ?: "ZIP 을 읽지 못했어요", android.widget.Toast.LENGTH_LONG).show()
            } finally {
                importBusy = false
            }
        }
    }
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
                    Button(onClick = { if (ready) { pickMode = PickMode.TRANSLATE; picking = true } else askingKey = true }) { Text("+ 책 맡기기") }
                    if (!ready) OutlinedButton(onClick = { askingKey = true }) { Text("AI 키 넣기") }
                }
                OutlinedButton(onClick = {
                    // 번역했거나 하는 중인 책은 검사하지 않음
                    LangScan.start(app, books, skip = doneCounts.filterValues { it > 0 }.keys + latest.keys)
                }, enabled = scanState?.finished != false) { Text("한국어 없는 만화 찾기") }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("다른 AI 앱으로 번역", style = MaterialTheme.typography.titleSmall)
                Text(
                    "ChatGPT·Gemini·Claude 같은 AI 앱에 책을 ZIP 으로 보내면, 안에 든 지시서대로 글자를 지운 자리를 다시 그리고 효과음까지 한국어로 그려 넣어 ZIP 으로 돌려줘요. " +
                        "돌려받은 ZIP 을 [번역 ZIP 가져오기] 로 넣으면 원본과 비교해 보고 적용할 쪽을 고를 수 있어요.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickMode = PickMode.ZIP; picking = true }, enabled = exportState?.finished != false) { Text("ZIP 만들기") }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        enabled = !importBusy,
                    ) { Text(if (importBusy) "읽는 중…" else "번역 ZIP 가져오기") }
                }
            }
        }
        scanState?.let { st -> item { LangScanCard(st, books, doneCounts, latest.filterValues { !it.state.isFinished }.keys) } }
        exportState?.let { ex ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("ZIP 만들기 · ${ex.title}", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        when {
                            ex.error != null -> Text("못 만들었어요: ${ex.error}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            !ex.finished -> {
                                Text("${ex.message} (${ex.done}/${ex.total})", style = MaterialTheme.typography.bodySmall)
                                LinearProgressIndicator(progress = { if (ex.total > 0) ex.done.toFloat() / ex.total else 0f }, modifier = Modifier.fillMaxWidth())
                            }
                            else -> {
                                Text("AI 앱에 ZIP 을 보내고 \"안에 든 지시서대로 해 줘\" 라고 하세요. 묶음이 여럿이면 하나씩.", style = MaterialTheme.typography.bodySmall)
                                for (z in ex.zips) Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${z.name} · ${io.github.arcadownloader.core.DriveQuota.formatBytes(z.length())}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", z)
                                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/zip")
                                            .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        context.startActivity(android.content.Intent.createChooser(send, "번역할 AI 앱 고르기"))
                                    }) { Text("보내기") }
                                    TextButton(onClick = { savingZip = z; saveLauncher.launch(z.name) }) { Text("저장") }
                                }
                            }
                        }
                        Row {
                            if (!ex.finished) TextButton(onClick = { AiZipExchange.cancelExport(app) }) { Text("멈추기") }
                            else TextButton(onClick = { AiZipExchange.cancelExport(app) }) { Text("닫기") }
                        }
                    }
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
            onDismissRequest = { picking = false; if (pickMode == PickMode.IMPORT && importState?.archiveId == null) { importState = null; AiZipExchange.discardImport(app) } },
            title = { Text(when (pickMode) { PickMode.TRANSLATE -> "맡길 책 고르기"; PickMode.ZIP -> "ZIP 으로 보낼 책 고르기"; PickMode.IMPORT -> "이 번역 ZIP 은 어느 책인가요?" }) },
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
                                when (pickMode) {
                                    PickMode.TRANSLATE -> TranslateWorker.enqueue(context, b.id)
                                    PickMode.ZIP -> chunkFor = b.id
                                    PickMode.IMPORT -> importState?.let { imp -> scope.launch { importState = AiZipExchange.match(app, imp, b.id) } }
                                }
                            }.padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("닫기") } },
        )
    }
    chunkFor?.let { id ->
        val b = books.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { chunkFor = null },
            title = { Text("몇 쪽씩 나눌까요?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("AI 앱은 한 번에 그릴 수 있는 그림 수가 적어요. 나누면 ZIP 이 여러 개 생기고, 하나씩 보내면 돼요. (${b?.imageCount ?: 0}쪽)", style = MaterialTheme.typography.bodySmall)
                    for ((label, n) in listOf("5쪽씩 (추천)" to 5, "10쪽씩" to 10, "3쪽씩" to 3, "나누지 않음" to 0)) {
                        Text(label, modifier = Modifier.fillMaxWidth().clickable {
                            chunkFor = null
                            AiZipExchange.startExport(app, id, n)
                        }.padding(vertical = 10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chunkFor = null }) { Text("취소") } },
        )
    }
    importState?.takeIf { it.archiveId != null }?.let { imp ->
        AiImportPreview(imp, onClose = { importState = null; AiZipExchange.discardImport(app) }, onApply = { chosen ->
            scope.launch {
                val n = AiZipExchange.apply(app, imp.archiveId!!, chosen)
                importState = null
                AiZipExchange.discardImport(app)
                android.widget.Toast.makeText(context, "번역본 ${n}쪽을 적용했어요", android.widget.Toast.LENGTH_SHORT).show()
                doneCounts = doneCounts + (imp.archiveId to ((doneCounts[imp.archiveId] ?: 0).coerceAtLeast(n)))
            }
        })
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

private enum class PickMode { TRANSLATE, ZIP, IMPORT }

/** 한국어 없는 만화 찾기: 검사 진행 → 다 되면 한국어 없는 책들을 골라 한꺼번에 번역 맡기기 */
@Composable
private fun LangScanCard(st: LangScan.State, books: List<io.github.arcadownloader.data.ArchivePost>, doneCounts: Map<Long, Int>, running: Set<Long>) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    // 한국어 없음 + 아직 다 번역하지 않음 + 지금 번역 중 아님
    val found = books.filter { b ->
        val n = st.hangul[b.id]
        n != null && n in 0 until LangScan.HANGUL_MIN && (doneCounts[b.id] ?: 0) < b.imageCount && b.id !in running
    }
    // 기본은 이번에 새로 검사한 책만 (예전에 검사해 둔 책은 [예전에 찾은 책도 보기])
    var showOld by remember { mutableStateOf(false) }
    val shown = if (showOld) found else found.filter { it.id in st.scanned }
    var chosen by remember(shown.map { it.id }) { mutableStateOf(shown.map { it.id }.toSet()) }
    val failed = st.hangul.count { it.key in st.scanned && it.value == -1 }
    val oldCount = found.size - found.count { it.id in st.scanned }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("한국어 없는 만화 찾기", style = MaterialTheme.typography.titleSmall)
            if (!st.finished) {
                Text("새 책마다 가운데쯤 3쪽의 글자를 폰에서 읽어 보는 중 (${st.done}/${st.total}) ${st.current}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(progress = { if (st.total > 0) st.done.toFloat() / st.total else 0f }, modifier = Modifier.fillMaxWidth())
            }
            if (st.finished || shown.isNotEmpty()) {
                Text(
                    when {
                        st.finished && st.total == 0 -> "새로 검사할 책이 없어요 (한 번 검사한 책·영상·번역한 책은 빼요)"
                        shown.isEmpty() -> "새로 검사한 책 중 한국어가 없는 책이 없어요"
                        else -> "한국어가 안 보이는 책 ${shown.size}권"
                    } + (if (failed > 0) " · 검사 못 한 책 ${failed}권" else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (oldCount > 0 && st.finished) TextButton(onClick = { showOld = !showOld }) {
                    Text(if (showOld) "이번에 찾은 책만" else "예전에 찾은 책도 보기 (${oldCount}권)")
                }
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    for (b in shown) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { chosen = if (b.id in chosen) chosen - b.id else chosen + b.id },
                    ) {
                        androidx.compose.material3.Checkbox(checked = b.id in chosen, onCheckedChange = { chosen = if (it) chosen + b.id else chosen - b.id })
                        Text("${b.title} (${b.imageCount}쪽)", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (st.finished && chosen.isNotEmpty()) Button(onClick = {
                    for (id in shown.map { it.id }.filter { it in chosen }) TranslateWorker.enqueue(context, id)
                    android.widget.Toast.makeText(context, "${chosen.size}권을 맡겼어요. 한 권씩 차례로 해요", android.widget.Toast.LENGTH_LONG).show()
                    LangScan.close()
                }) { Text("${chosen.size}권 한꺼번에 번역 맡기기") }
                if (!st.finished) TextButton(onClick = { LangScan.cancel() }) { Text("멈추기") }
                else TextButton(onClick = { LangScan.close() }) { Text("닫기") }
            }
        }
    }
}

/** 돌려받은 번역 ZIP 미리 보기: 원본 ↔ 번역본을 나란히, 적용할 쪽 고르기 */
@Composable
private fun AiImportPreview(imp: AiZipExchange.Import, onClose: () -> Unit, onApply: (List<AiZipExchange.Match>) -> Unit) {
    var chosen by remember(imp) { mutableStateOf(imp.matches.map { it.pageNo }.toSet()) }
    var zoom by remember { mutableStateOf<File?>(null) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("번역 ZIP 확인", style = MaterialTheme.typography.titleLarge)
                Text(imp.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "맞춘 쪽 ${imp.matches.size}쪽" +
                        (if (imp.unmatched > 0) " · 책에 없는 쪽 번호 ${imp.unmatched}개(빼고 적용)" else "") +
                        (if (imp.missingPages > 0) " · 번역본이 없는 쪽 ${imp.missingPages}쪽" else "") +
                        ". 왼쪽 원본, 오른쪽 번역본. 누르면 크게 보여요. 적용하면 그 쪽의 번역본이 이것으로 바뀌어요.",
                    style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(imp.matches, key = { it.pageNo }) { m ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.Checkbox(checked = m.pageNo in chosen, onCheckedChange = { chosen = if (it) chosen + m.pageNo else chosen - m.pageNo })
                                Text("${m.pageNo}쪽", style = MaterialTheme.typography.bodyMedium)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val ctx = LocalContext.current
                                val orig = remember(m) { File(io.github.arcadownloader.viewer.ViewCache.dir(ctx, m.image.archiveId), m.image.fileName).takeIf { it.isFile } ?: m.image.thumbFile() }
                                coil.compose.AsyncImage(
                                    model = orig, contentDescription = "원본", contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                    modifier = Modifier.weight(1f).heightIn(max = 360.dp).clickable { orig?.let { zoom = it } },
                                )
                                coil.compose.AsyncImage(
                                    model = m.file, contentDescription = "번역본", contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                    modifier = Modifier.weight(1f).heightIn(max = 360.dp).clickable { zoom = m.file },
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { chosen = if (chosen.size == imp.matches.size) emptySet() else imp.matches.map { it.pageNo }.toSet() }) {
                        Text(if (chosen.size == imp.matches.size) "모두 풀기" else "모두 고르기")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("적용 안 함") }
                    Button(onClick = { onApply(imp.matches.filter { it.pageNo in chosen }) }, enabled = chosen.isNotEmpty()) { Text("${chosen.size}쪽 적용") }
                }
            }
        }
    }
    zoom?.let { f ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { zoom = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clickable { zoom = null }) {
                coil.compose.AsyncImage(model = f, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
    }
}
