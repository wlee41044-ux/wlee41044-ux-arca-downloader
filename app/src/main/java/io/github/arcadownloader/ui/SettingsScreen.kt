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
