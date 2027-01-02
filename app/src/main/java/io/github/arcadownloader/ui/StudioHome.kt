package io.github.arcadownloader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 작업 칸 하나. [badge] = 숫자·표시, [progress] = 하는 중(0~1, 모르면 음수) */
internal data class JobCard(val key: String, val title: String, val note: String, val glyph: Glyph, val tone: Tone, val badge: String? = null, val progress: Float? = null, /** 넓은 카드 오른쪽에 놓을 두 쪽 */ val pictures: Pair<ImageBitmap, ImageBitmap>? = null)

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun part(x: Float) = x.coerceIn(0f, 1f)
private fun smooth(t: Float) = t * t * (3 - 2 * t)
private fun out(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
/** 살짝 지나쳤다가 제자리에 앉음 */
private fun settle(t: Float): Float { val x = t - 1; return 1 + 2.4f * x * x * x + 1.4f * x * x }

/** 작업 칸들: 한 줄(0) ↔ 설명까지 큰 카드로 펼침(1) */
@Stable
internal class TrayState(open: Boolean = false, at: Int = 0) {
    val pull = Animatable(if (open) 1f else 0f)
    val scroll = ScrollState(at)
    val open get() = pull.targetValue > 0.5f
    internal var reach = 1f
    /** 보이는 너비 */
    internal var view by mutableStateOf(1)
    /** 칸마다 화면에서의 자리 (누른 칸이 그대로 커지게) */
    internal val spots = HashMap<String, Rect>()
    suspend fun open(yes: Boolean, speed: Float = 0f) { pull.animateTo(if (yes) 1f else 0f, spring(dampingRatio = 0.86f, stiffness = 260f), speed) }

    companion object { val Saver = listSaver<TrayState, Int>({ listOf(if (it.open) 1 else 0, it.scroll.value) }, { TrayState(it[0] == 1, it[1]) }) }
}

/** 앱을 켠 뒤 처음 한 번만 칸이 차례로 나타남 */
private var born = false

private val PAD = 20.dp
private val PIC = 66.dp
private val STEP = 80.dp
private val GAP = 10.dp

/** 할 일을 고르는 칸들. 옆으로 밀고, 손잡이를 내리거나 누르면 설명이 붙은 카드로 커짐 */
@Composable
internal fun JobTray(cards: List<JobCard>, state: TrayState, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val enter = remember { Animatable(if (born) 1f else 0f) }
    LaunchedEffect(Unit) { if (!born) { born = true; enter.animateTo(1f, tween(900, easing = LinearEasing)) } }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val view = constraints.maxWidth
            LaunchedEffect(view) { state.view = view }
            Box(Modifier.horizontalScroll(state.scroll, enabled = !state.open)) { Cells(cards, state, { enter.value }, view, onPick) }
        }
        val rail = MaterialTheme.colorScheme.outlineVariant; val thumb = MaterialTheme.colorScheme.outline
        Canvas(Modifier.padding(top = 12.dp).size(72.dp, 4.dp).graphicsLayer { alpha = part(1 - state.pull.value * 3) }) {
            val max = state.scroll.maxValue
            if (max <= 0 || max == Int.MAX_VALUE) return@Canvas
            val r = CornerRadius(size.height / 2); val w = size.width * state.view / (state.view + max)
            drawRoundRect(rail, cornerRadius = r)
            drawRoundRect(thumb, Offset((size.width - w) * state.scroll.value / max, 0f), Size(w, size.height), r)
        }
        val drag = rememberDraggableState { dy -> scope.launch { state.pull.snapTo(part(state.pull.value + dy / state.reach)) } }
        Row(
            Modifier.heightIn(min = 44.dp).clip(CircleShape).clickable(role = Role.Button) { scope.launch { state.open(!state.open) } }
                .draggable(drag, Orientation.Vertical, onDragStopped = { v -> state.open(if (v > 350) true else if (v < -350) false else state.pull.value > 0.4f, v / state.reach) })
                .padding(horizontal = 26.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val c = MaterialTheme.colorScheme.onSurfaceVariant
            Text(if (state.open) "접기" else "전체 보기", color = c, style = MaterialTheme.typography.labelLarge, fontSize = 13.sp)
            Icon(StudioIcons.Down, contentDescription = null, tint = c, modifier = Modifier.padding(start = 3.dp).size(17.dp).graphicsLayer { rotationZ = 180 * state.pull.value })
        }
    }
}

