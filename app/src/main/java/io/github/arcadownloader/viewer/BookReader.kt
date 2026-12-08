package io.github.arcadownloader.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.ui.ArchiveViewModel
import io.github.arcadownloader.ui.thumbFile
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.unit.DpSize
import io.github.arcadownloader.core.BookPages
import io.github.arcadownloader.data.Bookmark

private val PAPER = Color(0xFFF7F3EA)
private val INK = Color(0xFF5A5248)
private val DESK = Color(0xFF26231F)

/** 쪽 한 장의 가로 : 세로 */
internal const val PAGE_ASPECT = 0.70f

/**
 * 책 읽기 화면 (서재 모드에서 [읽기]): 진짜 책처럼 펼친 두 쪽이 한 번에 보임. 사진 한 장 = 한 쪽.
 * 첫 펼침은 왼쪽 = 속표지(제목), 오른쪽 = 1쪽. 그 뒤로 (2,3), (4,5) ...
 * 밀거나 오른쪽/왼쪽 끝을 누르면 종이가 가운데 책등을 축으로 넘어감. 가운데를 누르면 위 막대 숨김/보임.
 * [전체화면]: 상태바·내비게이션 바를 숨기고 가로로 돌려 크게 봄.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookReader(
    archiveVm: ArchiveViewModel,
    viewer: ViewerViewModel,
    archiveId: Long,
    onClose: () -> Unit,
) {
    val post by archiveVm.observe(archiveId).collectAsState(initial = null)
    val images by archiveVm.observeImages(archiveId).collectAsState(initial = emptyList())
    val loads by viewer.loads.collectAsStateWithLifecycle()
    /** 펼침 번호: 왼쪽 쪽 = 2s-1, 오른쪽 쪽 = 2s (0부터 센 사진 순서, -1 = 속표지) */
    var spread by rememberSaveable { mutableIntStateOf(0) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var bars by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    /** -1(앞 펼침으로) ~ 0 ~ 1(다음 펼침으로): 넘기는 중인 정도 */
    val turn = remember { Animatable(0f) }
    var busy by remember { mutableStateOf(false) }
    val count = images.size
    // 펼침 0 = 덮인 책(표지만), 펼침 s(1~) = 왼쪽 2s-3, 오른쪽 2s-2 (-1 = 속표지)
    val lastSpread = (count + 2) / 2
    /** 돋보기: 꾹 누른 곳 (책 좌표), 떼면 null */
    var loupe by remember { mutableStateOf<Offset?>(null) }
    val loupeDp by archiveVm.loupeDp.collectAsStateWithLifecycle()
    val bookmarks by archiveVm.bookmarks(archiveId).collectAsState(initial = emptyList())
    var menu by remember { mutableStateOf(false) }
    var addingMark by remember { mutableStateOf(false) }
    var editingMark by remember { mutableStateOf<Bookmark?>(null) }
    var sizing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    // 안경 모드 = 만화 역식 (Gemini). 쪽마다 결과, 키 넣기 창
    val app = io.github.arcadownloader.ArcaApp.from(androidx.compose.ui.platform.LocalContext.current)
    val geminiReady by app.settings.geminiReady.collectAsState(initial = false)
    var glasses by rememberSaveable { mutableStateOf(false) }
    var askingKey by remember { mutableStateOf(false) }
    val trs = remember { androidx.compose.runtime.mutableStateMapOf<Long, TrState>() }
    var trRetry by remember { mutableIntStateOf(0) }

    BackHandler { if (fullscreen) fullscreen = false else onClose() }
    FullscreenEffect(fullscreen)

    LaunchedEffect(spread, images) {
        if (images.isEmpty()) return@LaunchedEffect
        spread = spread.coerceIn(0, lastSpread)
        val from = images[(2 * spread - 4).coerceIn(0, count - 1)].idx
        val to = images[(2 * spread + 1).coerceIn(0, count - 1)].idx
        viewer.setVisible(minOf(from, to)..maxOf(from, to))
    }

    fun flip(dir: Int, from: Float = 0f) {
        if (busy) return
        val target = spread + dir
        if (target !in 0..lastSpread) {
            scope.launch { turn.animateTo(0f, tween(200)) }
            return
        }
        busy = true
        scope.launch {
            if (turn.value != from) turn.snapTo(from)
            val remain = 1f - abs(turn.value)
            turn.animateTo(dir.toFloat(), tween((560 * remain).toInt().coerceAtLeast(120), easing = FastOutSlowInEasing))
            spread = target
            turn.snapTo(0f)
            busy = false
        }
    }

    val visiblePages = listOf(leftOf(spread), rightOf(spread)).filter { it in 0 until count }

    // 안경 모드: 보이는 쪽(원본을 다 받은 것)을 차례로 역식. 한 번 한 건 저장돼서 다시 안 보냄
    val visibleFiles = visiblePages.map { i -> images[i].let { it.id to loads[it.idx]?.file } }
    LaunchedEffect(glasses, visibleFiles, trRetry) {
        if (!glasses) return@LaunchedEffect
        for (i in visiblePages) {
            val img = images.getOrNull(i) ?: continue
            if (FileNames.isVideo(img.fileName) || trs[img.id] is TrState.Done) continue
            val file = loads[img.idx]?.file ?: continue
            val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PageTranslator.cached(app, archiveId, img.id) }
            if (saved != null) { trs[img.id] = TrState.Done(saved); continue }
            if (trs[img.id] is TrState.Failed) continue
            trs[img.id] = TrState.Loading
            trs[img.id] = try {
                TrState.Done(PageTranslator.translate(app, archiveId, img.id, file))
            } catch (e: kotlinx.coroutines.CancellationException) {
                trs.remove(img.id); throw e
            } catch (e: Exception) {
                TrState.Failed(e.message ?: "역식 실패")
            }
        }
    }
    fun jumpTo(page: Int) {
        val i = images.indexOfFirst { it.idx == page }
        if (i < 0 || busy) return
        spread = BookPages.spreadOf(i).coerceIn(0, lastSpread)
    }

    fun page(i: Int): PageContent = when {
        i == COVER -> PageContent.Cover(post?.title.orEmpty(), images.firstOrNull()?.thumbFile())
        i == NONE -> PageContent.None
        i == -1 -> PageContent.Title(post?.title.orEmpty())
        i < 0 || i >= count -> PageContent.Blank
        else -> {
            val img = images[i]
            val load = loads[img.idx]
            PageContent.Photo(i, load?.file ?: img.thumbFile(), load, FileNames.isVideo(img.fileName), img.thumbFile(), tr = if (glasses) trs[img.id] else null)
        }
    }

    Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF3A352F), DESK)))) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .then(if (fullscreen) Modifier else Modifier.safeDrawingPadding())
                .padding(
                    start = if (fullscreen) 8.dp else 10.dp,
                    // 책갈피가 옆에 꽂혀 보이도록 자리
                    end = if (fullscreen) 8.dp else if (bookmarks.isNotEmpty()) 78.dp else 10.dp,
                    top = if (fullscreen) 6.dp else 56.dp, bottom = if (fullscreen) 6.dp else 56.dp,
                ),
            contentAlignment = Alignment.Center,
        ) {
            val bookW = minOf(maxWidth, maxHeight * PAGE_ASPECT * 2)
            var dragAcc by remember { mutableFloatStateOf(0f) }
            // 확대: 두 손가락으로 벌리기 / 두 번 누르기. 확대 중엔 한 손가락으로 움직이고 쪽은 안 넘어감
            var zoom by remember { mutableFloatStateOf(1f) }
            var pan by remember { mutableStateOf(Offset.Zero) }
            LaunchedEffect(spread) { zoom = 1f; pan = Offset.Zero }
            Box(
                Modifier
                    .width(bookW)
                    .aspectRatio(PAGE_ASPECT * 2)
                    // 돋보기: 꾹 누르고 있으면 그 자리 확대 (움직이면 따라감, 떼면 사라짐). 다른 동작보다 먼저 받음
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val moved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val e = awaitPointerEvent(PointerEventPass.Initial)
                                    val c = e.changes.firstOrNull { it.id == down.id }
                                    if (e.changes.count { it.pressed } != 1 || c == null || !c.pressed) return@withTimeoutOrNull true
                                    if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull true
                                }
                                @Suppress("UNREACHABLE_CODE") true
                            }
                            if (moved != null) return@awaitEachGesture
                            loupe = down.position
                            do {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                loupe = c.position
                                e.changes.forEach { it.consume() }
                            } while (c.pressed)
                            loupe = null
                        }
                    }
                    .magnifier(
                        sourceCenter = { loupe ?: Offset.Unspecified },
                        magnifierCenter = { loupe?.let { it - Offset(0f, (loupeDp * 0.62f).dp.toPx()) } ?: Offset.Unspecified },
                        zoom = 2f,
                        size = DpSize(loupeDp.dp, loupeDp.dp),
                        cornerRadius = (loupeDp / 2).dp,
                    )
                    .pointerInput(count) {
                        detectTapGestures(
                            onDoubleTap = { o ->
                                if (zoom > 1f) {
                                    zoom = 1f
                                    pan = Offset.Zero
                                } else {
                                    // 누른 곳을 중심으로 2.5배
                                    val z = 2.5f
                                    val c = Offset(size.width / 2f, size.height / 2f)
                                    zoom = z
                                    pan = clampPan((c - o) * (z - 1f), z, size.width.toFloat(), size.height.toFloat())
                                }
                            },
                        ) { o ->
                            when {
                                zoom > 1f -> bars = !bars
                                spread == 0 -> flip(1) // 덮인 책: 어디를 눌러도 표지를 넘김
                                o.x > size.width * 0.7f -> flip(1)
                                o.x < size.width * 0.3f -> flip(-1)
                                else -> bars = !bars
                            }
                        }
                    }
                    .pointerInput(count) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragAcc = 0f },
                            onDragEnd = {
                                val t = turn.value
                                when {
                                    t > 0.25f -> flip(1, t)
                                    t < -0.25f -> flip(-1, t)
                                    else -> scope.launch { turn.animateTo(0f, tween(200)) }
                                }
                            },
                            onDragCancel = { scope.launch { turn.animateTo(0f, tween(200)) } },
                        ) { change, dx ->
                            if (busy || zoom > 1f) return@detectHorizontalDragGestures
                            change.consume()
                            dragAcc += dx
                            // 한 쪽 너비만큼 밀면 다 넘어감
                            var t = (-dragAcc / (size.width / 2f)).coerceIn(-1f, 1f)
                            if (t > 0 && spread >= lastSpread) t = 0f
                            if (t < 0 && spread <= 0) t = 0f
                            scope.launch { turn.snapTo(t) }
                        }
                    }
                    .pointerInput(count) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            // 확대한 채로 가장자리 너머로 더 밀면 쪽 넘기기
                            var over = 0f
                            var pinched = false
                            do {
                                val event = awaitPointerEvent()
                                val multi = event.changes.count { it.pressed } > 1
                                if (loupe == null && (multi || zoom > 1f)) {
                                    if (multi) pinched = true
                                    val w = size.width.toFloat()
                                    val z = (zoom * event.calculateZoom()).coerceIn(1f, 4f)
                                    val want = pan + event.calculatePan()
                                    val clamped = if (z <= 1f) Offset.Zero else clampPan(want, z, w, size.height.toFloat())
                                    zoom = z
                                    pan = clamped
                                    if (!multi && !pinched && z > 1f) {
                                        val o = want.x - clamped.x
                                        over = if (o != 0f && (over == 0f || (o > 0) == (over > 0))) over + o else 0f
                                        if (abs(over) > w * 0.18f) {
                                            val dir = if (over < 0) 1 else -1
                                            if (spread + dir in 0..lastSpread) {
                                                zoom = 1f
                                                pan = Offset.Zero
                                                flip(dir)
                                            }
                                            over = 0f
                                        }
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                            // 거의 원래 크기면 딱 맞춰서, 바로 밀어 넘길 수 있게
                            if (zoom < 1.15f) {
                                zoom = 1f
                                pan = Offset.Zero
                            }
                        }
                    }
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        // 덮인 책은 오른쪽 반만 있으니 가운데로 (펼치면서 제자리로)
                        val tt = turn.value
                        val closed = when {
                            spread == 0 -> 1f - tt.coerceAtLeast(0f)
                            spread == 1 && tt < 0f -> -tt
                            else -> 0f
                        }
                        translationX = pan.x - size.width / 4f * closed
                        translationY = pan.y
                    },
            ) {
                val t = turn.value
                val left = leftOf(spread)
                val right = rightOf(spread)
                // 넘기는 동안 밑에 깔린 쪽: 앞으로 넘기면 오른쪽에 다음 펼침의 오른쪽, 뒤로 넘기면 왼쪽에 앞 펼침의 왼쪽
                val l = if (t < 0f) leftOf(spread - 1) else left
                val r = if (t > 0f) rightOf(spread + 1) else right
                Row(Modifier.fillMaxSize()) {
                    for ((idx, isLeft) in listOf(l to true, r to false)) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            if (idx != NONE) {
                                // 책 두께: 아래로 겹친 종이 단면 (표지만 남은 덮인 책은 표지 두께)
                                Box(Modifier.fillMaxSize().graphicsLayer { translationY = 6f; scaleX = 1.01f }.background(Color(0xFFD9D1C1)))
                                Box(Modifier.fillMaxSize().graphicsLayer { translationY = 3f; scaleX = 1.005f }.background(Color(0xFFE8E1D3)))
                                val shade = if ((isLeft && t < 0f) || (!isLeft && t > 0f)) 0.35f * (1f - abs(t)) else 0f
                                PaperPage(page(idx), isLeft = isLeft, shade = shade, modifier = Modifier.fillMaxSize().shadow(10.dp))
                            }
                        }
                    }
                }
                // 가운데 책등의 접힘 (양쪽이 다 있을 때)
                if (l != NONE && r != NONE) Box(
                    Modifier.align(Alignment.Center).fillMaxHeight().width(28.dp).background(
                        Brush.horizontalGradient(
                            0f to Color.Transparent, 0.42f to Color.Black.copy(alpha = 0.16f), 0.5f to Color.Black.copy(alpha = 0.3f),
                            0.58f to Color.Black.copy(alpha = 0.16f), 1f to Color.Transparent,
                        ),
                    ),
                )
                // 책갈피 꽂힌 쪽: 위에 리본
                if (t == 0f) Row(Modifier.fillMaxSize()) {
                    for ((idx, isLeft) in listOf(l to true, r to false)) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            val mark = images.getOrNull(idx)?.let { img -> bookmarks.firstOrNull { it.page == img.idx } }
                            if (idx in 0 until count && mark != null) Box(
                                Modifier.align(if (isLeft) Alignment.TopStart else Alignment.TopEnd)
                                    .padding(horizontal = 16.dp).offset(y = (-4).dp).size(12.dp, 30.dp)
                                    .background(Color(0xFFB8322E), RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)),
                            )
                        }
                    }
                }
                // 넘어가는 종이
                if (t > 0f) {
                    TurningSheet(front = page(right), back = page(leftOf(spread + 1)), fromRight = true, progress = t, modifier = Modifier.align(Alignment.CenterEnd))
                } else if (t < 0f) {
                    TurningSheet(front = page(left), back = page(rightOf(spread - 1)), fromRight = false, progress = -t, modifier = Modifier.align(Alignment.CenterStart))
                }
            }
        }

        AnimatedVisibility(bars, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = if (fullscreen) 0.45f else 0f))
                    .then(if (fullscreen) Modifier else Modifier.safeDrawingPadding())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "닫기", tint = Color.White) }
                Text(
                    post?.title.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                    modifier = Modifier.weight(1f),
                )
                if (count > 0) {
                    // 사람이 세는 쪽수 (1부터). 덮인 책이면 "표지"
                    val shown = if (spread == 0) "표지"
                    else listOf(leftOf(spread), rightOf(spread)).filter { it in 0 until count }.map { it + 1 }.joinToString("–").ifEmpty { "속표지" }
                    Text("$shown / $count", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "더 보기", tint = Color.White) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("책갈피 꽂기") }, enabled = visiblePages.isNotEmpty(),
                            onClick = { menu = false; addingMark = true },
                        )
                        DropdownMenuItem(
                            text = { Text("쪽 고르기·빼기") }, enabled = count > 1,
                            onClick = { menu = false; removing = true },
                        )
                        DropdownMenuItem(text = { Text("돋보기 크기") }, onClick = { menu = false; sizing = true })
                        DropdownMenuItem(
                            text = { Text(if (glasses) "안경 모드(역식) 끄기" else "안경 모드(역식) 켜기") },
                            onClick = {
                                menu = false
                                if (glasses) glasses = false
                                else if (!geminiReady) askingKey = true
                                else { glasses = true; trs.keys.filter { trs[it] is TrState.Failed }.forEach { trs.remove(it) } }
                            },
                        )
                        if (glasses) DropdownMenuItem(
                            text = { Text("보이는 쪽 다시 역식") },
                            onClick = {
                                menu = false
                                for (i in visiblePages) images.getOrNull(i)?.let { img ->
                                    trs.remove(img.id)
                                    java.io.File(app.filesDir, "translations/a$archiveId/${img.id}.json").delete()
                                }
                                trRetry++
                            },
                        )
                    }
                }
                TextButton(onClick = { fullscreen = !fullscreen; if (fullscreen) bars = false }) {
                    Text(if (fullscreen) "전체화면 끝" else "전체화면", color = Color.White)
                }
            }
        }

        // 책갈피: 전체화면이 아니면 책 옆에 꽂혀 있음. 누르면 그 쪽으로, 꾹 누르면 이름 바꾸기/빼기
        if (!fullscreen && bookmarks.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(vertical = 64.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.End,
            ) {
                for (m in bookmarks) {
                    val here = images.indexOfFirst { it.idx == m.page }.let { it in visiblePages }
                    BookmarkTab(m, here, onClick = { jumpTo(m.page) }, onLongClick = { editingMark = m })
                }
            }
        }
    }

    if (addingMark) {
        var choice by remember { mutableIntStateOf(visiblePages.first()) }
        var name by remember { mutableStateOf("${visiblePages.first() + 1}쪽") }
        AlertDialog(
            onDismissRequest = { addingMark = false },
            title = { Text("책갈피 꽂기") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (visiblePages.size > 1) for ((k, i) in visiblePages.withIndex()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = choice == i, onClick = {
                                if (name == "${choice + 1}쪽") name = "${i + 1}쪽"
                                choice = i
                            })
                            Text("${if (k == 0) "왼쪽" else "오른쪽"} ${i + 1}쪽")
                        }
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it.take(20) }, label = { Text("이름") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    images.getOrNull(choice)?.let { archiveVm.addBookmark(archiveId, it.idx, name) }
                    addingMark = false
                }) { Text("꽂기") }
            },
            dismissButton = { TextButton(onClick = { addingMark = false }) { Text("취소") } },
        )
    }
    editingMark?.let { m ->
        var name by remember(m.id) { mutableStateOf(m.name) }
        AlertDialog(
            onDismissRequest = { editingMark = null },
            title = { Text("책갈피") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${images.indexOfFirst { it.idx == m.page } + 1}쪽", fontSize = 13.sp)
                    OutlinedTextField(value = name, onValueChange = { name = it.take(20) }, label = { Text("이름") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { archiveVm.renameBookmark(m.id, name); editingMark = null }) { Text("저장") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { archiveVm.deleteBookmark(m.id); editingMark = null }) { Text("빼기", color = Color(0xFFC62828)) }
                    TextButton(onClick = { editingMark = null }) { Text("취소") }
                }
            },
        )
    }
    if (removing) {
        PagePicker(
            items = images, unit = "쪽", startAt = visiblePages.firstOrNull() ?: 0,
            onOpen = { i -> removing = false; if (!busy) spread = BookPages.spreadOf(i).coerceIn(0, lastSpread) },
            onRemove = { archiveVm.removePages(archiveId, it) },
            onClose = { removing = false },
        )
    }
    if (askingKey) {
        io.github.arcadownloader.ui.TextInputDialog(
            title = "역식용 Gemini API 키",
            initial = "",
            label = "API 키",
            hint = "무료예요: 크롬에서 aistudio.google.com 에 구글 로그인 → [Get API key] → [Create API key] → 복사해서 붙여넣기. " +
                "키는 이 폰에만 저장되고, 역식할 쪽 그림만 Google 로 보내져요. 무료 사용량은 1분에 몇 쪽 정도예요. 설정에서 바꾸거나 지울 수 있어요.",
            confirm = "저장하고 켜기",
            onDismiss = { askingKey = false },
            onConfirm = { v ->
                askingKey = false
                if (v.isNotBlank()) scope.launch { app.settings.setGemini(v, null); glasses = true }
            },
        )
    }
    if (sizing) {
        var v by remember { mutableFloatStateOf(loupeDp.toFloat()) }
        AlertDialog(
            onDismissRequest = { sizing = false },
            title = { Text("돋보기 크기") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("책을 꾹 누르고 있으면 그 자리가 커져 보여요", fontSize = 13.sp)
                    Slider(
                        value = v, onValueChange = { v = it },
                        valueRange = io.github.arcadownloader.data.Settings.MIN_LOUPE_DP.toFloat()..io.github.arcadownloader.data.Settings.MAX_LOUPE_DP.toFloat(),
                    )
                    // 미리 보기 원
                    Box(Modifier.size((v * 0.5f).dp).background(Color(0x332196F3), androidx.compose.foundation.shape.CircleShape))
                    Text("${v.toInt()}dp", fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { archiveVm.setLoupeDp(v.toInt()); sizing = false }) { Text("확인") } },
            dismissButton = { TextButton(onClick = { sizing = false }) { Text("취소") } },
        )
    }
}

