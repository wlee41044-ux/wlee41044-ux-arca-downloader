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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.activity.compose.BackHandler
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.Color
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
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
    ArchiveStorage.CLOUD -> "텔레그램 + 메가"
    else -> "드라이브 · ${p.accountEmail ?: "?"}"
}

/** "보관함" 탭: 글 목록, 제목 검색, 저장 위치/채널/계정 필터 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchiveScreen(
    vm: ArchiveViewModel,
    onOpen: (Long) -> Unit,
    onRead: (Long) -> Unit,
    onPlay: (Long) -> Unit,
    /** 서재 모드에서 뒤로 가기 / [작업실] → 작업실 */
    onExit: () -> Unit,
    /** 고른 책 번역하기 (다른 AI 앱용 ZIP 만들기 → 작업실) */
    onTranslate: (List<Long>) -> Unit = {},
    /** 재번역을 시작함 → 진행이 보이는 작업실로 */
    onShowTranslate: () -> Unit = {},
) {
    val context = LocalContext.current
    val rows by vm.rows.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val emails by vm.emails.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val working by vm.working.collectAsStateWithLifecycle()
    // 길게 눌러 고르기 → 분류 이동 / 이름 바꾸기 / 삭제
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var unmarking by remember { mutableStateOf<ArchivePost?>(null) }
    var deleting by remember { mutableStateOf<List<ArchivePost>?>(null) }
    var renaming by remember { mutableStateOf<ArchivePost?>(null) }
    var moving by remember { mutableStateOf<List<ArchivePost>?>(null) }
    var managing by remember { mutableStateOf(false) }
    var migrating by remember { mutableStateOf<List<ArchivePost>?>(null) }
    val drivePosts by vm.drivePosts.collectAsStateWithLifecycle()
    val shelf by vm.shelf.collectAsStateWithLifecycle()
    var pulled by remember { mutableStateOf<ArchiveRow?>(null) }
    val selectedPosts = rows.map { it.post }.filter { it.id in selected }
    val routes by vm.translationOf.collectAsStateWithLifecycle()
    /** 재번역할 책들(자동 역식한 것)과, 고른 책 중 빠지는 수 */
    var again by remember { mutableStateOf<Pair<List<Long>, Int>?>(null) }
    var more by remember { mutableStateOf(false) }
    val toGallery = rememberGalleryExport()
    val catNames = categories.associate { it.id to it.name }
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(enabled = shelf && selected.isEmpty()) { onExit() }
    val fromComputer by vm.fromComputer.collectAsStateWithLifecycle()
    val totals by vm.totals.collectAsStateWithLifecycle()
    /** "글 N개 · 총 X" (검색·필터 중이면 보이는 것도 함께) */
    val totalText = run {
        val all = "글 ${totals.first}개 · 총 ${io.github.arcadownloader.core.Sizes.human(totals.second)}"
        if (rows.size == totals.first) all
        else "$all (보이는 ${rows.size}개 · ${io.github.arcadownloader.core.Sizes.human(rows.sumOf { it.post.totalBytes })})"
    }
    var showFilters by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    /** 디지털 모드 끄기: 옛날 모니터처럼 가로줄로 줄었다가 점으로 사라짐 */
    val powerOff = remember { androidx.compose.animation.core.Animatable(0f) }
    HideSystemBars(shelf)
    LaunchedEffect(shelf) { if (shelf) powerOff.snapTo(0f) }

    LaunchedEffect(message) {
        message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.message.value = null }
    }

    val filterPanel: @Composable () -> Unit = {
    run {
        OutlinedTextField(
            value = filter.query,
            onValueChange = { q -> vm.filter.value = filter.copy(query = q) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = { Text("제목 검색") },
        )
    }
    run {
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
            FilterChip(
                selected = filter.kind == ArchiveViewModel.KIND_CLOUD,
                onClick = { vm.filter.value = filter.copy(kind = ArchiveViewModel.KIND_CLOUD) },
                label = { Text("텔레그램 + 메가") },
            )
        }
    }
    run {
        ChipRow {
            Text("번역", style = MaterialTheme.typography.labelMedium)
            FilterChip(selected = filter.translation == null, onClick = { vm.filter.value = filter.copy(translation = null) }, label = { Text("전체") })
            for ((key, name) in listOf(
                ArchiveViewModel.TR_AUTO to "자동 역식", ArchiveViewModel.TR_AI to "AI 번역본",
                ArchiveViewModel.TR_NONE to "번역 안 함", ArchiveViewModel.TR_KOREAN to "한국어 책",
            )) FilterChip(selected = filter.translation == key, onClick = { vm.filter.value = filter.copy(translation = key) }, label = { Text(name) })
        }
    }
    if (categories.isNotEmpty() || filter.categoryId != null) run {
        ChipRow {
            Text("분류", style = MaterialTheme.typography.labelMedium)
            FilterChip(selected = filter.categoryId == null, onClick = { vm.filter.value = filter.copy(categoryId = null) }, label = { Text("전체") })
            FilterChip(
                selected = filter.categoryId == ArchiveViewModel.UNCATEGORIZED,
                onClick = { vm.filter.value = filter.copy(categoryId = ArchiveViewModel.UNCATEGORIZED) },
                label = { Text("미분류") },
            )
            for (c in categories) {
                FilterChip(selected = filter.categoryId == c.id, onClick = { vm.filter.value = filter.copy(categoryId = c.id) }, label = { Text(c.name) })
            }
        }
    }
    if (channels.size > 1 || filter.channel != null) run {
        ChipRow {
            Text("채널", style = MaterialTheme.typography.labelMedium)
            FilterChip(selected = filter.channel == null, onClick = { vm.filter.value = filter.copy(channel = null) }, label = { Text("전체") })
            for (c in channels) {
                FilterChip(selected = filter.channel == c, onClick = { vm.filter.value = filter.copy(channel = c) }, label = { Text(c) })
            }
        }
    }
    if (emails.size > 1 || filter.accountEmail != null) run {
        ChipRow {
            Text("계정", style = MaterialTheme.typography.labelMedium)
            FilterChip(selected = filter.accountEmail == null, onClick = { vm.filter.value = filter.copy(accountEmail = null) }, label = { Text("전체") })
            for (e in emails) {
                FilterChip(selected = filter.accountEmail == e, onClick = { vm.filter.value = filter.copy(accountEmail = e) }, label = { Text(e) })
            }
        }
    }
    }

    Box(Modifier.fillMaxSize().background(if (powerOff.value > 0f) Color.Black else Color.Transparent)) {
    Scaffold(
        modifier = Modifier.graphicsLayer {
            val t = powerOff.value
            scaleY = 1f - 0.995f * (t / 0.55f).coerceAtMost(1f)
            scaleX = 1f - ((t - 0.55f) / 0.45f).coerceIn(0f, 1f)
        },
        topBar = {
            if (selected.isEmpty() && shelf) {
                // 서재 모드는 방 화면 위에 작은 버튼만 (아래 content 에서)
            } else if (selected.isEmpty()) {
                TopAppBar(
                    title = {
                        Column {
                            Text("보관함")
                            Text(totalText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            if (powerOff.value == 0f) scope.launch {
                                powerOff.animateTo(1f, androidx.compose.animation.core.tween(520, easing = androidx.compose.animation.core.LinearEasing))
                                vm.fromComputer.value = true
                                vm.setShelf(true)
                            }
                        }) { PowerIcon(MaterialTheme.colorScheme.onSurface) }
                        if (working) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                        TextButton(onClick = { managing = true }) { Text("분류 관리") }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("${selected.size}개 선택") },
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, "선택 취소") } },
                    actions = {
                        // 번역하기: 드라이브·텔레그램/메가에 올린 책만 (폰 저장 책은 원본을 못 꺼냄)
                        val translatable = selectedPosts.filter { ArchiveStorage.isDrive(it.storage) || it.storage == ArchiveStorage.CLOUD }
                        if (translatable.isNotEmpty()) TextButton(onClick = {
                            onTranslate(translatable.map { it.id })
                            selected = emptySet()
                        }) { Text("번역하기") }
                        // 재번역하기: 전에 자동 역식한 책을 원본으로 되돌리지 않고 바로 새로 번역
                        val redo = translatable.filter { routes[it.id] == ArchiveViewModel.TR_AUTO }
                        if (redo.isNotEmpty()) TextButton(onClick = { again = redo.map { it.id } to selectedPosts.size - redo.size }) { Text("재번역하기") }
                        IconButton(onClick = { deleting = selectedPosts }) { Icon(Icons.Default.Delete, "삭제") }
                        // 나머지는 메뉴로 (한 줄에 다 안 들어가 잘렸음)
                        Box {
                            IconButton(onClick = { more = true }) { Icon(Icons.Default.MoreVert, "더 보기") }
                            androidx.compose.material3.DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                @Composable
                                fun Item(label: String, go: () -> Unit) = androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { more = false; go() })
                                Item("분류 이동") { moving = selectedPosts }
                                if (selectedPosts.size == 1) Item("이름 바꾸기") { renaming = selectedPosts[0] }
                                if (selectedPosts.size == 1 && rows.any { it.post.id == selectedPosts[0].id && ArchiveViewModel.canTranslate(it.post, it.video) }) Item("워터마크 지우기") { unmarking = selectedPosts[0] }
                                // 갤러리에 저장 / 앱에 받아 두기(인터넷 없이 고화질로). 드라이브·텔레그램/메가 책만
                                val saveable = selectedPosts.filter { io.github.arcadownloader.viewer.OfflineSaver.canSave(it.storage) }
                                if (saveable.isNotEmpty()) {
                                    val app = io.github.arcadownloader.ArcaApp.from(LocalContext.current)
                                    val allPinned = saveable.all { io.github.arcadownloader.viewer.ViewCache.isOffline(app, it.id) }
                                    Item("갤러리에 저장") { toGallery(saveable.map { it.id }); selected = emptySet() }
                                    Item(if (allPinned) "앱에 받은 것 지우기" else "앱에 받아 두기") {
                                        if (allPinned) io.github.arcadownloader.viewer.OfflineSaver.unpin(app, saveable.map { it.id })
                                        else io.github.arcadownloader.viewer.OfflineSaver.pin(app, saveable.map { it.id })
                                        selected = emptySet()
                                    }
                                }
                                val drive = selectedPosts.filter { ArchiveStorage.isDrive(it.storage) }
                                if (drive.isNotEmpty()) Item("옮기기 (텔레그램 + 메가로)") { migrating = drive }
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        androidx.compose.animation.Crossfade(targetState = shelf, animationSpec = androidx.compose.animation.core.tween(280), label = "mode") { isShelf ->
        if (isShelf) Box(Modifier.fillMaxSize().padding(padding)) {
            ShelfRoom(
                rows = rows,
                selected = selected,
                pulledId = pulled?.post?.id,
                onTap = { row ->
                    if (selected.isEmpty()) pulled = row
                    else selected = if (row.post.id in selected) selected - row.post.id else selected + row.post.id
                },
                onLongPress = { row -> selected = selected + row.post.id },
                fromComputer = fromComputer,
                onArrived = { vm.fromComputer.value = false },
                onPowerOn = { scope.launch { powerOff.snapTo(0f) }; vm.setShelf(false) },
            )
            if (selected.isEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onExit) { Text("← 작업실", color = Color(0xFF3A342C)) }
                    Text(
                        totalText, color = Color(0xFF3A342C), style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    if (working) CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
                    IconButton(onClick = { showFilters = !showFilters }) {
                        Icon(if (showFilters) Icons.Default.Close else Icons.Default.Search, "검색·필터", tint = Color(0xFF3A342C))
                    }
                }
            }
            if (showFilters && selected.isEmpty()) {
                androidx.compose.material3.Card(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 56.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { filterPanel() }
                }
            }
            if (rows.isEmpty()) {
                Text(
                    "보관함이 비어 있어요. 확인 화면에서 저장하면 진열대에 꽂혀요.",
                    color = Color(0xFF3A342C), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp, start = 24.dp, end = 24.dp),
                )
            }
        } else
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (drivePosts.isNotEmpty() && selected.isEmpty()) item {
                androidx.compose.material3.Card {
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("구글 드라이브 글 ${drivePosts.size}개")
                        Text(
                            "원본 글에서 다시 받아 텔레그램(사진) + 메가(영상)로 저장할 수 있어요. 분류와 날짜는 그대로예요.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        androidx.compose.material3.Button(onClick = { migrating = drivePosts }) { Text("모두 텔레그램 + 메가로 옮기기") }
                    }
                }
            }
            item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { filterPanel() } }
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
                        .background(if (row.post.id in selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                if (selected.isEmpty()) onOpen(row.post.id)
                                else selected = if (row.post.id in selected) selected - row.post.id else selected + row.post.id
                            },
                            onLongClick = { selected = selected + row.post.id },
                        )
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
                        row.post.categoryId?.let { catNames[it] }?.let {
                            Text("분류: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, maxLines = 1)
                        }
                        if (row.needsReauth) {
                            Text("다시 로그인 필요", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
        }
    }
    }

    pulled?.let { row ->
        PulledBook(
            row = row,
            category = row.post.categoryId?.let { catNames[it] },
            onRead = { pulled = null; if (row.video) onPlay(row.post.id) else onRead(row.post.id) },
            onInfo = { pulled = null; onOpen(row.post.id) },
            onPutBack = { pulled = null },
            onTranslate = if (ArchiveViewModel.canTranslate(row.post, row.video)) ({ pulled = null; onTranslate(listOf(row.post.id)) }) else null,
        )
    }
    again?.let { (ids, skipped) -> RetranslateDialog(ids, skipped, onClose = { again = null }) { selected = emptySet(); onShowTranslate() } }
    unmarking?.let { p -> WatermarkDialog(p) { unmarking = null } }
    migrating?.let { list ->
        MigrateDialog(list, onDismiss = { migrating = null }, onConfirm = {
            vm.migrate(list)
            migrating = null
            selected = emptySet()
        })
    }
    deleting?.let { list ->
        DeleteArchiveDialog(list, onDismiss = { deleting = null }, onConfirm = { alsoDrive ->
            list.forEach { vm.delete(it, alsoDrive) }
            deleting = null
            selected = emptySet()
        })
    }
    renaming?.let { p ->
        RenameArchiveDialog(p, onDismiss = { renaming = null }, onConfirm = { t ->
            vm.rename(p, t)
            renaming = null
            selected = emptySet()
        })
    }
    moving?.let { list ->
        MoveToCategoryDialog(
            count = list.size,
            current = list.map { it.categoryId }.distinct().singleOrNull(),
            categories = categories,
            onDismiss = { moving = null },
            onNewCategory = { name -> vm.addCategory(name) { id -> vm.move(list, id) }; moving = null; selected = emptySet() },
            onPick = { id -> vm.move(list, id); moving = null; selected = emptySet() },
        )
    }
    if (managing) {
        ManageCategoriesDialog(
            categories = categories,
            onDismiss = { managing = false },
            onAdd = { vm.addCategory(it) },
            onRename = { c, n -> vm.renameCategory(c, n) },
            onDelete = { vm.deleteCategory(it) },
        )
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
