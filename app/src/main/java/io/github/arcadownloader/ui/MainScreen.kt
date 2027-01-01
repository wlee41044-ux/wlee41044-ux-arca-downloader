package io.github.arcadownloader.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.data.SaveMode
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.download.DownloadState
import io.github.arcadownloader.download.Phase
import io.github.arcadownloader.download.formatSpeed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel, onOpenSettings: () -> Unit, onOpenReview: (Long) -> Unit, onOpenSite: (String) -> Unit = {}) {
    val context = LocalContext.current
    val active by vm.active.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val review by vm.review.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("아카 다운로더") },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "설정")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { UpdateBanner(vm) }
            item { PermissionCard() }
            item { PasteBox(onAdd = { vm.addFromText(it, toast, onSite = onOpenSite) }) }
            item { UploadBox(vm, onOpenReview = onOpenReview, toast = toast) }

            val running = active.firstOrNull { it.status == PostStatus.RUNNING }
            item { SectionTitle("진행 중") }
            item {
                if (running == null) {
                    Text(
                        "받는 중인 글이 없어요. 아카라이브 글, 트윗, 테라박스 공유 링크를 공유 → \"아카 다운로더\" 를 고르세요.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    CurrentCard(running, progress, onDelete = { vm.remove(running) })
                }
            }

            if (review.isNotEmpty()) {
                item { SectionTitle("확인 대기 (${review.size}개)") }
                items(review, key = { "r${it.id}" }) { post ->
                    ReviewRow(post, onOpen = { onOpenReview(post.id) }, onDelete = { vm.remove(post) })
                }
            }

            val queued = active.filter { it.status == PostStatus.QUEUED }
            if (queued.isNotEmpty()) {
                item { SectionTitle("대기열 (${queued.size}개)") }
                items(queued, key = { "q${it.id}" }) { post ->
                    QueueRow(post, onDelete = { vm.remove(post) })
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("최근 완료", Modifier.weight(1f))
                    if (history.isNotEmpty()) TextButton(onClick = { vm.clearHistory() }) { Text("기록 지우기") }
                }
            }
            if (history.isEmpty()) {
                item { Text("아직 기록이 없어요", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(history, key = { "h${it.id}" }) { post ->
                HistoryRow(
                    post,
                    onRedownload = { vm.redownload(post, toast) },
                    onOpen = { openAlbum(context, post) },
                    onDelete = { vm.remove(post) },
                    onArcaLogin = { vm.pendingRoute.value = Routes.ARCA_LOGIN },
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

/** 처음 실행 시 / 권한이 빠졌을 때 안내 */
@Composable
private fun PermissionCard() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val storageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    // 화면에 돌아올 때마다(tick 증가) 다시 확인
    val needNotif = remember(tick) { Permissions.needsNotification(context) }
    val needBattery = remember(tick) { Permissions.needsBatteryExemption(context) }
    val needStorage = remember(tick) { Permissions.needsStorage(context) }
    if (!needNotif && !needBattery && !needStorage) return

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("처음 설정 (한 번만 하면 돼요)", fontWeight = FontWeight.Bold)
            if (needNotif) {
                PermissionItem(
                    "알림 허용",
                    "다운로드 진행 상황과 완료 알림을 보여줘요.",
                    "허용하기",
                ) {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (needStorage) {
                PermissionItem("저장소 권한", "갤러리에 사진을 저장하려면 필요해요.", "허용하기") {
                    storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
            if (needBattery) {
                PermissionItem(
                    "배터리 최적화 제외",
                    "화면을 꺼도 다운로드가 멈추지 않게 해요. 뜨는 창에서 \"허용\" 을 누르세요.",
                    "설정 열기",
                ) { Permissions.openBatteryExemption(context) }
            }
            TextButton(onClick = { Permissions.openAppSettings(context) }) { Text("권한이 안 바뀌면: 앱 설정 열기") }
        }
    }
}

@Composable
private fun PermissionItem(title: String, desc: String, button: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(desc, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onClick) { Text(button) }
    }
}

@Composable
private fun PasteBox(onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text("링크 붙여넣기") },
            placeholder = { Text("아카라이브 / 트위터(X) / 테라박스 / 다른 사이트 링크") },
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = { onAdd(text); text = "" }, enabled = text.isNotBlank()) { Text("추가") }
    }
}

/**
 * 직접 올리기: 폰의 사진·영상(그 밖의 파일도)을 골라 제목을 붙이면 확인 대기 글이 되고,
 * 확인 화면에서 평소처럼 텔레그램 + 메가 / 드라이브 / 갤러리로 저장.
 */
@Composable
private fun UploadBox(vm: MainViewModel, onOpenReview: (Long) -> Unit, toast: (String) -> Unit) {
    val importing by vm.importing.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var title by rememberSaveable { mutableStateOf("") }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> if (uris.isNotEmpty()) { picked = uris; title = "" } }
    val busy = importing
    if (busy != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("파일 가져오는 중 ${busy.first} / ${busy.second}", style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.LinearProgressIndicator(
                progress = { if (busy.second == 0) 0f else busy.first.toFloat() / busy.second },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        OutlinedButton(onClick = { picker.launch(arrayOf("image/*", "video/*", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text("폰에서 파일·ZIP 골라 직접 올리기")
        }
    }
    if (picked.isNotEmpty()) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { picked = emptyList() },
            title = { Text("직접 올리기 (${picked.size}개)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("제목을 붙이면 확인 화면으로 가요. 거기서 저장 방식(텔레그램 + 메가 / 드라이브 / 갤러리)을 고르면 올라가요.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = title, onValueChange = { title = it }, singleLine = true,
                        label = { Text("제목") }, placeholder = { Text("비우면 날짜_시간") }, modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val list = picked
                    picked = emptyList()
                    vm.importFiles(list, title, onDone = onOpenReview, onError = toast)
                }) { Text("가져오기") }
            },
            dismissButton = { TextButton(onClick = { picked = emptyList() }) { Text("취소") } },
        )
    }
}

@Composable
private fun CurrentCard(post: PostEntity, s: DownloadState, onDelete: () -> Unit) {
    val live = s.postId == post.id
    val done = if (live) s.done else post.downloaded
    val total = if (live && s.total > 0) s.total else post.total
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (live) s.title else null) ?: post.title ?: post.url,
                    modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "중지하고 삭제") }
            }
            val status = when {
                !live -> "준비 중..."
                s.phase == Phase.ANALYZING -> "게시글 분석 중..."
                s.phase == Phase.API_BLOCKED -> "게시글 여는 중 차단됨, ${s.cooldownSeconds}초 후 재시도"
                s.phase == Phase.COOLDOWN && s.rateLimited -> "차단돼서 쉬는 중... ${s.cooldownSeconds}초 (${s.nextRound}회차)"
                s.phase == Phase.COOLDOWN -> "잠시 쉬는 중... ${s.cooldownSeconds}초 (${s.nextRound}회차)"
                else -> "다운로드 중 $done/${total}장"
            }
            Text(status, style = MaterialTheme.typography.bodyMedium)
            if (total > 0) {
                LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (live) {
                for (f in s.files) {
                    val pct = f.percent?.let { "$it%" } ?: "${f.bytes / 1024}KB"
                    Text(
                        "${f.name}  $pct  ${formatSpeed(f.bytesPerSec)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueRow(post: PostEntity, onDelete: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            post.title ?: post.url,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "대기열에서 삭제") }
    }
    HorizontalDivider()
}

@Composable
private fun ReviewRow(post: PostEntity, onOpen: () -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(post.title ?: post.url, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                val state = if (post.status == PostStatus.SAVING) "저장 중..." else "${post.downloaded}장 · 눌러서 확인하기"
                Text(state, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                post.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 1)
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "확인 대기에서 삭제") }
        }
    }
}

