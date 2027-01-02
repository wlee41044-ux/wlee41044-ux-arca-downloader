package io.github.arcadownloader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.viewer.AiZipExchange
import io.github.arcadownloader.viewer.LangScan
import io.github.arcadownloader.viewer.Translations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 작업실의 번역 작업들(자동 역식·AI 번역·번역본·외국어 찾기)이 같이 쓰는 내용. 다른 AI 앱(ChatGPT·Gemini·Claude 등)으로 번역.
 * 책을 ZIP(쪽 그림 + 작업 지시서)으로 만들어 보내고, 돌려받은 ZIP 을 가져와 원본과 비교한 뒤 적용.
 * [한국어 없는 만화 찾기]로 번역할 책을 골라 한꺼번에 ZIP 으로. 적용한 번역본은 책 읽기 위 [번역본]/[원본] 으로 전환.
 */
@Composable
fun TranslateScreen(
    archiveVm: ArchiveViewModel,
    /** 작업실에서 고른 작업: 자동 역식 / AI 번역(ZIP) / 번역본 / 외국어 찾기 */
    part: Job,
    onPart: (Job) -> Unit,
    onRead: (Long) -> Unit,
    /** 보관함에서 고른 책 (번역하기) */
    request: List<Long>? = null,
    onRequestTaken: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val scope = rememberCoroutineScope()
    val books by archiveVm.translatable.collectAsStateWithLifecycle()
    val exportState by AiZipExchange.export.collectAsState()
    val madeList by AiZipExchange.made.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { AiZipExchange.loadMade(app) } }
    val scanState by LangScan.state.collectAsState()
    var importState by remember { mutableStateOf<AiZipExchange.Import?>(null) }
    var importBusy by remember { mutableStateOf(false) }
    /** 이미지 시트에서 여러 권이 나왔을 때 다음에 볼 것들 */
    var importQueue by remember { mutableStateOf<List<AiZipExchange.Import>>(emptyList()) }
    fun nextImport() {
        if (importQueue.isNotEmpty()) { importState = importQueue.first(); importQueue = importQueue.drop(1) }
        else { importState = null; AiZipExchange.discardImport(app) }
    }
    /** 책 → 번역본이 있는 쪽 수 */
    var doneCounts by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var refresh by remember { mutableStateOf(0) }
    val trVersion by Translations.version.collectAsState()
    val routes by archiveVm.translationOf.collectAsStateWithLifecycle()
    /** 재번역할 책들 */
    var againFor by remember { mutableStateOf<List<Long>?>(null) }
    LaunchedEffect(refresh, importState, trVersion) { doneCounts = withContext(Dispatchers.IO) { Translations.counts(app) } }
    // 폰에만 있는 번역본은 텔레그램에 올려 원본 대신 쓰게 (텔레그램이 연결돼 있을 때만, 이 화면을 열 때)
    val uploadStatus by io.github.arcadownloader.viewer.TranslationUpload.status.collectAsState()
    LaunchedEffect(Unit) { io.github.arcadownloader.viewer.TranslationUpload.startAll(app) }
    var picking by remember { mutableStateOf<PickMode?>(null) }
    /** 몇 쪽씩 나눌지 물어볼 책들 */
    var chunkFor by remember { mutableStateOf<List<Long>?>(null) }
    var removing by remember { mutableStateOf<Long?>(null) }
    /** 자동 역식할 책들 / 대사를 고칠 책 */
    var autoFor by remember { mutableStateOf<List<Long>?>(null) }
    var editing by remember { mutableStateOf<Long?>(null) }
    var managing by remember { mutableStateOf(false) }
    /** "이미 한국어·번역됨" 으로 정한 책 */
    val marked by io.github.arcadownloader.viewer.NoTranslate.ids.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { io.github.arcadownloader.viewer.NoTranslate.load(app) } }
    LaunchedEffect(request) {
        if (!request.isNullOrEmpty()) {
            chunkFor = request
            onRequestTaken()
        }
    }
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
                if (imp.archiveId == null) picking = PickMode.IMPORT
            } catch (e: Exception) {
                android.widget.Toast.makeText(context, e.message ?: "ZIP 을 읽지 못했어요", android.widget.Toast.LENGTH_LONG).show()
            } finally {
                importBusy = false
            }
        }
    }
    val sheetLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            importBusy = true
            try {
                val r = io.github.arcadownloader.viewer.AiSheets.readImages(app, uris)
                val found = r.imports.filter { it.matches.isNotEmpty() }
                val notes = buildList {
                    if (r.unknown > 0) add("어느 시트인지 모르는 그림 ${r.unknown}장")
                    if (r.unchanged > 0) add("번역 안 된 원본 시트 ${r.unchanged}장은 뺐어요")
                    addAll(r.short)
                }
                if (found.isEmpty()) {
                    android.widget.Toast.makeText(context, (listOf("맞는 시트가 없어요") + notes).joinToString(" · "), android.widget.Toast.LENGTH_LONG).show()
                } else {
                    importState = found.first(); importQueue = found.drop(1)
                    if (notes.isNotEmpty()) android.widget.Toast.makeText(context, notes.joinToString(" · "), android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                android.widget.Toast.makeText(context, e.message ?: "그림을 읽지 못했어요", android.widget.Toast.LENGTH_LONG).show()
            } finally {
                importBusy = false
            }
        }
    }
    var savingImage by remember { mutableStateOf<File?>(null) }
    val saveImageLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { uri ->
        val f = savingImage
        savingImage = null
        if (uri != null && f != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null }.getOrDefault(false)
            }
            android.widget.Toast.makeText(context, if (ok) "저장했어요" else "저장하지 못했어요", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    // 다운로드 폴더 자동 찾기: 화면으로 돌아올 때마다 번역 코드(N[MGTL])가 붙은 ZIP 을 찾아 바로 적용
    var access by remember { mutableStateOf(AiZipExchange.hasFileAccess(context)) }
    var resumeTick by remember { mutableStateOf(0) }
    var autoMsgs by remember { mutableStateOf<List<String>>(emptyList()) }
    var autoBusy by remember { mutableStateOf(false) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(resumeTick) {
        access = AiZipExchange.hasFileAccess(context)
        if (access && !autoBusy) {
            autoBusy = true
            val r = runCatching { AiZipExchange.autoScan(app) }.getOrDefault(emptyList())
            autoBusy = false
            if (r.isNotEmpty()) { autoMsgs = r; refresh++ }
        }
    }
    val readPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { resumeTick++ }
    val rows = books.filter { (doneCounts[it.id] ?: 0) > 0 }

    val list = androidx.compose.runtime.key(part) { androidx.compose.foundation.lazy.rememberLazyListState() }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (part != Job.SCAN) uploadStatus?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) } }
        // 돌려받은 ZIP 을 방금 자동으로 적용했으면 어느 작업에서든 알려 줌 (AI 번역은 아래 칸에)
        if (part != Job.AI && autoMsgs.isNotEmpty()) item { Text(autoMsgs.joinToString("\n") { "· $it" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        if (part == Job.AUTO) item {
                AutoTranslateCard(
                    onPick = { picking = PickMode.AUTO },
                    onManage = if (rows.isEmpty()) null else ({ if (rows.size == 1) editing = rows[0].id else managing = true }),
                )
        }
        if (part == Job.AI) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("ChatGPT·Gemini·Claude 같은 AI 앱에 책을 ZIP 으로 보내면, 안에 든 지시서대로 글자를 지운 자리를 다시 그리고 효과음까지 한국어로 그려 넣어 ZIP 으로 돌려줘요.", style = MaterialTheme.typography.bodyMedium)
                InkButton(onClick = { picking = PickMode.ZIP }, enabled = exportState?.finished != false, modifier = Modifier.fillMaxWidth()) { Text("보낼 ZIP 만들기") }
                PartTitle("돌려받은 뒤")
                Text("원본과 비교해 보고 적용할 쪽을 고를 수 있어요. 적용한 책은 읽을 때 위 [번역본]/[원본] 으로 바꿔 봐요.", style = MaterialTheme.typography.bodyMedium)
                InkOutlined(
                    onClick = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    enabled = !importBusy, modifier = Modifier.fillMaxWidth(),
                ) { Text(if (importBusy) "읽는 중…" else "번역 ZIP 가져오기") }
                InkOutlined(onClick = { sheetLauncher.launch(arrayOf("image/*")) }, enabled = !importBusy, modifier = Modifier.fillMaxWidth()) { Text("번역 이미지(시트) 가져오기") }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("돌려받은 ZIP 자동 적용", style = MaterialTheme.typography.titleSmall)
                        if (!access) {
                            Text(
                                "AI 앱이 돌려준 「(한국어 제목) 0003[MGTL].zip」 처럼 번역 코드가 붙은 ZIP 을 다운로드 폴더에서 찾아 바로 적용해요. 다른 앱이 받은 파일을 읽으려면 [허용하기] → \"모든 파일 접근 허용\" 을 켜 주세요. (안 켜도 [번역 ZIP 가져오기]로 직접 넣을 수 있어요)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            InkOutlined(onClick = {
                                if (android.os.Build.VERSION.SDK_INT >= 30) {
                                    val i = android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))
                                    runCatching { context.startActivity(i) }.onFailure {
                                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                    }
                                } else readPermission.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                            }) { Text("허용하기") }
                        } else {
                            Text(
                                if (autoBusy) "다운로드 폴더에서 찾는 중…" else "번역 화면을 열 때마다 다운로드 폴더에서 번역 코드(예 0001[MGTL])가 붙은 ZIP 을 찾아 바로 적용해요.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            for (m in autoMsgs) Text("· $m", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = { resumeTick++ }, enabled = !autoBusy) { Text("지금 찾기") }
                        }
                    }
                }
            }
        }
        if (part == Job.SCAN) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("책마다 가운데쯤 3쪽을 폰에서 읽어 보고, 한국어가 아닌 책을 골라 줘요. 이미 번역한 책은 빼요.", style = MaterialTheme.typography.bodyMedium)
                InkButton(
                    onClick = { LangScan.start(app, books, skip = doneCounts.filterValues { it > 0 }.keys + marked) },
                    enabled = scanState?.finished != false, modifier = Modifier.fillMaxWidth(),
                ) { Text("한국어 없는 만화 찾기") }
            }
        }
        if (part == Job.SCAN) scanState?.let { st -> item { LangScanCard(st, books.filter { it.id !in marked }, doneCounts, onZip = { ids -> chunkFor = ids }) } }
        if (part == Job.AI) exportState?.let { ex ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("만들기 · ${ex.title}", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (!ex.finished) {
                            Text("${ex.message} (${ex.done}/${ex.total}쪽)", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            CardProgress(if (ex.total > 0) ex.done.toFloat() / ex.total else 0f, Modifier.fillMaxWidth())
                        } else if (ex.zips.isNotEmpty()) {
                            Text("다 만들었어요. 아래 「보낼 번역 파일」 에 있어요 (지울 때까지 남아요).", style = MaterialTheme.typography.bodySmall)
                        }
                        for (e in ex.errors) Text("못 만듦 · $e", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { AiZipExchange.cancelExport(app) }) { Text(if (ex.finished) "닫기" else "멈추기") }
                    }
                }
            }
        }
        if (part == Job.AI && !madeList.isNullOrEmpty()) item { PartTitle("보낼 번역 파일") }
        if (part == Job.AI) items(madeList.orEmpty(), key = { "made-${it.archiveId}" }) { m ->
            MadeCard(
                m, done = doneCounts[m.archiveId] ?: 0,
                onSaveZip = { z -> savingZip = z; saveLauncher.launch(z.name) },
                onSaveImage = { f -> savingImage = f; saveImageLauncher.launch(f.name) },
                onDelete = { AiZipExchange.deleteMade(app, m.archiveId) },
            )
        }
        if (part == Job.DONE && rows.isEmpty()) item { Text("아직 번역본이 있는 책이 없어요. [자동 역식]이나 [AI 번역]으로 만들면 여기 모여요.", modifier = Modifier.padding(vertical = 16.dp)) }
        if (part == Job.DONE) items(rows, key = { it.id }) { b ->
            Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    CutCover(b.id.toInt() % 50 + 60, Modifier.width(84.dp).height(116.dp)) { BookCover(b.id, trVersion) }
                    Column(Modifier.weight(1f).heightIn(min = 116.dp)) {
                        Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val code = AiZipExchange.codeOf(app, b.id)?.let { " · 번역 코드 " + io.github.arcadownloader.core.AiZip.code(it) }.orEmpty()
                        Text("번역본 ${doneCounts[b.id] ?: 0} / ${b.imageCount}쪽$code", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f).heightIn(min = 8.dp))
                        InkButton(onClick = { onRead(b.id) }, modifier = Modifier.fillMaxWidth()) { Text("번역본 읽기") }
                    }
                }
                TextButton(onClick = { editing = b.id }) { Text("쪽마다 보기 · 대사 고치기 · 원본으로") }
                Row {
                    TextButton(onClick = { chunkFor = listOf(b.id) }, enabled = exportState?.finished != false) { Text("ZIP 다시 만들기") }
                    TextButton(onClick = { removing = b.id }) { Text("번역 지우기", color = MaterialTheme.colorScheme.error) }
                }
                HorizontalDivider()
            }
        }
    }

    when (picking) {
        // 번역할 책 고르기: 여러 권 (꾹 누르기)
        PickMode.ZIP, PickMode.AUTO -> {
            val auto = picking == PickMode.AUTO
            TranslateBookPicker(books, doneCounts, action = if (auto) "역식하기" else "ZIP 만들기", onClose = { picking = null }) { ids ->
                picking = null
                if (auto) autoFor = ids else chunkFor = ids
            }
        }
        // 가져온 ZIP 이 어느 책인지: 한 권 누르기
        PickMode.IMPORT -> AlertDialog(
            onDismissRequest = { picking = null; if (importState?.archiveId == null) { importState = null; AiZipExchange.discardImport(app) } },
            title = { Text("이 번역 ZIP 은 어느 책인가요?") },
            text = {
                if (books.isEmpty()) Text("드라이브·텔레그램/메가에 올린 책이 없어요. (폰에 저장한 책은 아직 안 돼요)")
                else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(books, key = { it.id }) { b ->
                        val n = doneCounts[b.id] ?: 0
                        Text(
                            b.title + if (n > 0) "  (번역본 $n/${b.imageCount})" else "  (${b.imageCount}쪽)", maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable {
                                picking = null
                                importState?.let { imp -> scope.launch { importState = AiZipExchange.match(app, imp, b.id) } }
                            }.padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = null }) { Text("닫기") } },
        )
        null -> Unit
    }
    chunkFor?.let { ids ->
        val pages = books.filter { it.id in ids }.sumOf { it.imageCount }
        AlertDialog(
            onDismissRequest = { chunkFor = null },
            title = { Text("어떻게 번역할까요?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InkButton(onClick = { chunkFor = null; autoFor = ids; onPart(Job.AUTO) }, modifier = Modifier.fillMaxWidth()) { Text("자동 역식 (이 폰에서 바로)") }
                    val redo = ids.filter { routes[it] == ArchiveViewModel.TR_AUTO }
                    if (redo.isNotEmpty()) InkOutlined(onClick = { chunkFor = null; againFor = redo; onPart(Job.AUTO) }, modifier = Modifier.fillMaxWidth()) { Text("재번역하기 (전에 자동 역식한 ${redo.size}권)") }
                    Text("또는 AI 앱에 보낼 ZIP — 몇 쪽씩 나눌까요?", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    Text(
                        "AI 앱은 한 번에 그릴 수 있는 그림 수가 적어요. 나누면 ZIP 이 여러 개 생기고, 하나씩 보내면 돼요. " +
                            (if (ids.size > 1) "(${ids.size}권, 모두 ${pages}쪽. 책마다 따로 나눠요)" else "(${pages}쪽)"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    for ((label, n) in listOf("5쪽씩 (추천)" to 5, "10쪽씩" to 10, "3쪽씩" to 3, "나누지 않음" to 0)) {
                        Text(label, modifier = Modifier.fillMaxWidth().clickable {
                            chunkFor = null
                            AiZipExchange.startExport(app, ids, n)
                            onPart(Job.AI)
                            if (ids.size > 1) LangScan.close()
                        }.padding(vertical = 10.dp))
                    }
                    Text(
                        run {
                            val n = books.filter { it.id in ids }.maxOfOrNull { it.imageCount } ?: 1
                            val sh = io.github.arcadownloader.core.AiSheet
                            "이미지 시트로 (ZIP 을 못 받는 AI 앱용)\n쪽들을 격자로 붙인 큰 그림 · ${n}쪽 → ${sh.sheetCount(n)}장, 한 장에 최대 ${sh.perSheet(n)}쪽" + if (ids.size > 1) " (가장 긴 책 기준)" else ""
                        },
                        modifier = Modifier.fillMaxWidth().clickable {
                            chunkFor = null
                            io.github.arcadownloader.viewer.AiSheets.startExport(app, ids)
                            onPart(Job.AI)
                            if (ids.size > 1) LangScan.close()
                        }.padding(vertical = 10.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { chunkFor = null }) { Text("취소") } },
        )
    }
    importState?.takeIf { it.archiveId != null }?.let { imp ->
        AiImportPreview(imp, onClose = { nextImport() }, onApply = { chosen ->
            scope.launch {
                val n = AiZipExchange.apply(app, imp.archiveId!!, chosen, imp.koTitle)
                nextImport()
                refresh++
                android.widget.Toast.makeText(context, "번역본 ${n}쪽을 적용했어요", android.widget.Toast.LENGTH_SHORT).show()
            }
        })
    }
    againFor?.let { ids -> RetranslateDialog(ids, onClose = { againFor = null }) }
    autoFor?.let { ids -> AutoStartDialog(ids) { autoFor = null; if (ids.size > 1) LangScan.close() } }
    if (managing) AlertDialog(
        onDismissRequest = { managing = false },
        title = { Text("어느 책이에요?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(rows, key = { it.id }) { b ->
                    Text(
                        "${b.title}  (번역본 ${doneCounts[b.id] ?: 0}/${b.imageCount})", maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { managing = false; editing = b.id }.padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { managing = false }) { Text("닫기") } },
        dismissButton = {
            TextButton(onClick = { managing = false; io.github.arcadownloader.viewer.AutoTranslate.startTitles(context, rows.map { it.id }) }) { Text("이 책들 제목 번역") }
        },
    )
    editing?.let { id -> AutoEditDialog(id) { editing = null } }
    removing?.let { id ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("번역본을 지울까요?") },
            text = { Text("적용한 번역본을 지우고 원본으로 되돌려요. 텔레그램에 올린 번역본은 원본 대신 쓰던 걸 원래대로 바꿔요 (텔레그램 메시지는 남아요).") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch {
                        withContext(Dispatchers.IO) { io.github.arcadownloader.viewer.TranslationUpload.restore(app, id) }
                        refresh++
                    }
                }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("취소") } },
        )
    }
}

private enum class PickMode { ZIP, IMPORT, AUTO }

/** 작업 화면 안의 작은 제목 */
@Composable
internal fun PartTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleLarge, fontSize = 19.sp, modifier = modifier.padding(top = 8.dp).semantics { heading() })

