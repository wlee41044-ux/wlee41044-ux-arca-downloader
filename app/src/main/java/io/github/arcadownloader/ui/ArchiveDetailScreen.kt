package io.github.arcadownloader.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.viewer.ImageLoad
import io.github.arcadownloader.viewer.LoadOverlay
import io.github.arcadownloader.viewer.ViewerDialog
import io.github.arcadownloader.viewer.ViewerViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val detailDate = SimpleDateFormat("yyyy.M.d HH:mm", Locale.KOREA)

/** 보관함 글 상세: 썸네일 그리드 + 드라이브 폴더/원본 게시글 열기 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArchiveDetailScreen(
    vm: ArchiveViewModel,
    viewer: ViewerViewModel,
    archiveId: Long,
    onBack: () -> Unit,
    onOpenAccounts: () -> Unit,
) {
    val context = LocalContext.current
    val post by vm.observe(archiveId).collectAsState(initial = null)
    val images by vm.observeImages(archiveId).collectAsState(initial = emptyList())
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var migrating by remember { mutableStateOf(false) }
    val categories by vm.categories.collectAsStateWithLifecycle()
    val working by vm.working.collectAsStateWithLifecycle()
    var viewing by remember { mutableStateOf<Int?>(null) }
    val loads by viewer.loads.collectAsStateWithLifecycle()
    val viewerReauth by viewer.needsReauth.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    // 그리드에 보이는 사진부터 받도록 알려줌 (전체 화면 뷰어가 열려 있으면 그쪽이 우선)
    LaunchedEffect(grid, images) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.mapNotNull { info -> images.getOrNull(info.index - 1)?.idx } }
            .collect { idxs -> if (viewing == null && idxs.isNotEmpty()) viewer.setVisible(idxs.min()..idxs.max()) }
    }

    LaunchedEffect(archiveId) { vm.touch(archiveId) }
    // 번역본 ↔ 원본으로 파일이 바뀐 쪽은 열려 있는 화면에서도 새로 받음
    LaunchedEffect(images) { viewer.sync(images) }
    val trVersion by io.github.arcadownloader.viewer.Translations.version.collectAsState()
    val translatedPages by androidx.compose.runtime.produceState(0, archiveId, trVersion) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.arcadownloader.viewer.Translations.counts(context)[archiveId] ?: 0 }
    }
    var editing by remember { mutableStateOf(false) }
    var restoringAll by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    if (editing) AutoEditDialog(archiveId) { editing = false }
    if (restoringAll) androidx.compose.material3.AlertDialog(
        onDismissRequest = { restoringAll = false },
        title = { Text("책 전체를 원본으로 돌릴까요?") },
        text = { Text("번역본 ${translatedPages}쪽을 지우고 원본으로 되돌려요. 다시 보려면 새로 번역해야 해요.") },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                restoringAll = false
                scope.launch {
                    val note = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            io.github.arcadownloader.viewer.TranslationUpload.restore(io.github.arcadownloader.ArcaApp.from(context), archiveId)
                        }
                        "원본으로 돌렸어요"
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "못 돌렸어요: ${e.message?.take(60)}" }
                    Toast.makeText(context, note, Toast.LENGTH_SHORT).show()
                }
            }) { Text("원본으로") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { restoringAll = false }) { Text("취소") } },
    )
    LaunchedEffect(message) {
        message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.message.value = null }
    }

    val p = post
    val drive = p != null && ArchiveStorage.isDrive(p.storage)
    val cloud = p != null && p.storage == ArchiveStorage.CLOUD
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(p?.title ?: "보관함", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
                actions = {
                    if (drive) {
                        if (refreshing) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = { p?.let(vm::refresh) }) { Icon(Icons.Default.Refresh, "새로고침") }
                    }
                    if (working) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    if (p != null) IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, "이름 바꾸기") }
                    if (p != null) IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, "삭제") }
                },
            )
        },
    ) { padding ->
        if (p == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Text("기록이 없어요") }
            return@Scaffold
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            state = grid,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val parts = listOfNotNull("${p.imageCount}장", detailDate.format(Date(p.createdAt)), p.channel)
                    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    Text(storageLabel(p), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    val catName = p.categoryId?.let { id -> categories.firstOrNull { it.id == id }?.name }
                    Text("분류: ${catName ?: "미분류"}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    if (io.github.arcadownloader.viewer.OfflineSaver.canSave(p.storage)) {
                        GalleryRow(p.id)
                        OfflineRow(p.id)
                    }
                    if (ArchiveViewModel.canTranslate(p, images.isNotEmpty() && images.all { io.github.arcadownloader.core.FileNames.isVideo(it.fileName) })) {
                        OutlinedButton(onClick = {
                            ArchiveViewModel.translateRequest.value = listOf(p.id)
                            onBack()
                        }) { Text("번역하기 (자동 역식·ZIP)") }
                    }
                    if (translatedPages > 0) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { editing = true }) { Text("대사 고치기 · 쪽마다 원본으로") }
                        OutlinedButton(onClick = { restoringAll = true }) { Text("책 전체 원본으로") }
                    }
                    if (drive && (viewerReauth || vm.needsReauth(p, accounts))) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("다시 로그인 필요 (${p.accountEmail})", color = MaterialTheme.colorScheme.onErrorContainer)
                                Button(onClick = onOpenAccounts) { Text("계정 화면에서 다시 로그인") }
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (drive && p.driveFolderId != null) {
                            Button(onClick = { openDriveFolder(context, p) }) { Text("드라이브 폴더 열기") }
                        }
                        if (drive) {
                            OutlinedButton(onClick = { migrating = true }) { Text("텔레그램 + 메가로 옮기기") }
                        }
                        if (cloud) {
                            p.location?.let { link -> Button(onClick = { openUrl(context, link) }) { Text("텔레그램에서 열기") } }
                            p.driveFolderId?.let { h ->
                                Button(onClick = { openUrl(context, io.github.arcadownloader.core.Mega.folderUrl(h)) }) { Text("메가 폴더 열기") }
                            }
                        } else if (!drive) {
                            Button(onClick = { openDeviceLocation(context, p) }) { Text("저장 위치 열기") }
                        }
                        OutlinedButton(onClick = { openUrl(context, p.postUrl) }) { Text("원본 게시글 열기") }
                        OutlinedButton(onClick = { moving = true }) { Text("분류 이동") }
                    }
                    if (drive) {
                        Text(
                            "드라이브 앱에서 다른 계정이 열려 있으면 오른쪽 위 프로필을 눌러 ${p.accountEmail} 계정으로 바꿔 주세요.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(images, key = { it.id }) { img ->
                ArchiveThumb(img, if (drive || cloud) loads[img.idx] else null, onClick = {
                    if (drive || cloud) viewing = images.indexOf(img) else openDeviceLocation(context, p)
                })
            }
        }
    }

    val v = viewing
    if (v != null && p != null) {
        ViewerDialog(
            post = p,
            images = images,
            loads = loads,
            startIndex = v,
            onPageVisible = viewer::setVisible,
            onRetry = { viewer.retry(it) },
            onDismiss = { viewing = null },
        )
    }

    if (migrating && p != null) {
        MigrateDialog(listOf(p), onDismiss = { migrating = false }, onConfirm = { migrating = false; vm.migrate(listOf(p)) })
    }
    if (renaming && p != null) {
        RenameArchiveDialog(p, onDismiss = { renaming = false }, onConfirm = { t -> renaming = false; vm.rename(p, t) })
    }
    if (moving && p != null) {
        MoveToCategoryDialog(
            count = 1,
            current = p.categoryId,
            categories = categories,
            onDismiss = { moving = false },
            onNewCategory = { name -> moving = false; vm.addCategory(name) { id -> vm.move(listOf(p), id) } },
            onPick = { id -> moving = false; vm.move(listOf(p), id) },
        )
    }

    if (deleting && p != null) {
        DeleteArchiveDialog(listOf(p), onDismiss = { deleting = false }, onConfirm = { alsoDrive ->
            deleting = false
            vm.delete(p, alsoDrive)
            onBack()
        })
    }
}

@Composable
private fun ArchiveThumb(img: ArchiveImage, load: ImageLoad?, onClick: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val f = img.thumbFile()
        if (f != null) AsyncImage(model = f, contentDescription = img.fileName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text(img.fileName, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        if (img.missing && load?.file == null) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                Text("드라이브에 없음", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        } else {
            LoadOverlay(load)
        }
    }
}

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "열 수 있는 앱이 없어요", Toast.LENGTH_SHORT).show()
    }
}

/** 드라이브 앱이 있으면 드라이브 앱으로, 없으면 브라우저로 연다 */
fun openDriveUrl(context: Context, url: String, email: String?) {
    val uri = Uri.parse(url)
    val driveApp = Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.apps.docs").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(driveApp)
    } catch (e: ActivityNotFoundException) {
        openUrl(context, url)
    }
    if (email != null) Toast.makeText(context, "$email 계정으로 저장된 파일이에요", Toast.LENGTH_SHORT).show()
}