@Composable
private fun Cells(cards: List<JobCard>, state: TrayState, enter: () -> Float, view: Int, onPick: (String) -> Unit) {
    val n = cards.size
    // 앞 칸부터 차례로 커짐
    fun grow(i: Int) = smooth(part(state.pull.value * 1.3f - 0.3f * i / (n - 1).coerceAtLeast(1)))
    Layout(content = {
        cards.forEachIndexed { i, card -> key(card.key) {
            Cell(card, { grow(i) }, Modifier.onGloballyPositioned { state.spots[card.key] = Rect(it.positionInRoot(), it.size.toSize()) }) { onPick(card.key) }
            Text(
                card.title, style = MaterialTheme.typography.labelMedium, fontSize = cardText(12.5f), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, softWrap = false,
                overflow = TextOverflow.Visible, textAlign = TextAlign.Center, modifier = Modifier.clearAndSetSemantics { },
            )
            Words(card, Modifier.clearAndSetSemantics { })
        } }
    }) { ms, _ ->
        val p = part(state.pull.value); val pic = PIC.toPx(); val step = STEP.toPx(); val pad = PAD.toPx(); val gap = GAP.toPx(); val top = 2.dp.toPx()
        val col = (view - pad * 2 - gap) / 2
        // 세 번째(자동 역식)만 한 줄을 다 씀
        fun wide(i: Int) = i == 2
        fun row(i: Int) = if (i < 2) 0 else if (i == 2) 1 else 2 + (i - 3) / 2
        val inset = 16.dp.toPx()
        val words = List(n) { ms[it * 3 + 2].measure(Constraints(maxWidth = ((if (wide(it)) view - pad * 2 - 120.dp.toPx() else col) - inset - 8.dp.toPx()).roundToInt().coerceAtLeast(0))) }
        val wordsTop = 56.dp.toPx()
        val high = maxOf(108.dp.toPx(), wordsTop + (words.maxOfOrNull { it.height } ?: 0) + 13.dp.toPx())
        val names = List(n) { ms[it * 3 + 1].measure(Constraints(maxWidth = (step * 1.2f).roundToInt())) }
        val rowH = top + pic + 8.dp.toPx() + (names.maxOfOrNull { it.height } ?: 0)
        val gridH = top + (row(n - 1) + 1) * (high + gap) - gap
        state.reach = (gridH - rowH).coerceAtLeast(1f)
        // 접혀 있을 때는 옆으로 밀어도 다시 재지 않게
        val shift = if (p > 0f) state.scroll.value else 0
        layout((pad * 2 + step * n - (step - pic)).roundToInt().coerceAtLeast(view), mix(rowH, gridH, p).roundToInt()) {
            for (i in 0 until n) {
                val e = grow(i)
                val x0 = pad + step * i
                val x1 = shift + pad + if (i > 2) (i - 3) % 2 * (col + gap) else if (i == 1) col + gap else 0f
                val x = mix(x0, x1, e); val y = mix(top, top + row(i) * (high + gap), e)
                val w = mix(pic, if (wide(i)) view - pad * 2 else col, e).roundToInt(); val h = mix(pic, high, e).roundToInt()
                fun come() = part(enter() * (1 + 0.11f * (n - 1)) - 0.11f * i)
                ms[i * 3].measure(Constraints.fixed(w, h)).placeWithLayer(x.roundToInt(), y.roundToInt()) {
                    val t = come(); val z = mix(0.7f, 1f, settle(t)); scaleX = z; scaleY = z; alpha = part(t * 2.5f); translationY = (1 - out(t)) * 26.dp.toPx()
                }
                if (e < 0.4f) names[i].placeWithLayer((x0 + (pic - names[i].width) / 2).roundToInt(), (top + pic + 8.dp.toPx()).roundToInt()) { alpha = part(1 - e * 2.5f) * come() }
                if (e > 0.7f) words[i].placeWithLayer((x + inset).roundToInt(), (y + wordsTop).roundToInt()) { alpha = (e - 0.7f) / 0.3f }
            }
        }
    }
}