/** 책 옆에 꽂힌 책갈피 (지금 보는 쪽이면 더 튀어나옴) */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkTab(mark: Bookmark, here: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Text(
        mark.name, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = if (here) 88.dp else 76.dp)
            .background(if (here) Color(0xFFD84340) else Color(0xFFB8322E), RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 8.dp, end = if (here) 14.dp else 6.dp, top = 6.dp, bottom = 6.dp),
    )
}

/** 종이 안 그림 자리 여백 (PaperPage 와 같음) */
private fun pagePadding(isLeft: Boolean) = androidx.compose.foundation.layout.PaddingValues(
    start = if (isLeft) 8.dp else 12.dp, end = if (isLeft) 12.dp else 8.dp, top = 8.dp, bottom = 18.dp,
)


/** 쪽 번호 대신 쓰는 값: 표지, 종이 없음(덮인 책의 왼쪽) */
private const val COVER = -2
private const val NONE = -3

/** 펼침 s 의 왼쪽 쪽 (사진 순서 0부터, -1 = 속표지) */
private fun leftOf(s: Int) = if (s <= 0) NONE else 2 * s - 3

/** 펼침 s 의 오른쪽 쪽 */
private fun rightOf(s: Int) = if (s <= 0) COVER else 2 * s - 2

/** 확대했을 때 책이 화면 밖으로 다 빠지지 않게 움직일 수 있는 범위 */
private fun clampPan(p: Offset, zoom: Float, w: Float, h: Float): Offset {
    val maxX = w * (zoom - 1f) / 2f
    val maxY = h * (zoom - 1f) / 2f
    return Offset(p.x.coerceIn(-maxX, maxX), p.y.coerceIn(-maxY, maxY))
}

