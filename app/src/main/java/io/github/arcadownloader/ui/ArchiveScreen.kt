package io.github.arcadownloader.ui

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val archiveDate = SimpleDateFormat("yyyy.M.d", Locale.KOREA)

fun storageLabel(p: ArchivePost): String = when (p.storage) {
    ArchiveStorage.GALLERY -> "기기 저장 · 갤러리"
    ArchiveStorage.ZIP -> "기기 저장 · ZIP"
    ArchiveStorage.DRIVE_ZIP -> "드라이브(ZIP) · ${p.accountEmail ?: "?"}"
    else -> "드라이브 · ${p.accountEmail ?: "?"}"
}

/** "보관함" 탭: 글 목록, 제목 검색, 저장 위치/채널/계정 필터 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchiveScreen(vm: ArchiveViewModel, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val rows by vm.rows.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val emails by vm.emails.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<ArchivePost?>(null) }

    LaunchedEffect(message) {
        message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.message.value = null }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("보관함") }) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                OutlinedTextField(
                    value = filter.query,
                    onValueChange = { q -> vm.filter.value = filter.copy(query = q) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("제목 검색") },
                )
            }
            item {
                ChipRow {
                    FilterChip(selected = filter.kind == null, onClick = { vm.filter.value = filter.copy(kind = null) }, label = { Text("전체") })
                    FilterChip(
                        selected = filter.kind == ArchiveViewModel.KIND_DRIVE,
                        onClick = { vm.filter.value = filter.copy(kind = ArchiveViewModel.KIND_DRIVE) },
                        label = { Text("드라이브") },
                    )
                    FilterChip(
                        selected = filter.kind == ArchiveViewModel.KIND_DEVICE,
                        onClick = { vm.filter.value = filter.copy(kind = ArchiveViewModel.KIND_DEVICE) },
                        label = { Text("기기 저장") },
                    )
                }
            }
            if (channels.size > 1 || filter.channel != null) item {
                ChipRow {
                    Text("채널", style = MaterialTheme.typography.labelMedium)
                    FilterChip(selected = filter.channel == null, onClick = { vm.filter.value = filter.copy(channel = null) }, label = { Text("전체") })
                    for (c in channels) {
                        FilterChip(selected = filter.channel == c, onClick = { vm.filter.value = filter.copy(channel = c) }, label = { Text(c) })
                    }
                }
            }
            if (emails.size > 1 || filter.accountEmail != null) item {
                ChipRow {
                    Text("계정", style = MaterialTheme.typography.labelMedium)
                    FilterChip(selected = filter.accountEmail == null, onClick = { vm.filter.value = filter.copy(accountEmail = null) }, label = { Text("전체") })
                    for (e in emails) {
                        FilterChip(selected = filter.accountEmail == e, onClick = { vm.filter.value = filter.copy(accountEmail = e) }, label = { Text(e) })
                    }
                }
            }
            if (rows.isEmpty()) item {
                Text(
                    "보관함이 비어 있어요. 확인 화면에서 저장하면 여기에 쌓여요.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
            items(rows, key = { it.post.id }) { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .combinedClickable(onClick = { onOpen(row.post.id) }, onLongClick = { deleting = row.post })
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        row.thumb?.let { AsyncImage(model = File(it), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.post.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        val parts = listOfNotNull("${row.post.imageCount}장", archiveDate.format(Date(row.post.createdAt)), row.post.channel)
                        Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        Text(storageLabel(row.post), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                        if (row.needsReauth) {
                            Text("다시 로그인 필요", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }

    deleting?.let { p -> DeleteArchiveDialog(p, onDismiss = { deleting = null }, onConfirm = { alsoDrive -> vm.delete(p, alsoDrive); deleting = null }) }
}

@Composable
fun DeleteArchiveDialog(post: ArchivePost, onDismiss: () -> Unit, onConfirm: (alsoDrive: Boolean) -> Unit) {
    var alsoDrive by remember { mutableStateOf(false) }
    val drive = ArchiveStorage.isDrive(post.storage)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("보관함 기록 삭제") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("\"${post.title}\" 기록을 삭제할까요?")
                if (drive) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = alsoDrive, onCheckedChange = { alsoDrive = it })
                        Text("드라이브 파일도 같이 삭제 (${post.accountEmail})")
                    }
                } else {
                    Text("기기에 저장한 사진/ZIP 은 지워지지 않아요.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(drive && alsoDrive) }) { Text("삭제") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
