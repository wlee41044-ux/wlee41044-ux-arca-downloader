package io.github.arcadownloader.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.arcadownloader.R
import kotlinx.coroutines.launch

/**
 * 서재 모드 방: 화면 전체가 벽과 마루, 가운데에 진열대.
 * 맨 왼쪽(진열대 1번 왼쪽)은 컴퓨터 책상 — 모니터 전원 버튼을 누르면 화면이 켜지고 안으로 들어가 디지털 모드.
 * 컴퓨터 그림은 진열대와 같은 벽·바닥·조명·카메라로 렌더링해서 옆으로 넘겨도 이어져 보임.
 */
object Desk {
    /** 모니터 화면 (그림 비율): 왼쪽, 위, 오른쪽, 아래 */
    val SCREEN = floatArrayOf(0.3161f, 0.1669f, 0.6839f, 0.4592f)
    /** 전원 버튼 가운데 */
    const val POWER_X = 0.6652f
    const val POWER_Y = 0.4749f
    /** 그림에서 마루가 시작하는 높이 */
    const val FLOOR_Y = 0.945f

    val WALL_EDGE = Color(0xFFD7D2D2)
    val WALL_MID = Color(0xFFEDE7E4)
    val FLOOR = Color(0xFFB7936D)
    val FLOOR_DARK = Color(0xFF9C7A57)
}

@Composable
fun ShelfRoom(
    rows: List<ArchiveRow>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
    /** 디지털 모드를 끄고 돌아옴: 컴퓨터 화면에서 시작해 물러나며 꺼짐 */
    fromComputer: Boolean,
    onArrived: () -> Unit,
    onPowerOn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val racks = rows.chunked(Bookshelf.PER_RACK).ifEmpty { listOf(emptyList()) }
    val pager = rememberPagerState(initialPage = if (fromComputer) 0 else 1) { racks.size + 1 }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val imgW = minOf(maxWidth, maxHeight * Bookshelf.ASPECT)
        val imgH = imgW / Bookshelf.ASPECT
        // 그림은 가운데보다 조금 아래 (바닥이 너무 넓어 보이지 않게)
        val top = (maxHeight - imgH) * 0.62f
        val floorTop = top + imgH * Desk.FLOOR_Y
        val left = (maxWidth - imgW) / 2
        val density = LocalDensity.current
        val l = with(density) { left.toPx() }
        val r = with(density) { (left + imgW).toPx() }
        // 벽 (그림 윗줄의 밝기 변화에 맞춤) + 마루
        Box(
            Modifier.fillMaxWidth().height(floorTop)
                .background(Brush.horizontalGradient(listOf(Desk.WALL_EDGE, Desk.WALL_MID, Desk.WALL_EDGE), startX = l, endX = r)),
        )
        Box(
            Modifier.fillMaxWidth().offset(y = floorTop).height(maxHeight - floorTop)
                .background(Brush.verticalGradient(listOf(Desk.FLOOR, Desk.FLOOR_DARK))),
        )
        HorizontalPager(
            state = pager,
            modifier = Modifier.offset(x = left, y = top).width(imgW).height(imgH),
            beyondViewportPageCount = 1,
        ) { page ->
            if (page == 0) DeskPage(fromComputer, onArrived, onPowerOn)
            else BookRack(racks[page - 1], selected, pulledId, onTap, onLongPress)
        }
        val colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.38f), contentColor = Color.White)
        val arrowY = top + imgH / 2 - 18.dp
        if (pager.currentPage > 0) {
            FilledIconButton(
                onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                colors = colors, modifier = Modifier.offset(x = 6.dp, y = arrowY).size(36.dp),
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, if (pager.currentPage == 1) "컴퓨터" else "이전 진열대") }
        }
        if (pager.currentPage < racks.size) {
            FilledIconButton(
                onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                colors = colors, modifier = Modifier.offset(x = maxWidth - 42.dp, y = arrowY).size(36.dp),
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "다음 진열대") }
        }
        // 아래 번호 줄: [컴퓨터] 1 2 3 … 누르면 그 진열대로
        PageNumbers(
            current = pager.currentPage,
            count = racks.size,
            onGo = { scope.launch { pager.animateScrollToPage(it) } },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp, start = 16.dp, end = 16.dp),
        )
    }
}

/** 진열대 번호 줄. 0 = 컴퓨터. 많으면 옆으로 밀리고 지금 번호가 보이게 따라감 */
@Composable
private fun PageNumbers(current: Int, count: Int, onGo: (Int) -> Unit, modifier: Modifier = Modifier) {
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(current) {
        val visible = list.layoutInfo.visibleItemsInfo
        if (visible.none { it.index == current } || visible.firstOrNull()?.index == current || visible.lastOrNull()?.index == current) {
            list.animateScrollToItem((current - 3).coerceAtLeast(0))
        }
    }
    androidx.compose.foundation.lazy.LazyRow(
        state = list,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.28f), androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(count + 1) { i ->
            val on = i == current
            Box(
                Modifier
                    .size(width = if (i == 0) 40.dp else 32.dp, height = 30.dp)
                    .background(if (on) Color.White.copy(alpha = 0.92f) else Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(15.dp))
                    .clickable { onGo(i) },
                contentAlignment = Alignment.Center,
            ) {
                if (i == 0) PowerIcon(if (on) Color(0xFF3A342C) else Color.White, size = 16.dp)
                else Text(
                    "$i", fontSize = 14.sp, fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.Bold else null,
                    color = if (on) Color(0xFF3A342C) else Color.White,
                )
            }
        }
    }
}