@Composable
private fun Words(card: JobCard, modifier: Modifier) = Column(modifier) {
    Text(card.title, style = MaterialTheme.typography.titleSmall, fontSize = cardText(16f), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(card.note, style = MaterialTheme.typography.bodySmall, fontSize = cardText(12.5f), lineHeight = cardText(16f), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Cell(card: JobCard, grow: () -> Float, modifier: Modifier, onClick: () -> Unit) {
    val dark = nightLook; val tile = card.tone.tile(dark); val ink = card.tone.ink(dark)
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.55f, stiffness = 700f), label = "누름")
    Box(
        modifier.graphicsLayer { scaleX = press; scaleY = press }
            .drawBehind {
                val e = grow()
                drawRoundRect(tile, cornerRadius = CornerRadius(mix(21f, 24f, e).dp.toPx()))
                glyph(card.glyph, ink, tile, Offset(mix(14f, 15f, e).dp.toPx(), mix(14f, 13f, e).dp.toPx()), 38.dp.toPx())
                if (card.pictures != null && e > 0.6f) clipRect { small(card.pictures.first, 122f, 30f, -7f, (e - 0.6f) / 0.4f); small(card.pictures.second, 78f, 18f, 5f, (e - 0.6f) / 0.4f) }
            }
            .semantics { contentDescription = card.title + ". " + card.note + (card.badge?.let { ", $it" } ?: "") }
            .clickable(touch, indication = null, role = Role.Button, onClick = onClick),
    ) {
        if (card.progress != null) CardProgress(card.progress, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().height(4.dp))
        AnimatedVisibility(
            card.badge != null, Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-2).dp).padding(0.dp),
            enter = scaleIn(spring(dampingRatio = 0.5f, stiffness = 420f)) + fadeIn(), exit = scaleOut() + fadeOut(),
        ) {
            val text = remember { arrayOf("") }
            if (card.badge != null) text[0] = card.badge
            Text(
                text[0], color = Color.White, style = MaterialTheme.typography.labelSmall, fontSize = cardText(11.5f), lineHeight = cardText(14f), maxLines = 1,
                modifier = Modifier.background(Studio.blue, CircleShape).border(2.dp, MaterialTheme.colorScheme.background, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

// ---- 가운데 큰 그림: 지금 작업하는 책 ----

/** 배경에 깔 색 (책 표지에서 뽑음): 밝은 화면 둘, 어두운 화면 둘 */
internal class Tint(val light: Pair<Color, Color>, val dark: Pair<Color, Color>) {
    companion object {
        fun of(hue: Float, sat: Float): Tint {
            val h = ((hue % 360) + 360) % 360
            return Tint(
                Color.hsl(h, part(0.45f + sat * 0.55f), 0.88f) to Color.hsl(h, part(0.40f + sat * 0.5f), 0.77f),
                Color.hsl(h, 0.24f + sat * 0.2f, 0.25f) to Color.hsl(h, 0.24f + sat * 0.2f, 0.15f),
            )
        }
        /** 흑백 표지용: 책마다 정해진 색 */
        fun plain(id: Long) = of(floatArrayOf(24f, 205f, 342f, 172f, 42f, 258f)[((id % 6 + 6) % 6).toInt()], 0.7f)

        /** 그림에서 가장 눈에 띄는 색의 색상·진하기. 흑백에 가까우면 null */
        fun vivid(pixels: IntArray): Pair<Float, Float>? {
            val n = 24; val weight = FloatArray(n); val sx = FloatArray(n); val sy = FloatArray(n); val sats = FloatArray(n)
            for (p in pixels) {
                val r = (p shr 16 and 255) / 255f; val g = (p shr 8 and 255) / 255f; val b = (p and 255) / 255f
                val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
                if (d < 0.12f) continue
                val h = 60 * (if (max == r) ((g - b) / d + 6) % 6 else if (max == g) (b - r) / d + 2 else (r - g) / d + 4)
                val i = (h / 360 * n).toInt().coerceIn(0, n - 1); val a = Math.toRadians(h.toDouble())
                weight[i] += d; sx[i] += (d * kotlin.math.cos(a)).toFloat(); sy[i] += (d * kotlin.math.sin(a)).toFloat(); sats[i] += d * d / max
            }
            // 이웃한 색은 한 무리로
            fun near(a: FloatArray, i: Int) = a[i] + a[(i + 1) % n] + a[(i + n - 1) % n]
            val best = (0 until n).maxByOrNull { near(weight, it) } ?: return null
            val w = near(weight, best)
            if (pixels.isEmpty() || w / pixels.size < 0.03f) return null
            return Math.toDegrees(kotlin.math.atan2(near(sy, best), near(sx, best)).toDouble()).toFloat() to part(near(sats, best) / w)
        }
    }
}

/** 큰 그림에 놓을 두 쪽. [before] = 뒤에 놓인 쪽, [wipe] = 둘이 같은 쪽(원본·번역본)이라 위에서 아래로 바뀌며 나타남 */
internal class StagePages(val key: String, val before: ImageBitmap?, val after: ImageBitmap, val wipe: Boolean, val tint: Tint)

/** 지금 작업하는 책 그림. [pages] 가 바뀌면 앞 쪽이 넘어가고 다음 쪽이 나와 원본 → 번역본으로 바뀜. [busy] 면 글자를 읽는 선이 지나감 */
@Composable
internal fun Stage(title: String, line: String, pages: StagePages?, busy: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val latest by rememberUpdatedState(pages)
    var now by remember { mutableStateOf(pages) }
    var old by remember { mutableStateOf<StagePages?>(null) }
    val t = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        snapshotFlow { latest }.conflate().collect { next ->
            val had = now
            if (next == null || next === had) return@collect
            if (had == null || had.key == next.key) { now = next; return@collect }
            t.snapTo(0f); old = had; now = next
            t.animateTo(1f, tween(1450, easing = LinearEasing))
            old = null
        }
    }
    val dark = nightLook
    val tint = (now?.tint ?: Tint.plain(0)).let { if (dark) it.dark else it.light }
    val c0 by animateColorAsState(tint.first, tween(600), label = "색1"); val c1 by animateColorAsState(tint.second, tween(600), label = "색2")
    BoxWithConstraints(
        modifier.fillMaxWidth().height(232.dp).clip(RoundedCornerShape(28.dp)).drawBehind { drawRect(Brush.linearGradient(listOf(c0, c1), Offset.Zero, Offset(size.width, size.height * 0.7f))) }
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
    ) {
        val w = minOf(maxWidth * 0.368f, 146.dp); val right = minOf(maxWidth * 0.045f, 24.dp)
        val side = maxWidth - w * 1.72f - right - 24.dp
        Column(Modifier.width(side).padding(start = 22.dp, top = 22.dp)) {
            val look = MaterialTheme.typography.titleLarge.copy(fontSize = cardText(19f), lineHeight = cardText(24f))
            Text(byWords(title, look, side - 22.dp, 4), style = look, color = MaterialTheme.colorScheme.onBackground, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodySmall, fontSize = cardText(13f), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.68f), maxLines = 2, modifier = Modifier.padding(top = 4.dp))
        }
        Box(Modifier.align(Alignment.TopEnd).padding(end = right, top = 24.dp)) {
            // 0~0.33 앞 쪽이 넘어가고 뒤 쪽이 앞으로, 0.33~1 원본이 번역본으로
            fun turn() = smooth(part(t.value / 0.33f))
            fun reveal() = smooth(part((t.value - 0.33f) / 0.67f))
            now?.let { p ->
                p.before?.let { Sheet(it, w, { 0f }, { if (old == null) 1f else part((t.value - 0.38f) * 5) }) }
                Sheet(if (p.wipe) p.before ?: p.after else p.after, w, { if (old == null) 1f else turn() }, { 1f }, over = p.after.takeIf { p.wipe }, reveal = ::reveal, scan = busy)
            }
            old?.let { o ->
                Sheet(o.after, w, { 1f }, { 1 - part(t.value / 0.33f * 1.4f - 0.2f) }, fly = { out(part(t.value / 0.33f)) })
            }
        }
    }
}

/** 좁은 칸의 제목을 띄어쓰기에서만 줄바꿈 (안드로이드 14 까지는 우리말을 낱말 가운데에서도 자름). 한 낱말이 칸보다 길 때만 그 낱말을 자름 */
@Composable
private fun byWords(text: String, style: TextStyle, width: Dp, most: Int): String {
    val ruler = rememberTextMeasurer(); val space = LocalDensity.current
    return remember(text, style, width, space, most) {
        val max = with(space) { width.toPx() }
        fun fits(s: String) = ruler.measure(s, style, softWrap = false, maxLines = 1).size.width <= max
        val lines = mutableListOf("")
        for (word in text.split(' ').filter { it.isNotEmpty() }) {
            val longer = if (lines.last().isEmpty()) word else lines.last() + " " + word
            if (lines.last().isEmpty() || fits(longer)) lines[lines.size - 1] = longer else lines += word
        }
        if (lines.size > most) {
            var end = lines[most - 1]
            while (end.length > 1 && !fits("$end…")) end = end.dropLast(1).trimEnd()
            lines[most - 1] = "$end…"
        }
        lines.take(most).joinToString("\n")
    }
}

/** 기울여 놓은 종이 한 장. [pose] 0 = 뒤 왼쪽, 1 = 앞 오른쪽 */
@Composable
private fun Sheet(image: ImageBitmap, width: Dp, pose: () -> Float, alpha: () -> Float, over: ImageBitmap? = null, reveal: () -> Float = { 0f }, scan: Boolean = false, fly: () -> Float = { 0f }) {
    val sweep = if (scan) rememberInfiniteTransition(label = "읽기").animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart), label = "선") else null
    val shape = RoundedCornerShape(9.dp)
    Canvas(
        Modifier.size(width, width * 1.4f).graphicsLayer {
            val f = pose(); val a = fly()
            translationX = mix(-0.53f, 0f, f) * size.width + a * size.width * 0.95f; translationY = mix(0.09f, 0f, f) * size.width - a * 26.dp.toPx(); rotationZ = mix(-7f, 5f, f) + a * 16
            this.alpha = alpha(); shadowElevation = 10.dp.toPx(); this.shape = shape; clip = true
        },
    ) {
        drawRect(Color.White); sheet(image)
        if (over != null) {
            val r = reveal()
            clipRect(bottom = size.height * r) { sheet(over) }
            if (r > 0f && r < 1f) beam(size.height * r)
            else if (sweep != null) beam(size.height * sweep.value * 1.1f)
        } else if (sweep != null) beam(size.height * sweep.value * 1.1f)
    }
}