private fun openDriveFolder(context: Context, p: ArchivePost) {
    p.driveFolderId?.let { openDriveUrl(context, DriveApi.folderUrl(it), p.accountEmail) }
}

/** 텔레그램 사진은 그 메시지(같은 채널의 번호), 메가 파일은 글 폴더 */
fun cloudItemUrl(p: ArchivePost, img: io.github.arcadownloader.data.ArchiveImage?): String? {
    val id = img?.driveFileId
    val tgMsg = io.github.arcadownloader.core.Telegram.parseRef(id)?.first
    val first = p.location
    return when {
        tgMsg != null && first != null && first.startsWith("https://t.me/c/") -> first.substringBeforeLast('/') + "/" + tgMsg
        id?.startsWith("mega:") == true && p.driveFolderId != null -> io.github.arcadownloader.core.Mega.folderUrl(p.driveFolderId)
        else -> first ?: p.driveFolderId?.let { io.github.arcadownloader.core.Mega.folderUrl(it) }
    }
}

private fun openDeviceLocation(context: Context, p: ArchivePost) {
    val mode = if (p.storage == ArchiveStorage.ZIP) io.github.arcadownloader.data.SaveMode.ZIP.name else io.github.arcadownloader.data.SaveMode.GALLERY.name
    val intent = Notifications.openSavedIntent(context, mode, p.location?.let(Uri::parse))
    try {
        if (intent != null) context.startActivity(intent) else Toast.makeText(context, "저장 위치를 알 수 없어요", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, "열 수 없어요: ${p.location ?: ""}", Toast.LENGTH_SHORT).show()
    }
}

