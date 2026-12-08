package io.github.arcadownloader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import io.github.arcadownloader.data.DriveForm
import io.github.arcadownloader.data.SaveMode
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.TextButton
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arcadownloader.update.UpdateStatus
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit, onOpenAccounts: () -> Unit, onTeraBoxLogin: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var teraLoggedIn by remember { mutableStateOf(io.github.arcadownloader.source.TeraBoxSession.isLoggedIn()) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        teraLoggedIn = io.github.arcadownloader.source.TeraBoxSession.isLoggedIn()
        onPauseOrDispose {}
    }
    val update by vm.updateStatus.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("설정") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsSection("다운로드") {
                var c by remember(settings.concurrency) { mutableIntStateOf(settings.concurrency) }
                Text("동시 다운로드: ${c}개")
                Slider(
                    value = c.toFloat(),
                    onValueChange = { c = it.roundToInt().coerceIn(1, 4) },
                    onValueChangeFinished = { vm.setConcurrency(c) },
                    valueRange = 1f..4f,
                    steps = 2,
                )
                Hint("많이 올리면 아카라이브가 더 빨리 속도를 제한해요. 2개를 추천해요.")

                var folder by remember { mutableStateOf(settings.rootFolder) }
                LaunchedEffect(settings.rootFolder) { folder = settings.rootFolder }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = folder,
                        onValueChange = { folder = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        label = { Text("저장 폴더 이름") },
                        supportingText = { Text("갤러리 > Pictures/${folder.ifBlank { "ArcaDownloader" }}/게시글 제목") },
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { vm.setRootFolder(folder) }, enabled = folder != settings.rootFolder) { Text("저장") }
                }
            }

            SettingsSection("저장") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("확인 없이 바로 저장")
                        Hint("켜면 다 받은 뒤 확인 화면 없이 기본 저장 방식으로 저장해요")
                    }
                    Switch(checked = settings.autoSave, onCheckedChange = { vm.setAutoSave(it) })
                }
                Text("기본 저장 방식")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in SaveMode.selectable) {
                        FilterChip(selected = settings.defaultSaveMode == m, onClick = { vm.setDefaultSaveMode(m) }, label = { Text(m.label) })
                    }
                }
            }

            CloudSettingsSection {
                if (!SaveMode.DRIVE_ENABLED) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("와이파이에서만 업로드")
                        Hint("켜면 모바일 데이터일 때는 와이파이가 연결될 때까지 기다려요")
                    }
                    Switch(checked = settings.wifiOnly, onCheckedChange = { vm.setWifiOnly(it) })
                }
            }

            if (SaveMode.DRIVE_ENABLED) SettingsSection("구글 드라이브") {
                Button(onClick = onOpenAccounts) { Text("드라이브 계정 관리") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("와이파이에서만 업로드")
                        Hint("켜면 모바일 데이터일 때는 와이파이가 연결될 때까지 기다려요")
                    }
                    Switch(checked = settings.wifiOnly, onCheckedChange = { vm.setWifiOnly(it) })
                }
                Text("업로드 형태")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (f in DriveForm.entries) {
                        FilterChip(selected = settings.driveForm == f, onClick = { vm.setDriveForm(f) }, label = { Text(f.label) })
                    }
                }
                var margin by remember(settings.driveMarginMb) { mutableStateOf(settings.driveMarginMb.toString()) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = margin,
                        onValueChange = { v -> margin = v.filter { it.isDigit() }.take(6) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        label = { Text("여유 공간 (MB)") },
                        supportingText = { Text("남은 용량이 (글 크기 + 이 값)보다 적으면 다음 계정으로") },
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { margin.toIntOrNull()?.let { vm.setDriveMargin(it) } },
                        enabled = margin.toIntOrNull() != null && margin.toIntOrNull() != settings.driveMarginMb,
                    ) { Text("저장") }
                }
            }

            if (io.github.arcadownloader.source.Sources.TERABOX_ENABLED) SettingsSection("테라박스") {
                Text(if (teraLoggedIn) "로그인됨" else "로그인 안 됨")
                Hint("테라박스 공유 링크는 대부분 로그인해야 받을 수 있어요. 로그인 정보는 이 폰에만 남아요.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!teraLoggedIn) Button(onClick = onTeraBoxLogin) { Text("테라박스 로그인") }
                    else {
                        OutlinedButton(onClick = {
                            io.github.arcadownloader.source.TeraBoxSession.logout()
                            teraLoggedIn = io.github.arcadownloader.source.TeraBoxSession.isLoggedIn()
                        }) { Text("로그아웃") }
                    }
                }
            }

            SettingsSection("만화 역식 (번역 맡기기)") {
                val app = io.github.arcadownloader.ArcaApp.from(androidx.compose.ui.platform.LocalContext.current)
                val withKeys by app.settings.trWithKeys.collectAsState(initial = emptySet())
                val first by app.settings.trFirst.collectAsState(initial = io.github.arcadownloader.core.TrProvider.GEMINI)
                val model by app.settings.geminiModel.collectAsState(initial = io.github.arcadownloader.core.MangaTranslate.DEFAULT_MODEL)
                val orModel by app.settings.openRouterModel.collectAsState(initial = null)
                val localModel by app.settings.localModel.collectAsState(initial = io.github.arcadownloader.core.MangaTranslate.LOCAL_MODEL)
                var editingLocalModel by remember { mutableStateOf(false) }
                val sc = androidx.compose.runtime.rememberCoroutineScope()
                var editingKey by remember { mutableStateOf<io.github.arcadownloader.core.TrProvider?>(null) }
                var editingModel by remember { mutableStateOf(false) }
                Hint("홈 아래 [번역] 탭에서 책을 맡기면 백그라운드에서 말풍선을 한국어로 역식해 둬요. 아래 AI 중 키를 넣은 것을 써요 (모두 무료 키). 먼저 쓸 AI 가 바쁘거나(503) 무료 한도에 걸리면(429) 키가 있는 다른 AI 로 자동으로 넘겨요. 키는 이 폰에만 저장돼요.")
                for (p in io.github.arcadownloader.core.TrProvider.entries) {
                    val has = p in withKeys
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val local = p == io.github.arcadownloader.core.TrProvider.LOCAL
                            Text(p.label + if (has) (if (local) " · 주소 있음" else " · 키 있음") else (if (local) " · 주소 없음" else " · 키 없음"))
                            if (has && first == p) Text("먼저 써요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (has && first != p) TextButton(onClick = { sc.launch { app.settings.setTrFirst(p) } }) { Text("먼저 쓰기") }
                        TextButton(onClick = { editingKey = p }) { Text(if (has) "바꾸기" else if (p == io.github.arcadownloader.core.TrProvider.LOCAL) "주소 넣기" else "키 넣기") }
                        if (has) TextButton(onClick = { sc.launch { app.settings.setTrKey(p, "") } }) { Text("지우기") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Gemini 모델: $model", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        sc.launch {
                            val m = io.github.arcadownloader.viewer.PageTranslator.autoModel(app)
                            android.widget.Toast.makeText(app, if (m != null) "모델: $m" else "모델을 찾지 못했어요 (키 확인)", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }, enabled = io.github.arcadownloader.core.TrProvider.GEMINI in withKeys) { Text("자동으로 찾기") }
                    TextButton(onClick = { editingModel = true }) { Text("바꾸기") }
                }
                if (io.github.arcadownloader.core.TrProvider.OPENROUTER in withKeys) {
                    Text("OpenRouter 모델: " + (orModel ?: "처음 쓸 때 무료 모델을 자동으로 골라요"), style = MaterialTheme.typography.bodySmall)
                }
                if (io.github.arcadownloader.core.TrProvider.LOCAL in withKeys) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("내 PC 모델: $localModel", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { editingLocalModel = true }) { Text("바꾸기") }
                }
                if (editingLocalModel) TextInputDialog(
                    title = "내 PC 모델", initial = localModel, label = "모델 이름",
                    hint = "Ollama 에서 받은 그림 읽는 모델 이름 (예: qwen2.5vl:7b, gemma3:12b). LM Studio 는 화면에 보이는 모델 이름. 비우면 ${io.github.arcadownloader.core.MangaTranslate.LOCAL_MODEL}.",
                    confirm = "저장", onDismiss = { editingLocalModel = false },
                    onConfirm = { v -> editingLocalModel = false; sc.launch { app.settings.setLocalModel(v) } },
                )
                editingKey?.let { p ->
                    val local = p == io.github.arcadownloader.core.TrProvider.LOCAL
                    TextInputDialog(
                        title = if (local) "내 PC 주소" else "${p.label} API 키", initial = "", label = if (local) "주소 (예: 192.168.0.10:11434)" else "API 키",
                        hint = if (local) p.keyHelp + ". PC 에서 Ollama 는 환경 변수 OLLAMA_HOST=0.0.0.0 으로 켜야 폰에서 닿아요. 내 PC 는 무료·한도 없음 (대신 PC 가 켜져 있어야 해요)." else p.keyHelp + " → 복사해서 붙여넣기. 이 폰에만 저장돼요.",
                        confirm = "저장", onDismiss = { editingKey = null },
                        onConfirm = { v ->
                            editingKey = null
                            if (v.isNotBlank()) sc.launch {
                                app.settings.setTrKey(p, v)
                                if (withKeys.isEmpty()) app.settings.setTrFirst(p)
                            }
                        },
                    )
                }
                if (editingModel) TextInputDialog(
                    title = "Gemini 모델", initial = model, label = "모델 이름",
                    hint = "보통은 그대로 두세요. 모델이 없어지면(404) 앱이 알아서 쓸 수 있는 Flash 모델을 찾아 바꿔요. 비우면 기본값(${io.github.arcadownloader.core.MangaTranslate.DEFAULT_MODEL}).",
                    confirm = "저장", onDismiss = { editingModel = false },
                    onConfirm = { v -> editingModel = false; sc.launch { app.settings.setGemini(null, v) } },
                )
            }

            SettingsSection("보관함 뷰어") {
                Text("임시 저장 용량")
                Hint("드라이브에서 불러온 원본을 잠깐 보관하는 공간이에요. 0 이면 글 화면을 나가면 바로 지우고, 아니면 오래 안 본 글부터 지워요.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (mb in io.github.arcadownloader.data.Settings.VIEW_CACHE_CHOICES) {
                        val label = when {
                            mb == 0 -> "0 (바로 삭제)"
                            mb >= 1024 -> "${mb / 1024}GB"
                            else -> "${mb}MB"
                        }
                        FilterChip(selected = settings.viewCacheMb == mb, onClick = { vm.setViewCacheMb(mb) }, label = { Text(label) })
                    }
                }
            }

            // 예전(0.0.63~) 이 앱 안에 붙였던 짤: 따로 설치한 "짤 스티커북" 앱으로 옮기기
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var oldStickers by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(java.io.File(ctx.filesDir, "stickers").listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty())
            }
            if (oldStickers.isNotEmpty()) SettingsSection("짤 스티커북 옮기기") {
                Text("이 앱 안에 붙여 둔 짤 ${oldStickers.size}장")
                Hint("짤 스티커북은 이제 따로 설치하는 앱이에요 (아이콘·앱 관리 따로). 새 앱을 설치한 뒤 [옮기기]를 누르고, 스티커북에 다 붙은 걸 보면 [이 앱에서 지우기].")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val uris = ArrayList(oldStickers.map { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", it) })
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE)
                            .setType("image/*")
                            .setPackage("io.github.arcadownloader.stickers")
                            .putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        send.clipData = android.content.ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
                        try { ctx.startActivity(send) } catch (_: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(ctx, "짤 스티커북 앱을 먼저 설치해 주세요", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }) { Text("옮기기") }
                    OutlinedButton(onClick = {
                        java.io.File(ctx.filesDir, "stickers").deleteRecursively()
                        oldStickers = emptyList()
                    }) { Text("이 앱에서 지우기") }
                }
            }

            SettingsSection("앱 정보") {
                Text("현재 버전: ${vm.currentVersion}")
                val statusText = when (val s = update) {
                    is UpdateStatus.Checking -> "확인 중..."
                    is UpdateStatus.UpToDate -> "최신 버전이에요"
                    is UpdateStatus.Available -> "새 버전 ${s.release.tag} 이 있어요"
                    is UpdateStatus.Downloading -> "업데이트 받는 중..."
                    is UpdateStatus.ReadyToInstall -> "설치 준비됨"
                    is UpdateStatus.Error -> s.message
                    UpdateStatus.Idle -> null
                }
                if (statusText != null) Hint(statusText)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.checkUpdate() }, enabled = update !is UpdateStatus.Checking) { Text("업데이트 확인") }
                    if (update is UpdateStatus.Available || update is UpdateStatus.ReadyToInstall) {
                        OutlinedButton(onClick = { vm.showUpdateDialog.value = true }) { Text("자세히") }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        content()
        HorizontalDivider()
    }
}

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
