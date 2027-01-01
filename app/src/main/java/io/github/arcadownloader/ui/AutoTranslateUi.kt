package io.github.arcadownloader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.MachineTranslate
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.AutoTrConfig
import io.github.arcadownloader.viewer.AutoLine
import io.github.arcadownloader.viewer.AutoModels
import io.github.arcadownloader.viewer.AutoTranslate
import io.github.arcadownloader.viewer.AutoTranslators
import io.github.arcadownloader.viewer.Translations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [번역] 탭의 자동 역식 칸: 책 고르기, 번역기 설정, 진행 */
@Composable
internal fun AutoTranslateCard(onPick: () -> Unit, /** 번역본이 있는 책이 있을 때만 */ onManage: (() -> Unit)?) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val cfg by app.settings.autoTr.collectAsState(AutoTrConfig())
    val state by AutoTranslate.state.collectAsState()
    var setup by remember { mutableStateOf(false) }
    var showing by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("자동 역식", style = MaterialTheme.typography.titleMedium)
            Text(
                "책을 고르면 폰에서 말풍선을 찾아 글자를 읽고, 번역해서 말풍선에 넣어요. 그림은 어디에도 보내지 않고 대사 글자만 번역기로 보내요. 그림 위 효과음은 기본으로 원본 그대로 둬요.",
                style = MaterialTheme.typography.bodySmall,
            )
            val names = listOfNotNull("Gemini".takeIf { cfg.geminiKey.isNotBlank() }, "DeepL".takeIf { cfg.deeplKey.isNotBlank() }, "Azure".takeIf { cfg.azureKey.isNotBlank() }, "폰 안 번역")
            Text("번역기: " + names.joinToString(" → "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPick) { Text("책 고르기") }
                TextButton(onClick = { setup = true }) { Text("번역기 설정") }
            }
            onManage?.let { androidx.compose.material3.OutlinedButton(onClick = it) { Text("대사 고치기 · 원본으로 되돌리기") } }
            state?.let { s ->
                Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(s.message + if (s.total > 0) " (${s.done}/${s.total}쪽)" else "", style = MaterialTheme.typography.bodySmall)
                if (!s.finished) {
                    if (s.total > 0) LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                for (n in s.notes) Text("· $n", style = MaterialTheme.typography.bodySmall)
                if (s.finished) s.result?.let { r -> Button(onClick = { showing = r }) { Text("결과 보기") } }
                TextButton(onClick = { if (s.finished) AutoTranslate.state.value = null else AutoTranslate.cancel(context) }) { Text(if (s.finished) "닫기" else "멈추기") }
            }
        }
    }
    if (setup) AutoSetupDialog(cfg) { setup = false }
    showing?.let { (book, page) -> AutoEditDialog(book, page) { showing = null } }
}