/** 카드 귀퉁이에 걸쳐 놓은 작은 쪽. [right]·[top] = 오른쪽·위에서 떨어진 거리(dp) */
private fun DrawScope.small(b: ImageBitmap, right: Float, top: Float, angle: Float, show: Float) {
    val w = 66.dp.toPx(); val h = w * 1.4f; val x = size.width - right.dp.toPx(); val y = top.dp.toPx() + (1 - show) * 30.dp.toPx()
    withTransform({ rotate(angle, Offset(x + w / 2, y + h / 2)) }) {
        drawRoundRect(Color.Black.copy(alpha = 0.10f * show), Offset(x - 2.dp.toPx(), y), Size(w + 4.dp.toPx(), h + 4.dp.toPx()), CornerRadius(6.dp.toPx()))
        drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), IntOffset(x.roundToInt(), y.roundToInt()), IntSize(w.roundToInt(), h.roundToInt()), alpha = show)
    }
}

/** 위쪽부터 칸에 꽉 차게 (긴 웹툰은 윗부분) */
private fun DrawScope.sheet(b: ImageBitmap) {
    val k = maxOf(size.width / b.width, size.height / b.height)
    val w = (size.width / k).roundToInt().coerceIn(1, b.width); val h = (size.height / k).roundToInt().coerceIn(1, b.height)
    drawImage(b, IntOffset((b.width - w) / 2, 0), IntSize(w, h), IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()))
}