/** 전체화면: 상태바·내비게이션 바 숨기고 가로로. 끄거나 화면을 나가면 원래대로 */
@Composable
private fun FullscreenEffect(on: Boolean) {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(on) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (on) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            // 가로로 돌면서 화면을 다시 만드는 중이면 그대로 둠 (새 화면에서 다시 켬)
            if (on && !activity.isChangingConfigurations) {
                controller.show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private sealed interface PageContent {
    data object Blank : PageContent
    /** 종이 없음 (덮인 책의 왼쪽) */
    data object None : PageContent
    /** 표지: 첫 장 썸네일을 꽉 채우고 제목 */
    data class Cover(val title: String, val thumb: File?) : PageContent
    data class Title(val title: String) : PageContent
    data class Photo(val index: Int, val file: File?, val load: ImageLoad?, val video: Boolean, val thumb: File? = null, val tr: TrState? = null) : PageContent
}

/** 안경 모드(역식) 한 쪽의 상태 */
private sealed interface TrState {
    data object Loading : TrState
    data class Done(val t: PageTranslation) : TrState
    data class Failed(val message: String) : TrState
}

/** 그림 위에 번역한 말풍선을 덮어 씀 (ContentScale.Fit 로 그려진 그림 자리에 맞춰서) */
@Composable
private fun TranslationOverlay(tr: TrState) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        when (tr) {
            TrState.Loading -> Text(
                "역식 중…", color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(4.dp).background(Color(0xCC2D5BD7), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
            is TrState.Failed -> Text(
                tr.message, color = Color.White, fontSize = 11.sp, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter).padding(4.dp).background(Color(0xCCC62828), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
            is TrState.Done -> {
                val t = tr.t
                val density = androidx.compose.ui.platform.LocalDensity.current
                val bw = constraints.maxWidth.toFloat()
                val bh = constraints.maxHeight.toFloat()
                if (t.width <= 0 || t.height <= 0 || bw <= 0f || bh <= 0f) return@BoxWithConstraints
                val imgAspect = t.width.toFloat() / t.height
                val dw = if (imgAspect > bw / bh) bw else bh * imgAspect
                val dh = dw / imgAspect
                val ox = (bw - dw) / 2f
                val oy = (bh - dh) / 2f
                for (b in t.bubbles) {
                    val x = ox + b.left * dw
                    val y = oy + b.top * dh
                    val w = (b.right - b.left) * dw
                    val h = (b.bottom - b.top) * dh
                    val px = io.github.arcadownloader.core.MangaTranslate.fitTextPx(w - 6f, h - 4f, b.translated.length, with(density) { 6.sp.toPx() }, with(density) { 18.sp.toPx() })
                    Box(
                        Modifier
                            .offset { androidx.compose.ui.unit.IntOffset(x.toInt(), y.toInt()) }
                            .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                            .background(Color.White.copy(alpha = 0.96f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            b.translated, color = Color.Black, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium,
                            fontSize = with(density) { px.toSp() }, lineHeight = with(density) { (px * 1.2f).toSp() },
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
                if (t.bubbles.isEmpty()) Text(
                    "글자 없음", color = Color.White, fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(4.dp).background(Color(0x992D5BD7), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
    }
}

/**
 * 넘어가는 종이 한 장: 책등(가운데)을 축으로 180° 돌아감.
 * 반을 넘기 전엔 앞면, 넘으면 뒷면(다음 쪽) — 뒷면은 거울상이 되지 않게 다시 뒤집어 그림.
 */
@Composable
private fun TurningSheet(front: PageContent, back: PageContent, fromRight: Boolean, progress: Float, modifier: Modifier) {
    val showBack = progress > 0.5f
    val lift = sin(progress * Math.PI.toFloat())
    Box(
        modifier
            .fillMaxHeight()
            .aspectRatio(PAGE_ASPECT)
            .graphicsLayer {
                transformOrigin = TransformOrigin(if (fromRight) 0f else 1f, 0.5f)
                rotationY = (if (fromRight) -180f else 180f) * progress
                cameraDistance = 14f * density
                shadowElevation = 20f * lift
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { if (showBack) scaleX = -1f }) {
            // 뒷면은 반대쪽 쪽이 됨 (오른쪽에서 넘기면 다음 펼침의 왼쪽)
            val asLeft = if (showBack) fromRight else !fromRight
            PaperPage(if (showBack) back else front, isLeft = asLeft, shade = 0f, modifier = Modifier.fillMaxSize())
            // 들리는 바깥 끝 쪽에 생기는 그늘
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        if (asLeft) listOf(Color.Black.copy(alpha = 0.22f * lift), Color.Transparent, Color.Transparent)
                        else listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.22f * lift)),
                    ),
                ),
            )
        }
    }
}

/** 종이 한 쪽: 크림색, 그림은 여백 두고 맞춤, 책등 쪽 그늘, 바깥 아래 모서리에 쪽 번호 */
@Composable
private fun PaperPage(content: PageContent, isLeft: Boolean, shade: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().background(PAPER)) {
        val inner = Modifier.fillMaxSize().padding(pagePadding(isLeft))
        when (content) {
            PageContent.Blank, PageContent.None -> {}
            is PageContent.Cover -> Box(Modifier.fillMaxSize().background(Color(0xFF3B4A5A))) {
                if (content.thumb != null) {
                    AsyncImage(model = content.thumb, contentDescription = content.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Text(
                        content.title, color = Color(0xFFEDE6D8), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        fontSize = 16.sp, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(16.dp),
                    )
                }
                // 표지 책등 쪽 접힌 자국과 광택
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            if (isLeft) listOf(Color.Black.copy(alpha = 0.1f), Color.Transparent, Color.White.copy(alpha = 0.18f), Color.Black.copy(alpha = 0.35f))
                            else listOf(Color.Black.copy(alpha = 0.35f), Color.White.copy(alpha = 0.18f), Color.Transparent, Color.Black.copy(alpha = 0.1f)),
                        ),
                    ),
                )
            }
            is PageContent.Title -> Box(inner, contentAlignment = Alignment.Center) {
                Text(
                    content.title, color = Color(0xFF3A342C), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    fontSize = 15.sp, maxLines = 5, overflow = TextOverflow.Ellipsis,
                )
            }
            is PageContent.Photo -> {
                Box(inner, contentAlignment = Alignment.Center) {
                    val error = content.load?.error
                    when {
                        content.video -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            // 영상 쪽: 썸네일 장면 + 안내
                            content.thumb?.let {
                                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            }
                            Text(
                                "▶ 영상은 글 정보 화면에서 재생해요", color = Color.White, textAlign = TextAlign.Center, fontSize = 11.sp,
                                modifier = Modifier.background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        content.file != null -> Box(Modifier.fillMaxSize()) {
                            AsyncImage(model = content.file, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            content.tr?.let { TranslationOverlay(it) }
                        }
                        error != null -> Text(error, color = INK, textAlign = TextAlign.Center, fontSize = 12.sp)
                        else -> {
                            val pr = content.load?.progress
                            if (content.load?.loading == true && pr != null) {
                                CircularProgressIndicator(progress = { pr }, color = INK, modifier = Modifier.size(28.dp))
                            } else {
                                CircularProgressIndicator(color = INK.copy(alpha = 0.5f), modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                }
                Text(
                    "${content.index + 1}", color = INK.copy(alpha = 0.7f), fontSize = 10.sp,
                    modifier = Modifier.align(if (isLeft) Alignment.BottomStart else Alignment.BottomEnd).padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
        // 책등 쪽 그늘
        Box(
            Modifier.align(if (isLeft) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().width(18.dp).background(
                Brush.horizontalGradient(
                    if (isLeft) listOf(Color.Transparent, Color.Black.copy(alpha = 0.2f)) else listOf(Color.Black.copy(alpha = 0.2f), Color.Transparent),
                ),
            ),
        )
        if (shade > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = shade)))
    }
}