@Composable
private fun AutoSetupDialog(cfg: AutoTrConfig, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val scope = rememberCoroutineScope()
    var c by remember { mutableStateOf(cfg) }
    var check by remember { mutableStateOf<String?>(null) }
    var azure by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("번역기 설정") },
        text = {
            Column(Modifier.imePadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("키는 이 폰의 앱 저장소에만 둬요. DeepL 키 하나만 넣어도 돼요.", style = MaterialTheme.typography.bodySmall)
                KeyField("DeepL 키", c.deeplKey) { c = c.copy(deeplKey = it) }
                TextButton(enabled = c.deeplKey.isNotBlank() && check != "확인 중…", onClick = {
                    check = "확인 중…"
                    scope.launch {
                        check = runCatching { AutoTranslators.deeplUsage(app.http, c.deeplKey) }.fold(
                            { u -> if (u == null) "이 키로 연결되지 않아요" else "연결됐어요 · %,d / %,d자 씀".format(u.first, u.second) },
                            { "확인하지 못했어요: ${it.message?.take(60)}" },
                        )
                    }
                }) { Text("DeepL 키·남은 글자 확인") }
                check?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                KeyField("Azure 번역 키 (선택, DeepL 다음)", c.azureKey) { c = c.copy(azureKey = it) }
                if (c.azureKey.isNotBlank()) {
                    OutlinedTextField(c.azureRegion, { c = c.copy(azureRegion = it) }, label = { Text("Azure 지역 (예: koreacentral)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    TextButton(enabled = azure != "확인 중…", onClick = {
                        azure = "확인 중…"
                        scope.launch {
                            azure = runCatching { AutoTranslators.azureCheck(app.http, c.azureKey, c.azureRegion) }.fold(
                                { code -> when (code) { 200 -> "연결됐어요"; 401 -> "키나 지역이 맞지 않아요. Azure 포털의 [키 및 엔드포인트]에서 키 1과 위치/지역을 그대로 넣어 주세요"; 403 -> "이번 달 무료 한도를 다 썼거나 막힌 키예요"; else -> "확인하지 못했어요 (HTTP $code)" } },
                                { "확인하지 못했어요: ${it.javaClass.simpleName}" },
                            )
                        }
                    }) { Text("Azure 키 확인") }
                    azure?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                }
                KeyField("Gemini 키 (선택, 가장 먼저 씀)", c.geminiKey) { c = c.copy(geminiKey = it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("그림 위 글자·효과음도 번역\n(지운 자리가 흐려져요)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(c.artText, { c = c.copy(artText = it) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !c.roundFont, onClick = { c = c.copy(roundFont = false) }, label = { Text("굵은 고딕") })
                    FilterChip(selected = c.roundFont, onClick = { c = c.copy(roundFont = true) }, label = { Text("둥근 글꼴") })
                }
            }
        },
        confirmButton = { Button(onClick = { scope.launch { app.settings.setAutoTr(c); onClose() } }) { Text("저장") } },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())

/** 시작 전 확인: 원문 언어, 처음 받는 모델 크기 */
@Composable
internal fun AutoStartDialog(ids: List<Long>, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val cfg by app.settings.autoTr.collectAsState(AutoTrConfig())
    var count by remember { mutableStateOf(0) }
    var one by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf("") }
    LaunchedEffect(ids) {
        if (ids.size == 1) {
            count = withContext(Dispatchers.IO) { app.database.archiveDao().images(ids[0]).count { !io.github.arcadownloader.core.FileNames.isVideo(it.fileName) } }
            page = (count / 2).coerceAtLeast(1).toString()
        }
    }
    var from by remember { mutableStateOf<MachineTranslate.Source?>(null) }
    var memo by remember { mutableStateOf("") }
    LaunchedEffect(ids) { if (ids.size == 1) memo = withContext(Dispatchers.IO) { AutoTranslate.memo(app, ids[0]) } }
    val pageNo = page.toIntOrNull()?.takeIf { it in 1..count }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("자동 역식") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!AutoModels.ready(app)) Text("처음 한 번 글자 읽기 모델(약 ${AutoModels.DOWNLOAD_MB}MB)을 받아요. 다른 언어가 처음 나오면 그 언어를 알아보느라 더 받아요 (러시아어 약 21MB, 태국어 약 28MB). 원문 언어를 직접 고르면 그 언어 것만 받아요.", style = MaterialTheme.typography.bodySmall)
                if (cfg.deeplKey.isBlank() && cfg.azureKey.isBlank() && cfg.geminiKey.isBlank()) {
                    Text("번역기 키가 없어서 폰 안 번역으로 해요. 품질이 낮으니 [번역기 설정]에서 DeepL 키를 먼저 넣는 걸 추천해요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (ids.size == 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !one, onClick = { one = false }, label = { Text("책 전체") })
                        FilterChip(selected = one, onClick = { one = true }, label = { Text("한 쪽만 해보기") })
                    }
                    if (one) OutlinedTextField(
                        page, { v -> page = v.filter(Char::isDigit).take(4) }, label = { Text("몇 번째 쪽 (1~$count)") }, singleLine = true, isError = pageNo == null,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (ids.size == 1) MemoField(memo) { memo = it }
                Text("원문 언어", style = MaterialTheme.typography.titleSmall)
                LanguagePicker(from) { from = it }
            }
        },
        confirmButton = {
            Button(enabled = !one || pageNo != null, onClick = { if (ids.size == 1) AutoTranslate.setMemo(app, ids[0], memo); AutoTranslate.start(context, ids, from, if (one) pageNo ?: 0 else 0); onClose() }) { Text("시작") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}

/** 원문 언어: 자동 + 자주 쓰는 다섯, 나머지는 [다른 언어] 안에 */
@Composable
private fun LanguagePicker(from: MachineTranslate.Source?, onChange: (MachineTranslate.Source?) -> Unit) {
    val all = MachineTranslate.Source.entries
    val main = all.take(5)
    var more by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = from == null, onClick = { onChange(null) }, label = { Text("자동") })
        for (s in main) FilterChip(selected = from == s, onClick = { onChange(s) }, label = { Text(s.label) })
        androidx.compose.foundation.layout.Box {
            FilterChip(selected = from != null && from !in main, onClick = { more = true }, label = { Text(from?.takeIf { it !in main }?.label ?: "다른 언어") })
            androidx.compose.material3.DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                for (s in all.drop(5)) androidx.compose.material3.DropdownMenuItem(text = { Text(s.label) }, onClick = { onChange(s); more = false })
            }
        }
    }
}