private fun DrawScope.beam(y: Float) {
    val h = 34.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Studio.blue.copy(alpha = 0f), Studio.blue.copy(alpha = 0.28f)), y - h, y), Offset(0f, y - h), Size(size.width, h))
    drawRect(Studio.blue, Offset(0f, y - 1.2.dp.toPx()), Size(size.width, 2.4.dp.toPx()))
}

/** 큰 그림 왼쪽 아래에 겹치는 작은 카드: 지금 하는 일이나 다음에 할 일 */
@Composable
internal fun NowCard(glyph: Glyph, tone: Tone, title: String, line: String, modifier: Modifier = Modifier, progress: Float? = null, done: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        modifier.widthIn(max = 300.dp).shadow(14.dp, RoundedCornerShape(20.dp), ambientColor = Color(0x66141E3C), spotColor = Color(0x66141E3C)).background(floatCard, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).animateContentSize().padding(start = 12.dp, top = 11.dp, bottom = 11.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crossfade(if (progress != null) 0 else if (done) 1 else 2, label = "그림") { kind ->
            when (kind) {
                0 -> ProgressRing(progress ?: 1f, 44.dp) {
                    if (progress == null || progress >= 0) Text("${((progress ?: 1f) * 100).roundToInt()}", style = MaterialTheme.typography.labelSmall, fontSize = cardText(12f), color = MaterialTheme.colorScheme.primary)
                }
                1 -> {
                    val pop = remember { Animatable(0f) }
                    LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 380f)) }
                    Box(Modifier.size(44.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.background(Studio.blue, CircleShape), contentAlignment = Alignment.Center) { Icon(StudioIcons.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp)) }
                }
                else -> GlyphTile(glyph, tone, 44.dp)
            }
        }
        Column(Modifier.weight(1f, fill = false).padding(start = 12.dp, end = 6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontSize = cardText(15f), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodySmall, fontSize = cardText(13f), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onClick != null) Icon(StudioIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}

/** 최근 책 표지 한 줄 */
@Composable
internal fun RecentRow(books: List<Pair<Long, String>>, onPick: (Long) -> Unit, cover: @Composable (Long) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = PAD), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(books, key = { it.first }) { (id, name) ->
            // 아래 모서리를 크게 둥글리면 제목 첫 글자("[" 등)가 잘림
            Column(Modifier.width(100.dp).clip(RoundedCornerShape(15.dp, 15.dp, 5.dp, 5.dp)).clickable(role = Role.Button) { onPick(id) }) {
                Box(Modifier.fillMaxWidth().height(138.dp).clip(RoundedCornerShape(15.dp)).background(MaterialTheme.colorScheme.surfaceVariant).border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(15.dp))) { cover(id) }
                Text(name, style = MaterialTheme.typography.labelMedium, fontSize = cardText(13f), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp, start = 3.dp, end = 3.dp, bottom = 3.dp))
            }
        }
    }
}

