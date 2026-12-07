package io.github.arcadownloader.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.ui.ArchiveViewModel
import io.github.arcadownloader.ui.thumbFile
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

private val PAPER = Color(0xFFF7F3EA)
private val PAPER_BACK = Color(0xFFEFE9DC)
private val INK = Color(0xFF5A5248)
private val DESK = Color(0xFF26231F)

/**
 * 책 읽기 화면 (서재 모드에서 [읽기]): 사진 한 장이 한 쪽.
 * 밀거나 오른쪽/왼쪽 끝을 누르면 종이가 책등(왼쪽)을 축으로 넘어감. 가운데를 누르면 위 막대를 숨기거나 보임.
 */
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
    var page by rememberSaveable { mutableIntStateOf(0) }
    var bars by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    /** -1(이전 쪽으로) ~ 0 ~ 1(다음 쪽으로): 넘기는 중인 정도 */
    val turn = remember { Animatable(0f) }
    var busy by remember { mutableStateOf(false) }
    val count = images.size

    BackHandler(onBack = onClose)
    LaunchedEffect(page, images) {
        if (images.isEmpty()) return@LaunchedEffect
        page = page.coerceIn(0, count - 1)
        val from = images[(page - 1).coerceAtLeast(0)].idx
        val to = images[(page + 2).coerceAtMost(count - 1)].idx
        viewer.setVisible(from..to)
    }

    fun flip(dir: Int, from: Float = 0f) {
        if (busy) return
        val target = page + dir
        if (target !in 0 until count) {
            scope.launch { turn.animateTo(0f, tween(200)) }
            return
        }
        busy = true
        scope.launch {
            if (turn.value != from) turn.snapTo(from)
            val remain = 1f - abs(turn.value)
            turn.animateTo(dir.toFloat(), tween((520 * remain).toInt().coerceAtLeast(120), easing = FastOutSlowInEasing))
            page = target
            turn.snapTo(0f)
            busy = false
        }
    }

    fun source(i: Int): PageSource {
        val img = images.getOrNull(i) ?: return PageSource(null, null, false)
        val load = loads[img.idx]
        val file = load?.file ?: img.thumbFile()
        return PageSource(file, load, FileNames.isVideo(img.fileName))
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF3A352F), DESK))),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 14.dp, vertical = 56.dp),
            contentAlignment = Alignment.Center,
        ) {
            val bookW = minOf(maxWidth, maxHeight * 0.70f)
            var dragAcc by remember { mutableFloatStateOf(0f) }
            Box(
                Modifier
                    .width(bookW)
                    .aspectRatio(0.70f)
                    .pointerInput(count) {
                        detectTapGestures { o ->
                            when {
                                o.x > size.width * 0.66f -> flip(1)
                                o.x < size.width * 0.34f -> flip(-1)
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
                            if (busy) return@detectHorizontalDragGestures
                            change.consume()
                            dragAcc += dx
                            var t = (-dragAcc / size.width).coerceIn(-1f, 1f)
                            if (t > 0 && page >= count - 1) t = 0f
                            if (t < 0 && page <= 0) t = 0f
                            scope.launch { turn.snapTo(t) }
                        }
                    },
            ) {
                // 책 두께: 오른쪽·아래로 겹친 종이 단면
                Box(
                    Modifier.fillMaxSize().graphicsLayer { translationX = 5f; translationY = 5f }
                        .background(Color(0xFFD9D1C1)),
                )
                Box(
                    Modifier.fillMaxSize().graphicsLayer { translationX = 2.5f; translationY = 2.5f }
                        .background(Color(0xFFE8E1D3)),
                )
                val t = turn.value
                // 아래에 깔린 쪽: 다음으로 넘길 땐 다음 쪽, 이전으로 넘길 땐 지금 쪽
                val under = if (t >= 0f) page + (if (t > 0f) 1 else 0) else page
                PaperPage(source(under), under, count, shade = if (t != 0f) 0.35f * (1f - abs(t)) else 0f, modifier = Modifier.shadow(10.dp))
                // 넘어가는 종이
                if (t > 0f) {
                    TurningPage(source(page), page, count, progress = t)
                } else if (t < 0f) {
                    TurningPage(source(page - 1), page - 1, count, progress = 1f + t)
                }
            }
        }

        AnimatedVisibility(bars, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "닫기", tint = Color.White) }
                Text(
                    post?.title.orEmpty(), color = Color.White, maxLines = 1, fontSize = 15.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(if (count > 0) "${page + 1} / $count" else "", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                TextButton(onClick = { flip(-1) }, enabled = page > 0) { Text("이전", color = Color.White) }
                TextButton(onClick = { flip(1) }, enabled = page < count - 1) { Text("다음", color = Color.White) }
            }
        }
    }
}

private class PageSource(val file: File?, val load: ImageLoad?, val video: Boolean)

/** 넘어가는 종이: 왼쪽(책등)을 축으로 0→180° 돌아감. 반을 넘으면 종이 뒷면 */
@Composable
private fun TurningPage(src: PageSource, index: Int, count: Int, progress: Float) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0.5f)
                rotationY = -180f * progress
                cameraDistance = 12f * density
                shadowElevation = 18f * sin(progress * Math.PI.toFloat())
            },
    ) {
        if (progress < 0.5f) {
            PaperPage(src, index, count, shade = 0f)
            // 들리는 쪽 끝에 생기는 빛
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        0f to Color.Transparent, 0.7f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.25f * sin(progress * Math.PI.toFloat())),
                    ),
                ),
            )
        } else {
            // 뒷면: 비치는 종이
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(listOf(PAPER_BACK, PAPER, Color(0xFFE4DDCE))),
                ),
            )
        }
    }
}

/** 종이 한 쪽: 크림색 종이, 그림은 여백을 두고 맞춤, 책등 쪽 그늘, 쪽 번호 */
@Composable
private fun PaperPage(src: PageSource, index: Int, count: Int, shade: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(PAPER)) {
        if (index in 0 until count) {
            Box(Modifier.fillMaxSize().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 22.dp), contentAlignment = Alignment.Center) {
                when {
                    src.video -> Text(
                        "영상은 글 정보 화면에서 재생해요", color = INK, textAlign = TextAlign.Center, fontSize = 13.sp,
                    )
                    src.file != null -> AsyncImage(
                        model = src.file, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                    )
                    src.load?.error != null -> Text(src.load?.error.orEmpty(), color = INK, textAlign = TextAlign.Center, fontSize = 13.sp)
                    else -> {
                        val pr = src.load?.progress
                        if (src.load?.loading == true && pr != null) {
                            CircularProgressIndicator(progress = { pr }, color = INK, modifier = Modifier.size(32.dp))
                        } else {
                            CircularProgressIndicator(color = INK.copy(alpha = 0.5f), modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
            Text(
                "${index + 1}", color = INK.copy(alpha = 0.7f), fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp),
            )
        }
        // 책등 쪽 그늘
        Box(
            Modifier.align(Alignment.CenterStart).fillMaxHeight().width(22.dp)
                .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.22f), Color.Transparent))),
        )
        if (shade > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = shade)))
    }
}