private val dateFormat = SimpleDateFormat("M/d HH:mm", Locale.KOREA)

@Composable
private fun HistoryRow(post: PostEntity, onRedownload: () -> Unit, onOpen: () -> Unit, onDelete: () -> Unit, onArcaLogin: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onRedownload)
            .padding(vertical = 4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(post.title ?: post.url, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                val date = post.finishedAt?.let { dateFormat.format(Date(it)) } ?: ""
                val state = if (post.status == PostStatus.FAILED && post.downloaded == 0) "실패" else "${post.downloaded}/${post.total}장"
                val where = SaveMode.entries.firstOrNull { it.name == post.saveMode }?.let { " · ${it.label}" } ?: ""
                Text("$state$where · $date", style = MaterialTheme.typography.bodySmall)
                if (post.error != null) {
                    Text(
                        post.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // 한국 접속에서 막힌 글(451)
                if (post.status == PostStatus.FAILED && post.error?.contains("451)") == true) {
                    OutlinedButton(onClick = onArcaLogin) { Text("아카라이브 로그인") }
                }
                Text("눌러서 다시 받기 (빠진 것만)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (post.albumUri != null || post.saveMode == SaveMode.ZIP.name) OutlinedButton(onClick = onOpen) { Text("열기") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "기록 삭제") }
        }
        Spacer(Modifier.height(4.dp))
        HorizontalDivider()
    }
}

private fun openAlbum(context: Context, post: PostEntity) {
    val intent = Notifications.openSavedIntent(context, post.saveMode, post.albumUri?.let(Uri::parse)) ?: return
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "갤러리에서 열 수 없어요 (파일이 지워졌을 수 있음)", Toast.LENGTH_SHORT).show()
    }
}