// ---- 작업 화면 ----

/**
 * 누른 칸([from], 화면 기준)이 그대로 커져서 작업 화면이 됨. 닫으면 그 칸으로 돌아감. [grow] = 0(칸) ~ 1(화면).
 * 위쪽 색 띠 = 뒤로 + 아이콘 + 이름과 하는 일. 아이콘은 칸에서 제자리까지 이어서 움직임.
 */
@Composable
internal fun ToolPage(
    grow: Animatable<Float, AnimationVector1D>, open: Boolean, from: () -> Rect?, glyph: Glyph, tone: Tone, title: String, hint: String,
    onBack: () -> Unit, onClosed: () -> Unit, content: @Composable () -> Unit,
) {
    // 커지는 도중에 자리가 바뀌어 튀지 않게, 열고 닫기 시작할 때의 자리만 씀
    val spot = remember(open) { from()?.takeIf { it.width > 1 && it.height > 1 } }
    LaunchedEffect(open) {
        grow.animateTo(if (open) 1f else 0f, if (open) spring(dampingRatio = 0.92f, stiffness = 330f) else tween(240))
        if (!open) onClosed()
    }
    val colors = MaterialTheme.colorScheme
    val dark = nightLook; val ink = tone.ink(dark); val tile = tone.tile(dark)
    val fill by animateColorAsState(tile, label = "색")
    val path = remember { Path() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    /** 색 띠에서 아이콘이 앉을 자리 */
    var seat by remember { mutableStateOf<Rect?>(null) }
    /** 아이콘이 아직 내려와 있는 만큼 내용도 그 아래에 둠 (글자와 겹치지 않게) */
    fun below(): Float { val s = spot ?: return 0f; val to = seat ?: return 0f; return maxOf(0f, (s.center.y - to.center.y) * (1 - part(grow.value))) }
    Column(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .drawWithContent {
                val e = part(grow.value)
                if (e <= 0f) return@drawWithContent
                if (e >= 0.999f) { drawRect(fill); drawContent(); return@drawWithContent }
                val s = spot?.translate(-origin) ?: Rect(size.width * 0.3f, size.height * 0.7f, size.width * 0.7f, size.height * 0.8f)
                val k = 24.dp.toPx() * (1 - e)
                path.reset(); path.addRoundRect(RoundRect(mix(s.left, 0f, e), mix(s.top, 0f, e), mix(s.right, size.width, e), mix(s.bottom, size.height, e), CornerRadius(k)))
                clipPath(path) {
                    drawRect(fill); this@drawWithContent.drawContent()
                    val to = seat?.translate(-origin)
                    if (spot != null && to != null) {
                        // 작은 칸은 가운데, 펼친 카드는 왼쪽 위에 아이콘이 있음
                        val small = s.width < 80.dp.toPx(); val z = if (s.width < 60.dp.toPx()) s.width * 0.58f else 38.dp.toPx()
                        val at = if (small) Offset(s.center.x - z / 2, s.center.y - z / 2) else Offset(s.left + 15.dp.toPx(), s.top + 13.dp.toPx())
                        glyph(glyph, ink, tile, Offset(mix(at.x, to.left, e), mix(at.y, to.top, e)), mix(z, to.width, e))
                    }
                }
            },
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            val late = Modifier.graphicsLayer { alpha = part((grow.value - 0.45f) * 2.2f) }
            Box(late.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) { Icon(StudioIcons.Back, contentDescription = "뒤로", tint = colors.onBackground) }
            Canvas(
                Modifier.padding(start = 4.dp).size(42.dp).onGloballyPositioned { seat = Rect(it.positionInRoot(), it.size.toSize()) }
                    .graphicsLayer { alpha = if (spot == null || grow.value >= 0.999f) 1f else 0f },
            ) { glyph(glyph, ink, tile, Offset.Zero, size.width) }
            Column(Modifier.weight(1f).padding(start = 13.dp).then(late)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onBackground.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                val q = out(part((grow.value - 0.3f) / 0.7f)); translationY = maxOf((1 - q) * 220.dp.toPx(), below()); alpha = part((grow.value - 0.4f) * 2.5f)
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp); clip = true
            }.background(colors.background),
        ) { content() }
    }
}

/** 링크를 붙여넣는 막대. 비어 있으면 단추가 [붙여넣기] */
@Composable
internal fun LinkBar(text: String, onText: (String) -> Unit, onGo: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().heightIn(min = 58.dp).background(c.surfaceVariant, RoundedCornerShape(20.dp)).padding(start = 18.dp, end = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(StudioIcons.Link, contentDescription = null, tint = c.primary, modifier = Modifier.size(22.dp))
        Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text("링크를 넣으세요", style = MaterialTheme.typography.bodyLarge, fontSize = 15.sp, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { })
            androidx.compose.foundation.text.BasicTextField(
                text, onText, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onSurface, fontSize = 15.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, imeAction = androidx.compose.ui.text.input.ImeAction.Go),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { onGo() }),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { contentDescription = "받을 링크" },
            )
        }
        Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(c.primary).clickable(role = Role.Button, onClick = onGo).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
            Text(if (text.isBlank()) "붙여넣기" else "받기", style = MaterialTheme.typography.labelLarge, fontSize = 15.sp, color = c.onPrimary, maxLines = 1)
        }
    }
}

@Composable
internal fun SectionHead(title: String, more: String, onMore: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontSize = 18.sp, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
    Text(more, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onMore).padding(12.dp))
}