/** 만든 번역 파일 (책 하나): ZIP 들 또는 이미지 시트 묶음들. 지울 때까지 남음 */
@Composable
private fun MadeCard(m: AiZipExchange.Made, done: Int, onSaveZip: (File) -> Unit, onSaveImage: (File) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    fun uri(f: File) = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(m.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val date = java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.KOREA).format(java.util.Date(m.time))
            Text(
                (if (m.sheet) "이미지 시트 ${m.files.size}장" else "ZIP ${m.files.size}개") + " · $date 만듦" + if (done > 0) " · 번역본 ${done}쪽 적용됨" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
            )
            if (m.sheet) {
                for (set in m.sets) {
                    if (m.sets.size > 1) Text(set.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        InkButton(onClick = {
                            copyPrompt(context, set.prompt)
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg")
                                .putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, ArrayList(set.files.map { uri(it) }))
                                .putExtra(android.content.Intent.EXTRA_TEXT, set.prompt)
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(android.content.Intent.createChooser(send, "번역할 AI 앱 고르기"))
                        }) { Text("보내기 (${set.files.size}장)") }
                        TextButton(onClick = { copyPrompt(context, set.prompt) }) { Text("지시문 복사") }
                    }
                    for (f in set.files) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.name} · ${io.github.arcadownloader.core.DriveQuota.formatBytes(f.length())}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onSaveImage(f) }) { Text("저장") }
                    }
                }
            } else for (z in m.files) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${z.name} · ${io.github.arcadownloader.core.DriveQuota.formatBytes(z.length())}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/zip")
                        .putExtra(android.content.Intent.EXTRA_STREAM, uri(z))
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(android.content.Intent.createChooser(send, "번역할 AI 앱 고르기"))
                }) { Text("보내기") }
                TextButton(onClick = { onSaveZip(z) }) { Text("저장") }
            }
            TextButton(onClick = { confirm = true }) { Text("지우기", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("만든 파일을 지울까요?") },
        text = { Text("이 책으로 만든 ${if (m.sheet) "시트" else "ZIP"} 파일만 지워요. 적용한 번역본과 시트 칸 기억은 남아요 (돌아온 시트는 계속 받을 수 있어요).") },
        confirmButton = { TextButton(onClick = { confirm = false; onDelete() }) { Text("지우기") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("취소") } },
    )
}