/** 갤러리로 보내기 (필요하면 권한부터). 책 정보 화면과 보관함 고르기 메뉴가 같이 씀 */
@Composable
internal fun rememberGalleryExport(): (List<Long>) -> Unit {
    val context = LocalContext.current
    val app = remember { io.github.arcadownloader.ArcaApp.from(context) }
    var waiting by remember { mutableStateOf(emptyList<Long>()) }
    fun start(ids: List<Long>) {
        io.github.arcadownloader.save.GalleryExportWorker.start(app, ids)
        val what = if (ids.size > 1) "${ids.size}권을 갤러리에 저장해요" else "갤러리에 저장해요"
        Toast.makeText(context, if (Permissions.needsNotification(context)) what else "$what. 진행은 알림에서 보여요", Toast.LENGTH_SHORT).show()
    }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start(waiting) else Toast.makeText(context, "저장소 권한이 있어야 갤러리에 넣을 수 있어요", Toast.LENGTH_SHORT).show()
    }
    return { ids ->
        if (Permissions.needsStorage(context)) {
            waiting = ids
            ask.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else start(ids)
    }
}

/** 갤러리에 저장 (갤러리 앱에서 보기). 번역한 책은 번역본으로 */
@Composable
private fun GalleryRow(archiveId: Long) {
    val context = LocalContext.current
    val worker = io.github.arcadownloader.save.GalleryExportWorker
    val state by remember(archiveId) { worker.observe(context, archiveId) }.collectAsState(initial = null)
    val send = rememberGalleryExport()
    val s = state
    val saved = s != null && !s.working && s.done > 0
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when {
                s == null -> "갤러리 앱에서 보려면"
                s.working -> if (s.total > 0) "갤러리에 저장하는 중… ${s.done}/${s.total}장" else "갤러리에 저장하려고 기다리는 중…"
                s.done == 0 -> "갤러리에 저장하지 못했어요" + (s.why?.let { "\n$it" } ?: "")
                s.done < s.total -> "갤러리에 ${s.done}장 저장, ${s.total - s.done}장은 못 받았어요"
                else -> "✓ 갤러리에 저장했어요\n앨범 「${s.album}」"
            },
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f),
        )
        when {
            s?.working == true -> TextButton(onClick = { worker.stop(context) }) { Text("멈추기") }
            saved -> {
                TextButton(onClick = { send(listOf(archiveId)) }) { Text("다시 저장") }
                s?.first?.let { uri -> TextButton(onClick = { openGallery(context, uri) }) { Text("보기") } }
            }
            else -> OutlinedButton(onClick = { send(listOf(archiveId)) }) { Text("갤러리에 저장") }
        }
    }
}

private fun openGallery(context: Context, uri: String) {
    val intent = Notifications.openSavedIntent(context, io.github.arcadownloader.data.SaveMode.GALLERY.name, Uri.parse(uri))
    runCatching { context.startActivity(intent) }.onFailure { Toast.makeText(context, "갤러리 앱에서 책 제목 앨범을 찾아 주세요", Toast.LENGTH_SHORT).show() }
}

/** 앱에 받아 두기 (인터넷 없이 이 앱에서 고화질로 보기). 갤러리에는 안 보임 */
@Composable
private fun OfflineRow(archiveId: Long) {
    val context = LocalContext.current
    val app = remember { io.github.arcadownloader.ArcaApp.from(context) }
    val saver = io.github.arcadownloader.viewer.OfflineSaver
    val ver by saver.version.collectAsState()
    val status by saver.status.collectAsState()
    val on = remember(ver) { io.github.arcadownloader.viewer.ViewCache.isOffline(app, archiveId) }
    var missing by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(ver, on) { missing = if (on) saver.missing(app, archiveId) else null }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (on) {
            Text(
                if (missing == 0) "✓ 앱에 받아 뒀어요 (인터넷 없이 고화질)" else "앱에 받는 중… 남은 ${missing ?: "?"}쪽",
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f),
            )
            if (missing != 0) TextButton(onClick = { saver.start(app) }) { Text("이어 받기") }
            TextButton(onClick = { saver.unpin(app, listOf(archiveId)) }) { Text("받은 것 지우기") }
        } else {
            Text("인터넷 없이 이 앱에서 보려면", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { saver.pin(app, listOf(archiveId)) }) { Text("앱에 받아 두기") }
        }
    }
    if (on && status != null && missing != 0) Text(status!!, style = MaterialTheme.typography.bodySmall)
}
