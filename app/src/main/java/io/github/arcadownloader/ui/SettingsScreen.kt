package io.github.arcadownloader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import io.github.arcadownloader.data.DriveForm
import io.github.arcadownloader.data.SaveMode
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arcadownloader.update.UpdateStatus
import kotlin.math.roundToInt

/** 설정 한 쪽. 줄을 누르면 열림 */
private enum class Page { DOWN, SAVE, TELEGRAM, MEGA, DRIVE, ARCA, TERA, TRANSLATOR, CACHE, STICKER, INFO }

/** 설정: 기능마다 한 줄 (아이콘 · 이름 · 무슨 기능인지 · 지금 값). 누르면 그 줄이 커져 그 설정만 펼쳐짐 */
@Composable
internal fun SettingsScreen(vm: MainViewModel, onOpenAccounts: () -> Unit, onTeraBoxLogin: () -> Unit, onArcaLogin: () -> Unit, /** 펼친 설정의 색 (상태 막대 뒤까지) */ onTone: (Tone?) -> Unit) {
    val cloud: CloudViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val config by cloud.config.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val appContext = ctx.applicationContext
    val app = io.github.arcadownloader.ArcaApp.from(ctx)
    val translator by app.settings.autoTr.collectAsStateWithLifecycle(null)
    var teraLoggedIn by remember { mutableStateOf(io.github.arcadownloader.source.TeraBoxSession.isLoggedIn()) }
    var arcaLoggedIn by remember { mutableStateOf(io.github.arcadownloader.source.ArcaSession.isLoggedIn(appContext)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        arcaLoggedIn = io.github.arcadownloader.source.ArcaSession.isLoggedIn(appContext)
        teraLoggedIn = io.github.arcadownloader.source.TeraBoxSession.isLoggedIn()
        onPauseOrDispose {}
    }
    val update by vm.updateStatus.collectAsStateWithLifecycle()
    // 예전(0.0.63~) 이 앱 안에 붙였던 짤: 따로 설치한 "짤 스티커북" 앱으로 옮기기
    var oldStickers by remember { mutableStateOf(java.io.File(ctx.filesDir, "stickers").listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    // 연결하지 않고 나가면 넣던 봇 토큰을 메모리에서도 지움
    val leave: () -> Unit = { if (page == Page.TELEGRAM && !config.telegramReady) cloud.resetWizard(); page = null }
    androidx.activity.compose.BackHandler(enabled = page != null) { leave() }

    fun tile(p: Page, title: String, what: String, glyph: Glyph, tone: Tone, now: String, alert: Boolean = false) =
        SettingTile(p.name, title, what, glyph, tone, now, alert)
    val newVersion = update is UpdateStatus.Available || update is UpdateStatus.ReadyToInstall
    val groups = listOf(
        "받기 · 저장" to listOf(
            tile(Page.DOWN, "받는 속도", "한 번에 몇 장씩 받을지, 갤러리 폴더 이름", Glyph.SPEED, Tone.LILAC, "${settings.concurrency}장씩"),
            tile(Page.SAVE, "저장 방식", "받은 것을 어디에 둘지, 바로 저장할지", Glyph.SAVE, Tone.SKY, settings.defaultSaveMode.label),
        ),
        "연결" to listOfNotNull(
            tile(Page.TELEGRAM, "텔레그램", "사진을 내 비공개 채널에 원본으로 보관", Glyph.PLANE, Tone.SKY, if (config.telegramReady) "연결됨" else "연결 안 됨", !config.telegramReady),
            tile(Page.MEGA, "메가", "영상과 큰 파일을 내 메가에 보관", Glyph.MEGA, Tone.CORAL, if (config.megaAccounts.isEmpty()) "연결 안 됨" else "계정 ${config.megaAccounts.size}개", config.megaAccounts.isEmpty()),
            if (SaveMode.DRIVE_ENABLED) tile(Page.DRIVE, "구글 드라이브", "드라이브 계정과 올리는 모양", Glyph.SAVE, Tone.HONEY, settings.driveForm.label) else null,
            tile(Page.ARCA, "아카라이브", "막힌 글을 내 계정으로 열어서 받기", Glyph.KEY, Tone.HONEY, if (arcaLoggedIn) "로그인됨" else "로그인 안 됨"),
            if (io.github.arcadownloader.source.Sources.TERABOX_ENABLED) tile(Page.TERA, "테라박스", "공유 링크를 받으려면 로그인", Glyph.CARTON, Tone.AQUA, if (teraLoggedIn) "로그인됨" else "로그인 안 됨") else null,
        ),
        "번역 · 보기" to listOf(
            tile(
                Page.TRANSLATOR, "번역기", "DeepL·Azure·Gemini 키, 역식 글꼴", Glyph.KEYS, Tone.LILAC,
                translator?.let { t -> listOfNotNull("Gemini".takeIf { t.geminiKey.isNotBlank() }, "DeepL".takeIf { t.deeplKey.isNotBlank() }, "Azure".takeIf { t.azureKey.isNotBlank() }) }.orEmpty().joinToString(" → ").ifEmpty { "폰 안 번역만" },
            ),
            tile(Page.CACHE, "임시 저장", "책을 볼 때 잠깐 두는 공간의 크기", Glyph.CLOCK, Tone.AQUA, cacheLabel(settings.viewCacheMb)),
        ),
        "앱" to listOfNotNull(
            tile(Page.INFO, "앱 정보", "버전 확인과 업데이트", Glyph.INFO, Tone.MINT, if (newVersion) "새 버전 있음" else vm.currentVersion, newVersion),
            if (oldStickers.isNotEmpty()) tile(Page.STICKER, "짤 옮기기", "예전 짤을 스티커북 앱으로 보내기", Glyph.PHOTO, Tone.PINK, "${oldStickers.size}장") else null,
        ),
    )
    val open = page?.takeIf { it != Page.TRANSLATOR }
    /** 닫히며 작아지는 동안에도 내용을 그대로 둠 */
    var shown by remember { mutableStateOf(open) }
    val grow = remember { androidx.compose.animation.core.Animatable(if (open != null) 1f else 0f) }
    val spots = remember { HashMap<String, androidx.compose.ui.geometry.Rect>() }
    val tiles = groups.flatMap { it.second }
    LaunchedEffect(open) { if (open != null) shown = open; onTone(tiles.firstOrNull { it.key == open?.name }?.tone) }
    DisposableEffect(Unit) { onDispose { onTone(null) } }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().then(if (open != null) Modifier.clearAndSetSemantics { } else Modifier).verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text("설정", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 22.dp))
            for ((title, list) in groups) TileGroup(title, list, spots) { page = Page.valueOf(it) }
        }
        tiles.firstOrNull { it.key == shown?.name }?.let { t -> ToolPage(grow, open != null, { spots[t.key] }, t.tone, { shown = null }, { ToolHeader(t.glyph, t.tone, t.title, t.what, leave) }) {
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                when (shown) {
                    Page.DOWN -> SettingsBody {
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
                    Page.SAVE -> SettingsBody {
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("와이파이에서만 업로드")
                                Hint("켜면 모바일 데이터일 때는 와이파이가 연결될 때까지 기다려요")
                            }
                            Switch(checked = settings.wifiOnly, onCheckedChange = { vm.setWifiOnly(it) })
                        }
                    }
                    Page.TELEGRAM -> TelegramSettings(cloud)
                    Page.MEGA -> MegaSettings(cloud)
                    Page.DRIVE -> SettingsBody {
                        Button(onClick = onOpenAccounts) { Text("드라이브 계정 관리") }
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
                    Page.ARCA -> SettingsBody {
                        Text(if (arcaLoggedIn) "로그인됨" else "로그인 안 됨")
                        Hint(
                            "한국 접속에서 막힌 글(451)은 로그인해 두면 내 계정으로 열어서 받아요. 계정의 '국가 및 지역' 설정을 그대로 따르고, " +
                                "다른 글은 지금처럼 로그인 없이 받아요. 로그인 상태는 이 폰에만 남고 비밀번호는 저장하지 않아요.",
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!arcaLoggedIn) Button(onClick = onArcaLogin) { Text("아카라이브 로그인") }
                            else {
                                OutlinedButton(onClick = onArcaLogin) { Text("계정 화면 열기") }
                                OutlinedButton(onClick = {
                                    io.github.arcadownloader.source.ArcaSession.logout(appContext)
                                    arcaLoggedIn = io.github.arcadownloader.source.ArcaSession.isLoggedIn(appContext)
                                }) { Text("로그아웃") }
                            }
                        }
                    }
                    Page.TERA -> SettingsBody {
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
                    Page.CACHE -> SettingsBody {
                        Text("임시 저장 용량")
                        Hint("드라이브에서 불러온 원본을 잠깐 보관하는 공간이에요. 0 이면 글 화면을 나가면 바로 지우고, 아니면 오래 안 본 글부터 지워요.")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (mb in io.github.arcadownloader.data.Settings.VIEW_CACHE_CHOICES) {
                                FilterChip(selected = settings.viewCacheMb == mb, onClick = { vm.setViewCacheMb(mb) }, label = { Text(cacheLabel(mb)) })
                            }
                        }
                    }
                    Page.STICKER -> SettingsBody {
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
                                oldStickers = emptyList(); page = null
                            }) { Text("이 앱에서 지우기") }
                        }
                    }
                    Page.INFO -> SettingsBody {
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
                    Page.TRANSLATOR, null -> Unit
                }
            }
        } }
    }
    // 저장된 키를 읽은 뒤에만 엶 (빈 값으로 덮어쓰지 않게)
    if (page == Page.TRANSLATOR) translator?.let { AutoSetupDialog(it) { page = null } }
}

private fun cacheLabel(mb: Int) = when {
    mb == 0 -> "0 (바로 삭제)"
    mb >= 1024 -> "${mb / 1024}GB"
    else -> "${mb}MB"
}

@Composable
internal fun SettingsBody(content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