/** 시트와 함께 붙여넣을 지시문을 클립보드에 (많은 AI 앱이 그림과 함께 온 글은 버려서) */
private fun copyPrompt(context: android.content.Context, text: String) {
    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText("번역 지시문", text))
    android.widget.Toast.makeText(context, "지시문을 복사했어요 — AI 앱에서 붙여넣고 보내세요", android.widget.Toast.LENGTH_LONG).show()
}

/** 한국어 없는 만화 찾기: 검사 진행 → 다 되면 한국어가 적은 책들을 골라 한꺼번에 ZIP 만들기 */
@Composable
private fun LangScanCard(st: LangScan.State, books: List<io.github.arcadownloader.data.ArchivePost>, doneCounts: Map<Long, Int>, onZip: (List<Long>) -> Unit) {
    // 한국어가 1등이 아님 + 아직 번역본이 다 있지 않음
    val found = books.filter { b ->
        st.results[b.id]?.needsTranslation == true && (doneCounts[b.id] ?: 0) < b.imageCount
    }
    // 기본은 이번에 새로 검사한 책만 (예전에 검사해 둔 책은 [예전에 찾은 책도 보기])
    // 새로 검사한 책이 없으면 예전 결과를 바로 보여 줌
    var showOld by remember(st.finished, st.scanned.isEmpty()) { mutableStateOf(st.finished && st.scanned.isEmpty()) }
    val shown = if (showOld) found else found.filter { it.id in st.scanned }
    var chosen by remember(shown.map { it.id }) { mutableStateOf(shown.map { it.id }.toSet()) }
    val failed = st.results.count { it.key in st.scanned && it.value.failed }
    val oldCount = found.size - found.count { it.id in st.scanned }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("한국어 없는 만화 찾기", style = MaterialTheme.typography.titleSmall)
            if (!st.finished) {
                Text("새 책마다 가운데쯤 3쪽의 글자를 폰에서 읽어 보는 중 (${st.done}/${st.total}) ${st.current}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                CardProgress(if (st.total > 0) st.done.toFloat() / st.total else 0f, Modifier.fillMaxWidth())
            }
            if (st.finished || shown.isNotEmpty()) {
                Text(
                    when {
                        st.finished && st.total == 0 && shown.isEmpty() -> "새로 검사할 책이 없어요 (한 번 검사한 책·영상·번역한 책은 빼요)"
                        st.total == 0 || showOld -> "번역할 책 (한국어가 가장 많지 않은 책) ${shown.size}권"
                        shown.isEmpty() -> "새로 검사한 책은 모두 한국어가 가장 많아요"
                        else -> "한국어가 가장 많지 않은 책 ${shown.size}권"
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
                        val c = st.results[b.id]
                        val langs = c?.let { "한 ${it.ko} · 일·중 ${it.cjk} · 영 ${it.latin}" }.orEmpty()
                        Text("${b.title} (${b.imageCount}쪽)\n$langs", maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (st.finished && chosen.isNotEmpty()) InkButton(onClick = {
                    onZip(shown.map { it.id }.filter { it in chosen })
                }) { Text("${chosen.size}권 한꺼번에 ZIP 만들기") }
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
    FullScreenDialog(onDismiss = onClose, background = MaterialTheme.colorScheme.surface) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("번역 ZIP 확인", style = MaterialTheme.typography.titleLarge)
                Text(imp.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "맞춘 쪽 ${imp.matches.size}쪽" +
                        (if (imp.unmatched > 0) " · 책에 없는 쪽 번호 ${imp.unmatched}개(빼고 적용)" else "") +
                        (if (imp.missingPages > 0) " · 번역본이 없는 쪽 ${imp.missingPages}쪽" else "") +
                        (if (imp.unchanged > 0) " · 원본 그대로(번역 안 됨)라 뺀 쪽 ${imp.unchanged}쪽" else "") +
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
                                val orig = remember(m) { File(io.github.arcadownloader.viewer.ViewCache.dir(ctx, m.image.archiveId), m.image.fileName).takeIf { it.isFile } ?: m.image.thumbPath?.let(::File)?.takeIf { it.isFile } } // 원본 쪽 (번역본 썸네일 말고)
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
                    InkButton(onClick = { onApply(imp.matches.filter { it.pageNo in chosen }) }, enabled = chosen.isNotEmpty()) { Text("${chosen.size}쪽 적용") }
                }
            }
        }
    }
    zoom?.let { f ->
        FullScreenDialog(onDismiss = { zoom = null }, background = androidx.compose.ui.graphics.Color.Black) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clickable { zoom = null }) {
                coil.compose.AsyncImage(model = f, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
    }
}