@Composable
private fun MemoField(value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, label = { Text("인물·말투 메모 (선택)") }, placeholder = { Text("예) 유이: 여고생, 반말\n선생님에게는 존댓말\n悠真 = 유마") },
    minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth(),
)

/** 전에 자동 역식한 책을 원본으로 되돌리지 않고 다시 번역 (여러 권 가능) */
@Composable
internal fun RetranslateDialog(ids: List<Long>, /** 고른 책 중 자동 역식한 적이 없어 빼는 책 수 */ skipped: Int = 0, onClose: () -> Unit, onStarted: () -> Unit = {}) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val cfg by app.settings.autoTr.collectAsState(AutoTrConfig())
    /** (예전 방식 쪽 수, 모든 쪽 수) */
    var pages by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var again by remember { mutableStateOf(AutoTranslate.Again.OLD) }
    var letters by remember { mutableStateOf<Int?>(null) }
    var left by remember { mutableStateOf<Long?>(null) }
    var from by remember { mutableStateOf<MachineTranslate.Source?>(null) }
    var memo by remember { mutableStateOf("") }
    LaunchedEffect(ids) {
        val n = withContext(Dispatchers.IO) { ids.map { AutoTranslate.againCount(app, it) }.let { l -> l.sumOf { it.first } to l.sumOf { it.second } } }
        if (n.first == 0) again = AutoTranslate.Again.ALL
        pages = n
        if (ids.size == 1) memo = withContext(Dispatchers.IO) { AutoTranslate.memo(app, ids[0]) }
    }
    LaunchedEffect(ids, again) { letters = null; letters = withContext(Dispatchers.IO) { ids.sumOf { AutoTranslate.againLetters(app, it, again) } } }
    // 남은 글자를 물어보는 것은 글자 수에 안 들어감
    LaunchedEffect(cfg.deeplKey) { if (cfg.deeplKey.isNotBlank()) left = runCatching { AutoTranslators.deeplUsage(app.http, cfg.deeplKey) }.getOrNull()?.let { (it.second - it.first).coerceAtLeast(0) } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (ids.size == 1) "이 책을 재번역할까요?" else "${ids.size}권을 재번역할까요?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("원본을 새로 받아 글자부터 읽고 번역해서 지금 번역본과 바꿔요. 바뀔 때까지는 지금 번역본이 그대로 보여요.\n직접 고친 대사도 새 번역으로 바뀌어요. AI 앱에서 번역해 가져온 쪽은 안 건드려요.", style = MaterialTheme.typography.bodySmall)
                if (skipped > 0) Text("고른 책 중 ${skipped}권은 자동 역식한 적이 없어서 빼요.", style = MaterialTheme.typography.bodySmall)
                pages?.let { (old, all) ->
                    if (all == 0) Text("자동 역식으로 번역한 쪽이 없어요.")
                    else Column {
                        if (old > 0) FilterChip(selected = again == AutoTranslate.Again.OLD, onClick = { again = AutoTranslate.Again.OLD }, label = { Text("예전 방식으로 한 쪽만 (${old}쪽)") })
                        if (old < all) FilterChip(selected = again == AutoTranslate.Again.ALL, onClick = { again = AutoTranslate.Again.ALL }, label = { Text("자동 역식한 쪽 전부 (${all}쪽)") })
                    }
                }
                letters?.takeIf { it > 0 }?.let { n ->
                    Text("번역기로 보낼 글자: 약 %,d자".format(n) + (left?.let { " · DeepL 남은 글자 %,d자".format(it) } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    if (left != null && left!! < n && cfg.geminiKey.isBlank()) Text("DeepL 글자가 모자랄 수 있어요. 다 쓰면 거기서 멈추고, 남은 쪽은 지금 번역 그대로 둬요." + if (again == AutoTranslate.Again.OLD) " 나중에 다시 누르면 이어서 해요." else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (ids.size == 1) MemoField(memo) { memo = it }
                Text("원문 언어", style = MaterialTheme.typography.titleSmall)
                LanguagePicker(from) { from = it }
            }
        },
        confirmButton = {
            Button(enabled = (pages?.second ?: 0) > 0, onClick = {
                if (ids.size == 1) AutoTranslate.setMemo(app, ids[0], memo)
                AutoTranslate.start(context, ids, from, again = again)
                onClose(); onStarted()
            }) { Text("재번역") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}

/** 읽어 둔 대사를 새로 번역 (글자 읽기는 다시 안 함) */
@Composable
private fun RedoDialog(archiveId: Long, onClose: () -> Unit, onStarted: () -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    var memo by remember { mutableStateOf("") }
    var reread by remember { mutableStateOf(false) }
    var from by remember { mutableStateOf<MachineTranslate.Source?>(null) }
    LaunchedEffect(archiveId) { memo = withContext(Dispatchers.IO) { AutoTranslate.memo(app, archiveId) } }
    var chat by remember { mutableStateOf(false) }
    if (chat) { ChatDialog(archiveId, memo, onClose = { chat = false }, onStarted = onStarted); return }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("이 책 대사를 다시 번역할까요?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("읽어 둔 원문을 새로 번역해서 다시 넣어요. 직접 고친 대사도 새 번역으로 바뀌고, 번역기 글자 수를 다시 써요.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("글자도 다시 읽기\n(엉뚱하게 읽혔거나 빠진 대사가 있을 때)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(reread, { reread = it })
                }
                if (reread) LanguagePicker(from) { from = it }
                MemoField(memo) { memo = it }
                androidx.compose.material3.OutlinedButton(enabled = !reread, onClick = { AutoTranslate.setMemo(app, archiveId, memo); chat = true }, modifier = Modifier.fillMaxWidth()) { Text("AI 앱으로 대사만 번역 (말투가 더 자연스러움)") }
            }
        },
        confirmButton = { Button(onClick = { AutoTranslate.setMemo(app, archiveId, memo); AutoTranslate.start(context, listOf(archiveId), from, redo = true, reread = reread); onStarted() }) { Text("다시 번역") } },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}

/** 대사 글자만 복사 → AI 앱에서 번역 → 답을 복사해 돌아와 넣기 */
@Composable
private fun ChatDialog(archiveId: Long, memo: String, onClose: () -> Unit, onStarted: () -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val scope = rememberCoroutineScope()
    val clip = remember { context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager }
    var all by remember { mutableStateOf<List<Triple<ArchiveImage, Int, AutoLine>>?>(null) }
    var title by remember { mutableStateOf("") }
    var got by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(archiveId) {
        title = withContext(Dispatchers.IO) { app.database.archiveDao().get(archiveId)?.title.orEmpty() }
        all = AutoTranslate.chatLines(app, archiveId)
    }
    val lines = all.orEmpty()
    val parts = remember(all) { io.github.arcadownloader.core.ChatTranslate.parts(lines.mapIndexed { i, t -> io.github.arcadownloader.core.ChatTranslate.Line(i + 1, t.first.idx, t.third.source) }) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("AI 앱으로 대사만 번역") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("① [복사]를 누르고 Claude·ChatGPT·Gemini 앱에 붙여넣기\n② 답을 통째로 복사해서 돌아오기\n③ [복사한 답 넣기]\n\n그림은 안 가고 대사 글자만 가요. 묶음이 여러 개면 같은 대화에 차례로 하세요.", style = MaterialTheme.typography.bodySmall)
                if (all != null && lines.isEmpty()) Text("읽어 둔 대사가 없어요.")
                parts.forEachIndexed { i, p ->
                    val n = p.count { it.no in got }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}/${parts.size} 묶음 · 대사 ${p.size}개" + (if (n == p.size) " ✓" else if (n > 0) " · ${n}개 받음" else ""), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            clip.setPrimaryClip(android.content.ClipData.newPlainText("만화 대사", io.github.arcadownloader.core.ChatTranslate.prompt(p, i + 1, parts.size, title, memo)))
                            message = "${i + 1}번 묶음을 복사했어요. AI 앱에 붙여넣으세요"
                        }) { Text("복사") }
                    }
                }
                Button(enabled = lines.isNotEmpty(), modifier = Modifier.fillMaxWidth(), onClick = {
                    val text = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    val found = if (text.startsWith("만화 대사를 한국어로 번역해 줘")) emptyMap() else io.github.arcadownloader.core.ChatTranslate.parse(text, lines.size)
                    got = got + found
                    message = if (found.isEmpty()) "복사한 글에서 번역을 못 찾았어요. AI 답을 통째로 복사해 주세요" else "대사 ${found.size}개를 받았어요 (모두 ${got.size}/${lines.size}개)"
                }) { Text("복사한 답 넣기") }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                if (got.isNotEmpty() && got.size < lines.size) Text("안 받은 대사는 지금 번역 그대로 둬요.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(enabled = got.isNotEmpty(), onClick = { scope.launch { AutoTranslate.applyChat(app, archiveId, lines, got); onStarted() } }) { Text("${got.size}개 적용") } },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}

/** 대사 고치기: 쪽마다 원문과 번역을 보여 주고, 고친 쪽만 다시 식자 */
@Composable
internal fun AutoEditDialog(archiveId: Long, firstPage: Long? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val scope = rememberCoroutineScope()
    val version by Translations.version.collectAsState()
    var pages by remember { mutableStateOf<List<ArchiveImage>?>(null) }
    var at by remember { mutableStateOf(0) }
    var lines by remember { mutableStateOf<List<AutoLine>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var redo by remember { mutableStateOf(false) }
    if (redo) RedoDialog(archiveId, onClose = { redo = false }, onStarted = onClose)
    LaunchedEffect(archiveId) {
        pages = withContext(Dispatchers.IO) {
            val has = AutoTranslate.pagesWithLines(app, archiveId) + Translations.localIds(app, archiveId) + Translations.originals(app, archiveId).keys
            app.database.archiveDao().images(archiveId).filter { it.id in has }.sortedBy { it.idx }
        }.also { list -> at = list.indexOfFirst { it.id == firstPage }.coerceAtLeast(0) }
    }
    val img = pages?.getOrNull(at)
    LaunchedEffect(img?.id) {
        message = null
        lines = img?.let { withContext(Dispatchers.IO) { AutoTranslate.lines(app, archiveId, it.id) } }.orEmpty()
    }
    FullScreenDialog(onDismiss = onClose, background = MaterialTheme.colorScheme.surface, dismissOnClickOutside = false) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("쪽마다 보기", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { redo = true }, enabled = !busy) { Text("책 전체 다시 번역") }
                    TextButton(onClick = onClose) { Text("닫기") }
                }
                if (pages?.isEmpty() == true) Text("번역본이 있는 쪽이 없어요.")
                if (img != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { at-- }, enabled = at > 0 && !busy) { Text("이전 쪽") }
                        Text("${img.idx}쪽", modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        TextButton(onClick = { at++ }, enabled = at < pages!!.lastIndex && !busy) { Text("다음 쪽") }
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            val pic = remember(img.id, version) { Translations.rendered(app, archiveId, img.id) ?: Translations.thumb(archiveId, img.id) ?: img.thumbPath?.let { java.io.File(it) } }
                            coil.compose.AsyncImage(
                                model = coil.request.ImageRequest.Builder(context).data(pic).memoryCacheKey("auto-${img.id}-$version").build(),
                                contentDescription = "번역본", modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                            )
                        }
                        itemsIndexed(lines) { i, l ->
                            OutlinedTextField(
                                l.ko, { v -> lines = lines.toMutableList().also { it[i] = l.copy(ko = v) } },
                                label = { Text(l.source, maxLines = 2, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.fillMaxWidth(),
                            )
                            if (!l.drawn && l.source != AutoTranslate.UNREAD && l.ko.isBlank()) Text("번역하지 못해 원본 그대로 뒀어요. 직접 적어 넣을 수 있어요.", style = MaterialTheme.typography.bodySmall)
                            else if (!l.drawn && l.source != AutoTranslate.UNREAD) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("그림 위 글자라 안 넣었어요. 넣을까요?", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                Switch(l.force, { v -> lines = lines.toMutableList().also { it[i] = l.copy(force = v) } })
                            }
                        }
                    }
                    if (lines.isNotEmpty()) Text("칸을 비우면 그 대사는 원본 그대로 둬요", style = MaterialTheme.typography.bodySmall)
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                message = try {
                                    withContext(Dispatchers.IO) { io.github.arcadownloader.viewer.TranslationUpload.restorePage(app, archiveId, img.id) }
                                    "이 쪽을 원본으로 돌렸어요"
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "못 돌렸어요: ${e.message?.take(80)}" }
                                busy = false
                            }
                        }) { Text("원본으로") }
                        Spacer(Modifier.weight(1f))
                        Button(enabled = !busy && lines.isNotEmpty(), onClick = {
                            busy = true; message = "다시 식자하는 중…"
                            scope.launch {
                                message = try {
                                    AutoTranslate.retypeset(app, archiveId, img.id, lines)
                                    lines = withContext(Dispatchers.IO) { AutoTranslate.lines(app, archiveId, img.id) }.orEmpty()
                                    "바꿨어요"
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "못 바꿨어요: ${e.message?.take(80)}" }
                                busy = false
                            }
                        }) { Text("다시 식자") }
                    }
                }
            }
        }
    }
}