/** 컴퓨터 책상. 전원 버튼 → 화면이 켜지고(부팅) 화면 안으로 확대되며 디지털 모드 */
@Composable
private fun DeskPage(fromComputer: Boolean, onArrived: () -> Unit, onPowerOn: () -> Unit) {
    val scope = rememberCoroutineScope()
    val glow = remember { Animatable(if (fromComputer) 1f else 0f) }
    val zoom = remember { Animatable(if (fromComputer) 1f else 0f) }
    val boot = remember { Animatable(0f) }
    var busy by remember { mutableStateOf(fromComputer) }
    LaunchedEffect(Unit) {
        if (fromComputer) {
            zoom.animateTo(0f, tween(600, easing = FastOutSlowInEasing))
            glow.animateTo(0f, tween(450))
            busy = false
            onArrived()
        }
    }
    fun powerOn() {
        if (busy) return
        busy = true
        scope.launch {
            glow.animateTo(1f, tween(350))
            boot.animateTo(1f, tween(900))
            zoom.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
            onPowerOn()
        }
    }
    val s = Desk.SCREEN
    // 화면이 그림 너비를 꽉 채울 만큼 확대
    val maxScale = 1f / (s[2] - s[0]) * 1.03f
    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer {
            transformOrigin = TransformOrigin((s[0] + s[2]) / 2f, (s[1] + s[3]) / 2f)
            val sc = 1f + (maxScale - 1f) * zoom.value
            scaleX = sc
            scaleY = sc
        },
    ) {
        val w = maxWidth
        val h = maxHeight
        Image(painterResource(R.drawable.computer_desk), contentDescription = "컴퓨터 책상", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        // 모니터 화면: 켜지면 밝아지고 부팅 글씨 (화면을 눌러도 켜짐)
        Box(
            Modifier
                .offset(w * s[0], h * s[1])
                .size(w * (s[2] - s[0]), h * (s[3] - s[1]))
                .background(Brush.verticalGradient(listOf(Color(0xFFF4F7FB), Color(0xFFDCE6F2))), alpha = glow.value)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { powerOn() },
            contentAlignment = Alignment.Center,
        ) {
            if (boot.value > 0f || fromComputer) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.graphicsLayer { alpha = if (fromComputer) glow.value else (boot.value * 3f).coerceAtMost(1f) },
                ) {
                    Text("아카 다운로더", color = Color(0xFF2B3440), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(progress = { if (fromComputer) 1f else boot.value }, modifier = Modifier.width(w * 0.12f).height(2.dp))
                }
            }
        }
        // 전원 버튼: 은은하게 깜빡이는 고리로 알려 줌, 손가락 크기만큼 눌리게
        PowerButton(
            on = glow.value > 0.5f,
            modifier = Modifier.offset(w * Desk.POWER_X - 22.dp, h * Desk.POWER_Y - 22.dp).size(44.dp),
            onClick = { powerOn() },
        )
    }
}

@Composable
private fun PowerButton(on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val pulse by rememberInfiniteTransition(label = "power").animateFloat(
        0.25f, 0.9f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulse",
    )
    Box(modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(22.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(
                (if (on) Color(0xFF7FC4FF) else Color.White).copy(alpha = if (on) 0.9f else pulse),
                radius = size.minDimension * 0.42f, center = c, style = Stroke(width = size.minDimension * 0.07f),
            )
        }
    }
}

/** 전원 모양 아이콘 (디지털 모드의 끄기 버튼) */
@Composable
fun PowerIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    Canvas(modifier.size(size)) {
        val st = Stroke(width = this.size.minDimension * 0.11f, cap = StrokeCap.Round)
        val inset = this.size.minDimension * 0.14f
        drawArc(
            color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(inset, inset + this.size.minDimension * 0.04f),
            size = Size(this.size.width - inset * 2, this.size.height - inset * 2), style = st,
        )
        drawLine(
            color, Offset(this.size.width / 2, this.size.height * 0.08f), Offset(this.size.width / 2, this.size.height * 0.48f),
            strokeWidth = st.width, cap = StrokeCap.Round,
        )
    }
}

/** 서재 모드 전체화면: 상태바·내비게이션 바 숨김 (밀면 잠깐 보임). 서재 모드를 나가면 다시 보임 */
@Composable
fun HideSystemBars(hidden: Boolean) {
    val activity = LocalContext.current.findActivityOrNull() ?: return
    DisposableEffect(hidden) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (hidden) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (hidden) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

private fun Context.findActivityOrNull(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
