package io.github.arcadownloader.stickers

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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

private val PAPER = Color(0xFFF7F2E6)
private val SLOT = Color(0xFFCFC6B0)
private val COVER = Color(0xFF7A2E3A)

/** 한 권뿐인 짤 스티커북: 붙인 순서대로 3×4 격자에 한 장씩, 다 차면 다음 장 */
@Composable
fun StickerBookScreen(fresh: MutableStateFlow<Set<String>>, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val files = StickerStore.addUris(context, uris)
            fresh.value = files.map { it.name }.toSet()
        }
    }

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
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF3E2C20), Color(0xFF1F150E)))),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            val sel = selected
            if (sel != null) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = null }) { Icon(Icons.Default.Close, "고르기 끝", tint = Color.White) }
                Text("${sel.size}장 고름", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Spacer(Modifier.weight(1f))
                val pageNames = items.drop(pager.currentPage * StickerBook.PER_PAGE).take(StickerBook.PER_PAGE).map { it.name }
                TextButton(onClick = {
                    selected = if (pageNames.all { it in sel }) sel - pageNames.toSet() else sel + pageNames
                }) { Text(if (pageNames.isNotEmpty() && pageNames.all { it in sel }) "이 장 풀기" else "이 장 모두", color = Color.White) }
                IconButton(onClick = { if (sel.isNotEmpty()) peelMany = true }, enabled = sel.isNotEmpty()) {
                    Icon(Icons.Default.Delete, "고른 것 떼기", tint = if (sel.isNotEmpty()) Color(0xFFFF8A80) else Color.Gray)
                }
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "닫기", tint = Color.White) }
                Text("짤 스티커북", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Spacer(Modifier.width(8.dp))
                Text("${items.size}장", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { picker.launch("image/*") }) { Icon(Icons.Default.Add, "짤 붙이기", tint = Color.White) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                val ratio = 0.72f
                val w = if (maxWidth / maxHeight > ratio) maxHeight * ratio else maxWidth
                // 표지(가죽) 위에 종이 한 장
                Box(
                    Modifier.width(w).aspectRatio(ratio).shadow(12.dp, RoundedCornerShape(10.dp))
                        .background(COVER, RoundedCornerShape(10.dp)).padding(start = 18.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                ) {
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
                    Rings(Modifier.align(Alignment.CenterStart).padding(start = 0.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }, enabled = pager.currentPage > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "앞 장", tint = Color.White)
                }
                Text("${pager.currentPage + 1} / $pageCount 장", color = Color.White)
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }, enabled = pager.currentPage < pageCount - 1) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "다음 장", tint = Color.White)
                }
            }
        }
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
    Box(Modifier.fillMaxSize().background(PAPER, RoundedCornerShape(4.dp)).padding(start = 14.dp, top = 12.dp, end = 10.dp, bottom = 10.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in 0 until StickerBook.ROWS) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in 0 until StickerBook.COLS) {
                        val i = start + r * StickerBook.COLS + c
                        Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                            Slot(next = i == items.size)
                            items.getOrNull(i)?.let { f -> Sticker(
                                f, f.name in fresh, order = fresh.count { it < f.name },
                                checked = selected?.let { f.name in it }, onClick = { onOpen(f) }, onLong = { onLong(f) },
                            ) }
                        }
                    }
                }
            }
        }
        Text(
            "${page + 1}", color = SLOT, fontSize = 11.sp, textAlign = TextAlign.End,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 2.dp),
        )
    }
}

/** 빈 자리: 점선 테두리 (다음에 붙을 자리는 + 표시) */
@Composable
private fun Slot(next: Boolean) {
    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
        drawRoundRect(
            color = if (next) Color(0xFFB59A6A) else SLOT,
            cornerRadius = CornerRadius(10.dp.toPx()),
            style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
        )
        if (next) {
            val l = size.minDimension * 0.12f
            val c = center
            drawLine(Color(0xFFB59A6A), Offset(c.x - l, c.y), Offset(c.x + l, c.y), 2.dp.toPx())
            drawLine(Color(0xFFB59A6A), Offset(c.x, c.y - l), Offset(c.x, c.y + l), 2.dp.toPx())
        }
    }
}

/** 스티커 한 장: 흰 테두리 + 그림자 + 살짝 기울기. 새로 붙인 것은 위에서 내려와 '착' 붙음 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun Sticker(file: File, isFresh: Boolean, order: Int, checked: Boolean?, onClick: () -> Unit, onLong: () -> Unit) {
    val tilt = StickerBook.tilt(file.name)
    val scale = remember(file.name) { Animatable(if (isFresh) 1.8f else 1f) }
    val alpha = remember(file.name) { Animatable(if (isFresh) 0f else 1f) }
    val lift = remember(file.name) { Animatable(if (isFresh) 14f else 0f) }
    LaunchedEffect(file.name, isFresh) {
        if (!isFresh) return@LaunchedEffect
        delay(350L + order * 180L)
        launch { alpha.animateTo(1f, tween(160)) }
        launch { lift.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow)) }
        scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow))
    }
    Box(
        Modifier.fillMaxSize().padding(6.dp)
            .graphicsLayer {
                rotationZ = tilt + lift.value
                scaleX = scale.value; scaleY = scale.value
                this.alpha = alpha.value
            }
            .shadow((2f + (scale.value - 1f) * 14f).dp, RoundedCornerShape(10.dp))
            .background(Color.White, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .then(if (checked == true) Modifier.border(3.dp, Color(0xFF2D5BD7), RoundedCornerShape(10.dp)) else Modifier)
            .padding(4.dp),
    ) {
        AsyncImage(
            model = file, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(7.dp))
                .graphicsLayer { this.alpha = if (checked == false) 0.55f else 1f },
        )
        if (checked != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(2.dp).size(22.dp)
                    .background(if (checked) Color.White else Color.White.copy(alpha = 0.7f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) Icon(Icons.Default.CheckCircle, "고름", tint = Color(0xFF2D5BD7), modifier = Modifier.size(22.dp))
                else Box(Modifier.size(16.dp).border(1.5.dp, Color.Gray, RoundedCornerShape(8.dp)))
            }
        }
    }
}

/** 왼쪽 철 고리 */
@Composable
private fun Rings(modifier: Modifier) {
    Canvas(modifier.width(20.dp).fillMaxSize()) {
        val n = 7
        val gap = size.height / (n + 1)
        for (k in 1..n) {
            val y = gap * k
            drawRoundRect(
                Brush.horizontalGradient(listOf(Color(0xFF8E8E8E), Color(0xFFEDEDED), Color(0xFF7A7A7A))),
                topLeft = Offset(size.width * 0.1f, y - 5.dp.toPx()),
                size = Size(size.width * 0.9f, 10.dp.toPx()),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
        }
    }
}

private fun share(context: android.content.Context, f: File) {
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "image/*"
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "짤 보내기"))
}
