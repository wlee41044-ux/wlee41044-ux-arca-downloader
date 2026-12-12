package io.github.arcadownloader.stickers

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import io.github.arcadownloader.core.StickerBook
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

// 흰 사진첩: 아이보리빛 흰 종이, 아주 옅은 칸, 리넨 하드커버
private val PAPER = Color(0xFFFDFCF9)
private val SLOT = Color(0xFFF2F0EB)
private val COVER = Color(0xFFE4DFD6)
private val INK = Color(0xFF3A3632)
private val FAINT = Color(0xFF9A948B)

/** 한 권뿐인 짤 스티커북: 붙인 순서대로 3×4 격자에 한 장씩, 다 차면 다음 장 */
@Composable
fun StickerBookScreen(
    fresh: MutableStateFlow<Set<String>>,
    onClose: () -> Unit,
    onDownloads: (DownloadImport.Found) -> Unit,
    pagePick: MutableStateFlow<StickerStore.UrlResult.Page?>,
    onPagePaste: (List<String>, StickerStore.UrlResult.Page) -> Unit,
    grab: MutableStateFlow<SiteGrab?>,
    onGrabClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // ---- 웹에서 받은 짤: 다운로드 폴더에 새로 생긴 사진을 열 때마다(앱으로 돌아올 때 포함) 자동으로 붙임 ----
    var access by remember { mutableStateOf(DownloadImport.hasAccess(context)) }
    var auto by remember { mutableStateOf(DownloadImport.isAuto(context)) }
    var dlMenu by remember { mutableStateOf(false) }
    /** 처음 한 번: 이미 있던 다운로드 사진을 다 붙일지 */
    var firstFound by remember { mutableStateOf<DownloadImport.Found?>(null) }
    var resumeTick by remember { mutableStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val askPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { resumeTick++ }
    LaunchedEffect(resumeTick, auto) {
        access = DownloadImport.hasAccess(context)
        if (!access || !auto || firstFound != null) return@LaunchedEffect
        if (DownloadImport.isFirstTime(context)) {
            val f = DownloadImport.find(context, -1L)
            if (f.uris.isEmpty()) DownloadImport.markSeen(context, f.maxId) else firstFound = f
        } else {
            val f = DownloadImport.find(context)
            if (f.uris.isNotEmpty()) onDownloads(f)
        }
    }
    val items by StickerStore.items.collectAsState()
    val freshNames by fresh.collectAsState()
    val pageCount = StickerBook.pages(items.size)
    val pager = rememberPagerState(initialPage = StickerBook.pageOf(items.size - 1)) { pageCount }
    var opened by remember { mutableStateOf<File?>(null) }
    var peel by remember { mutableStateOf<File?>(null) }
    /** 꾹 눌러 고르기: null = 고르는 중 아님 */
    var selected by remember { mutableStateOf<Set<String>?>(null) }
    var peelMany by remember { mutableStateOf(false) }
    BackHandler(enabled = selected != null) { selected = null }
    LaunchedEffect(items) { selected = selected?.filter { n -> items.any { it.name == n } }?.toSet() }

    // 새로 붙인 스티커가 있는 장을 펼치고, 붙는 모션이 끝나면 '새것' 표시 지움
    LaunchedEffect(freshNames, items.size) {
        if (freshNames.isEmpty()) return@LaunchedEffect
        val first = items.indexOfFirst { it.name in freshNames }
        if (first < 0) return@LaunchedEffect
        pager.animateScrollToPage(StickerBook.pageOf(first))
        delay(3000)
        fresh.value = emptySet()
    }
    // 처음 열 때는 마지막으로 붙인 장
    var jumped by remember { mutableStateOf(false) }
    LaunchedEffect(items.size) {
        if (!jumped && items.isNotEmpty()) { jumped = true; pager.scrollToPage(StickerBook.pageOf(items.size - 1)) }
    }

    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFEFECE7), Color(0xFFDCD7CF)))),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            val sel = selected
            if (sel != null) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = null }) { Icon(Icons.Default.Close, "고르기 끝", tint = INK) }
                Text("${sel.size}장 고름", color = INK, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.weight(1f))
                val pageNames = items.drop(pager.currentPage * StickerBook.PER_PAGE).take(StickerBook.PER_PAGE).map { it.name }
                TextButton(onClick = {
                    selected = if (pageNames.all { it in sel }) sel - pageNames.toSet() else sel + pageNames
                }) { Text(if (pageNames.isNotEmpty() && pageNames.all { it in sel }) "이 장 풀기" else "이 장 모두", color = INK) }
                IconButton(onClick = { if (sel.isNotEmpty()) peelMany = true }, enabled = sel.isNotEmpty()) {
                    Icon(Icons.Default.Delete, "고른 것 떼기", tint = if (sel.isNotEmpty()) Color(0xFFC62828) else FAINT)
                }
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "닫기", tint = INK) }
                Text("짤 스티커북", color = INK, fontFamily = FontFamily.Serif, fontSize = 19.sp)
                Spacer(Modifier.weight(1f))
                Text("${items.size}장", color = FAINT, fontSize = 13.sp, modifier = Modifier.padding(end = 4.dp))
                TextButton(onClick = { dlMenu = true }) {
                    Text(if (access && auto) "다운로드 ✓" else "다운로드 가져오기", color = INK, fontSize = 13.sp)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                val ratio = 0.74f
                val w = if (maxWidth / maxHeight > ratio) maxHeight * ratio else maxWidth
                // 리넨 하드커버 → 겹친 종이 단면(오른쪽·아래) → 맨 위 흰 종이
                Box(
                    Modifier.width(w).aspectRatio(ratio).shadow(14.dp, RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp, topStart = 2.dp, bottomStart = 2.dp))
                        .background(COVER, RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp, topStart = 2.dp, bottomStart = 2.dp))
                        .padding(start = 0.dp, top = 5.dp, end = 5.dp, bottom = 5.dp),
                ) {
                    PageEdges(Modifier.fillMaxSize())
                    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                        StickerPage(
                            page, items, freshNames, selected,
                            onOpen = { f ->
                                val sel = selected
                                if (sel == null) opened = f
                                else selected = if (f.name in sel) sel - f.name else sel + f.name
                            },
                            onLong = { f -> selected = (selected ?: emptySet()) + f.name },
                        )
                    }
                    // 묶인 쪽(왼쪽) 그늘: 종이가 제본으로 휘어 들어가는 느낌
                    Box(
                        Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxSize()
                            .background(Brush.horizontalGradient(listOf(Color(0x33000000), Color(0x0F000000), Color.Transparent))),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }, enabled = pager.currentPage > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "앞 장", tint = INK)
                }
                Text("${pager.currentPage + 1} / $pageCount", color = FAINT, fontFamily = FontFamily.Serif, fontSize = 13.sp)
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }, enabled = pager.currentPage < pageCount - 1) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "다음 장", tint = INK)
                }
            }
        }
    }

    if (dlMenu) {
        AlertDialog(
            onDismissRequest = { dlMenu = false },
            title = { Text("웹에서 받은 짤") },
            text = {
                Text(
                    if (!access) "브라우저 등으로 다운로드 폴더에 받은 사진을 스티커북에 자동으로 붙여요. 사진 읽기 권한을 허용해 주세요."
                    else if (auto) "스티커북을 열 때마다 다운로드 폴더에 새로 받은 사진을 자동으로 붙여요."
                    else "자동 붙이기가 꺼져 있어요. [지금 가져오기]로 그동안 새로 받은 사진을 붙일 수 있어요.",
                )
            },
            confirmButton = {
                if (!access) TextButton(onClick = {
                    dlMenu = false
                    val perms = if (android.os.Build.VERSION.SDK_INT >= 34)
                        arrayOf(DownloadImport.permission, android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else arrayOf(DownloadImport.permission)
                    askPermission.launch(perms)
                }) { Text("허용하기") }
                else TextButton(onClick = {
                    dlMenu = false
                    scope.launch {
                        if (DownloadImport.isFirstTime(context)) firstFound = DownloadImport.find(context, -1L).takeIf { it.uris.isNotEmpty() }
                        else {
                            val f = DownloadImport.find(context)
                            if (f.uris.isEmpty()) android.widget.Toast.makeText(context, "새로 받은 사진이 없어요", android.widget.Toast.LENGTH_SHORT).show()
                            else onDownloads(f)
                        }
                    }
                }) { Text("지금 가져오기") }
            },
            dismissButton = {
                if (access) TextButton(onClick = { auto = !auto; DownloadImport.setAuto(context, auto); dlMenu = false }) {
                    Text(if (auto) "자동 끄기" else "자동 켜기")
                } else TextButton(onClick = { dlMenu = false }) { Text("닫기") }
            },
        )
    }
    val g by grab.collectAsState()
    g?.let { SiteGrabScreen(it, onClose = onGrabClose, onPick = { urls -> pagePick.value = StickerStore.UrlResult.Page(urls, it.pageUrl) }) }
    val pick by pagePick.collectAsState()
    pick?.let { p -> PagePicker(p, onCancel = { pagePick.value = null }, onPaste = { onPagePaste(it, p) }) }
    firstFound?.let { f ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("다운로드 폴더에 사진이 ${f.uris.size}장 있어요") },
            text = { Text("이미 받아 둔 사진도 모두 붙일까요? 앞으로 새로 받는 사진은 자동으로 붙여요.") },
            confirmButton = { TextButton(onClick = { firstFound = null; onDownloads(f) }) { Text("모두 붙이기") } },
            dismissButton = { TextButton(onClick = { firstFound = null; DownloadImport.markSeen(context, f.maxId) }) { Text("새로 받는 것만") } },
        )
    }
    opened?.let { f ->
        Dialog(onDismissRequest = { opened = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f)).clickable { opened = null }, horizontalAlignment = Alignment.CenterHorizontally) {
                AsyncImage(model = f, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp))
                Row(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
                    TextButton(onClick = { share(context, f) }) { Text("공유", color = Color.White) }
                    TextButton(onClick = { peel = f }) { Text("떼기", color = Color(0xFFFF8A80)) }
                    TextButton(onClick = { opened = null }) { Text("닫기", color = Color.White) }
                }
            }
        }
    }
    if (peelMany) {
        val names = selected.orEmpty()
        AlertDialog(
            onDismissRequest = { peelMany = false },
            title = { Text("고른 스티커 ${names.size}장을 뗄까요?") },
            text = { Text("스티커북에서 지워져요. 뒤의 스티커들이 앞으로 당겨져요.") },
            confirmButton = {
                TextButton(onClick = {
                    peelMany = false
                    val files = items.filter { it.name in names }
                    selected = null
                    scope.launch { StickerStore.removeAll(context, files) }
                }) { Text("떼기") }
            },
            dismissButton = { TextButton(onClick = { peelMany = false }) { Text("취소") } },
        )
    }
    peel?.let { f ->
        AlertDialog(
            onDismissRequest = { peel = null },
            title = { Text("이 스티커를 뗄까요?") },
            text = { Text("스티커북에서 지워져요. 뒤의 스티커들이 한 칸씩 당겨져요.") },
            confirmButton = { TextButton(onClick = { peel = null; opened = null; scope.launch { StickerStore.remove(context, f) } }) { Text("떼기") } },
            dismissButton = { TextButton(onClick = { peel = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun StickerPage(page: Int, items: List<File>, fresh: Set<String>, selected: Set<String>?, onOpen: (File) -> Unit, onLong: (File) -> Unit) {
    val start = page * StickerBook.PER_PAGE
    Box(
        Modifier.fillMaxSize().padding(end = 3.dp, bottom = 3.dp)
            .shadow(1.dp, RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
            .background(PAPER, RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
            .padding(start = 26.dp, top = 22.dp, end = 16.dp, bottom = 30.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (r in 0 until StickerBook.ROWS) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (c in 0 until StickerBook.COLS) {
                        val i = start + r * StickerBook.COLS + c
                        Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                            Box(Modifier.fillMaxSize().background(SLOT, RoundedCornerShape(3.dp)))
                            items.getOrNull(i)?.let { f ->
                                Sticker(
                                    f, f.name in fresh, order = fresh.count { it < f.name },
                                    checked = selected?.let { f.name in it }, onClick = { onOpen(f) }, onLong = { onLong(f) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (page == 0 && items.isEmpty()) {
            Text(
                "갤러리나 다른 앱에서 짤을 공유하고\n[짤 스티커북]을 고르면 여기에 붙어요",
                color = FAINT, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 20.sp,
                modifier = Modifier.align(Alignment.Center).background(PAPER.copy(alpha = 0.9f)).padding(12.dp),
            )
        }
        Text(
            "${page + 1}", color = FAINT, fontSize = 11.sp, fontFamily = FontFamily.Serif,
            modifier = Modifier.align(Alignment.BottomCenter).offset(y = 20.dp),
        )
    }
}

/** 오른쪽·아래로 살짝 보이는 겹친 종이 단면 */
@Composable
private fun PageEdges(modifier: Modifier) {
    Canvas(modifier) {
        val step = 1.dp.toPx()
        for (k in 3 downTo 1) {
            drawRoundRect(
                color = if (k % 2 == 0) Color(0xFFF4F2ED) else Color(0xFFE9E6E0),
                topLeft = Offset(0f, k * step * 0.4f),
                size = Size(size.width - (3 - k) * step, size.height - (3 - k) * step),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )
        }
    }
}

/** 사진 한 장: 칸에 반듯하게, 얇은 흰 테두리 + 옅은 그림자. 새로 붙인 것은 살짝 떠 있다가 내려앉음 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun Sticker(file: File, isFresh: Boolean, order: Int, checked: Boolean?, onClick: () -> Unit, onLong: () -> Unit) {
    val scale = remember(file.name) { Animatable(if (isFresh) 1.25f else 1f) }
    val alpha = remember(file.name) { Animatable(if (isFresh) 0f else 1f) }
    LaunchedEffect(file.name, isFresh) {
        if (!isFresh) return@LaunchedEffect
        delay(300L + order * 160L)
        launch { alpha.animateTo(1f, tween(200)) }
        scale.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow))
    }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                scaleX = scale.value; scaleY = scale.value
                this.alpha = alpha.value
            }
            .shadow((1.5f + (scale.value - 1f) * 30f).dp, RoundedCornerShape(2.dp))
            .background(Color.White, RoundedCornerShape(2.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .then(if (checked == true) Modifier.border(2.5.dp, Color(0xFF2D5BD7), RoundedCornerShape(2.dp)) else Modifier)
            .padding(3.dp),
    ) {
        AsyncImage(
            model = file, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(1.dp))
                .graphicsLayer { this.alpha = if (checked == false) 0.5f else 1f },
        )
        if (checked != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp)
                    .background(if (checked) Color.White else Color.White.copy(alpha = 0.75f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) Icon(Icons.Default.CheckCircle, "고름", tint = Color(0xFF2D5BD7), modifier = Modifier.size(20.dp))
                else Box(Modifier.size(14.dp).border(1.5.dp, Color.Gray, RoundedCornerShape(7.dp)))
            }
        }
    }
}

private fun share(context: android.content.Context, f: File) {
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "image/*"
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "짤 보내기"))
}

/**
 * 공유받은 웹 페이지의 사진들 → 붙일 것 고르기 (기본 모두).
 * (재요청: 가로 모드에서 화면 밖으로 밀리고 세로 모드에서도 [모두 풀기]를 못 누름) 창을 화면 끝까지 펴고
 * 상태 표시줄·내비게이션 막대·카메라 구멍을 피해서 그림. 버튼은 모두 아래 막대(엄지 닿는 곳)에.
 */
@Composable
private fun PagePicker(page: StickerStore.UrlResult.Page, onCancel: () -> Unit, onPaste: (List<String>) -> Unit) {
    val context = LocalContext.current
    var chosen by remember(page) { mutableStateOf(page.urls.toSet()) }
    val all = chosen.size == page.urls.size
    FullScreenDialog(onDismiss = onCancel, background = PAPER) {
        Column(Modifier.fillMaxSize().background(PAPER)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCancel) { Icon(Icons.Default.Close, "취소", tint = INK) }
                Text("사진 ${page.urls.size}장 · ${chosen.size}장 고름", color = INK, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1)
                // 붙이기 버튼은 위에도 (아래 막대가 손에 안 닿는 폰이 있어서)
                androidx.compose.material3.Button(onClick = { onPaste(page.urls.filter { it in chosen }) }, enabled = chosen.isNotEmpty()) {
                    Text("${chosen.size}장 붙이기", fontWeight = FontWeight.Bold)
                }
            }
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                // 세로는 3열, 가로는 넓이에 맞춰 더 많이
                columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(110.dp),
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp),
            ) {
                items(page.urls.size) { i ->
                    val u = page.urls[i]
                    val on = u in chosen
                    var failed by remember(u) { mutableStateOf(false) }
                    Box(
                        Modifier.padding(3.dp).aspectRatio(1f).clip(RoundedCornerShape(4.dp)).background(SLOT)
                            .border(if (on) 3.dp else 0.dp, if (on) Color(0xFF1E88E5) else Color.Transparent, RoundedCornerShape(4.dp))
                            .clickable { chosen = if (on) chosen - u else chosen + u },
                    ) {
                        AsyncImage(
                            model = coil.request.ImageRequest.Builder(context).data(u)
                                .addHeader("User-Agent", page.ua).addHeader("Referer", page.referer).build(),
                            contentDescription = null, contentScale = ContentScale.Crop,
                            onError = { failed = true },
                            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (on) 1f else 0.45f },
                        )
                        if (failed) Text("미리 보기 없음", color = INK.copy(alpha = 0.5f), fontSize = 11.sp, modifier = Modifier.align(Alignment.Center))
                        if (on) Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF1E88E5), modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.OutlinedButton(onClick = { chosen = if (all) emptySet() else page.urls.toSet() }) {
                    Text(if (all) "모두 풀기" else "모두 고르기", color = INK)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("취소", color = INK) }
                androidx.compose.material3.Button(onClick = { onPaste(page.urls.filter { it in chosen }) }, enabled = chosen.isNotEmpty()) {
                    Text("${chosen.size}장 붙이기", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
