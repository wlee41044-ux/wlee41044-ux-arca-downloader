package io.github.arcadownloader.ui

import android.widget.VideoView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.data.DriveForm
import io.github.arcadownloader.data.SaveMode
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import io.github.arcadownloader.download.PendingFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 다운로드 확인 화면: 지울 사진 고르기 → 저장 방식 선택 → 저장 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReviewScreen(vm: MainViewModel, postId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val post by remember(postId) { vm.observePost(postId) }.collectAsStateWithLifecycle(initialValue = null)
    val settings by vm.settings.collectAsStateWithLifecycle()
    var files by remember { mutableStateOf<List<File>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var preview by remember { mutableStateOf<File?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var saveAfterDelete by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf<SaveMode?>(null) }
    var form by remember { mutableStateOf<DriveForm?>(null) }
    val chosenForm = form ?: settings.driveForm
    val chosenMode = mode ?: settings.defaultSaveMode

    LaunchedEffect(postId, reload, post?.status) {
        files = withContext(Dispatchers.IO) { PendingFiles.list(context, postId) }
    }

    val all = files.orEmpty()
    val saving = post?.status == PostStatus.SAVING
    val keep = all.size - selected.size

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(post?.title ?: "확인", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${all.size}장 · 선택 ${selected.size}장",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
                actions = {
                    TextButton(onClick = {
                        selected = if (selected.size == all.size) emptySet() else all.map { it.name }.toSet()
                    }, enabled = all.isNotEmpty() && !saving) {
                        Text(if (selected.size == all.size && all.isNotEmpty()) "전체 해제" else "전체 선택")
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (saving) {
                        Text("저장 중... (알림에서 진행 상황을 볼 수 있어요)")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        post?.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        Text("저장 방식")
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (m in SaveMode.selectable) {
                                FilterChip(selected = chosenMode == m, onClick = { mode = m }, label = { Text(m.label) })
                            }
                        }
                        if (chosenMode == SaveMode.DRIVE) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("업로드 형태")
                                for (f in DriveForm.entries) {
                                    FilterChip(selected = chosenForm == f, onClick = { form = f }, label = { Text(f.label) })
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { saveAfterDelete = false; confirmDelete = true },
                                enabled = selected.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                            ) { Text("선택 삭제 (${selected.size})") }
                            Button(
                                onClick = {
                                    if (selected.isEmpty()) {
                                        vm.save(postId, chosenMode, chosenForm)
                                        onBack()
                                    } else {
                                        saveAfterDelete = true
                                        confirmDelete = true
                                    }
                                },
                                enabled = keep > 0,
                                modifier = Modifier.weight(1f),
                            ) { Text("저장 (${keep}장)") }
                        }
                        if (selected.isNotEmpty()) {
                            Text("선택한 사진은 지워지고 나머지만 저장돼요", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
    ) { padding ->
        when {
            files == null -> Box(Modifier.fillMaxSize().padding(padding))
            all.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("확인할 파일이 없어요")
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(all, key = { it.name }) { f ->
                    val isSel = f.name in selected
                    Box(
                        Modifier
                            .aspectRatio(1f)
                            .combinedClickable(
                                enabled = !saving,
                                onClick = { selected = if (isSel) selected - f.name else selected + f.name },
                                onLongClick = { preview = f },
                            )
                    ) {
                        AsyncImage(
                            model = f,
                            contentDescription = f.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                        if (FileNames.isVideo(f.name)) {
                            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.align(Alignment.Center))
                        }
                        Text(
                            f.name,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x88000000)).padding(horizontal = 4.dp),
                        )
                        if (isSel) {
                            Box(Modifier.fillMaxSize().background(Color(0x99000000)))
                            Icon(
                                Icons.Default.CheckCircle, contentDescription = "선택됨",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    preview?.let { f -> PreviewDialog(f, onDismiss = { preview = null }) }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("${selected.size}장 삭제") },
            text = {
                Text(
                    if (saveAfterDelete) "선택한 ${selected.size}장을 지우고 나머지 ${keep}장을 ${chosenMode.label}에 저장할까요?"
                    else "선택한 사진을 지울까요? 지운 사진은 저장되지 않아요."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val names = selected
                    confirmDelete = false
                    selected = emptySet()
                    val thenSave = saveAfterDelete
                    vm.deletePendingFiles(postId, names) {
                        reload++
                        if (thenSave) {
                            vm.save(postId, chosenMode, chosenForm)
                            onBack()
                        }
                    }
                }) { Text(if (saveAfterDelete) "삭제하고 저장" else "삭제") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }

    LaunchedEffect(post) {
        // 다른 곳에서 삭제됐거나 저장이 끝났으면 닫기
        val p = post
        if (p != null && p.status != PostStatus.REVIEW && p.status != PostStatus.SAVING) onBack()
    }
}

/** 길게 눌러 크게 보기 */
@Composable
fun PreviewDialog(file: File, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            if (FileNames.isVideo(file.name)) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoPath(file.absolutePath)
                            setOnPreparedListener { it.isLooping = true; start() }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                AsyncImage(model = file, contentDescription = file.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            Text(
                file.name, color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(24.dp),
            )
        }
    }
}
