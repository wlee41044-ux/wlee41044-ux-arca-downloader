package io.github.arcadownloader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** 작업 칸 하나. [art] = 그림 이름, [badge] = 숫자·표시, [progress] = 하는 중(0~1, 모르면 음수), [sound] = 펼친 칸의 빈 곳에 놓을 효과음 */
internal data class JobCard(val key: String, val title: String, val note: String, val art: String, val badge: String? = null, val progress: Float? = null, val sound: String? = null)

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun part(x: Float) = x.coerceIn(0f, 1f)
private fun smooth(t: Float) = t * t * (3 - 2 * t)
private fun out(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
/** 살짝 지나쳤다가 제자리에 앉음 */
private fun settle(t: Float): Float { val x = t - 1; return 1 + 2.4f * x * x * x + 1.4f * x * x }

/** 작업 칸들: 한 줄(0) ↔ 만화책 한 쪽처럼 펼침(1) */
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
    /** 칸마다 네 점 (칸의 왼쪽 위 기준) */
    internal val quads = HashMap<Int, FloatArray>()
    suspend fun open(yes: Boolean, speed: Float = 0f) { pull.animateTo(if (yes) 1f else 0f, spring(dampingRatio = 0.84f, stiffness = 240f), speed) }

    companion object { val Saver = listSaver<TrayState, Int>({ listOf(if (it.open) 1 else 0, it.scroll.value) }, { TrayState(it[0] == 1, it[1]) }) }
}

/** 앱을 켠 뒤 처음 한 번만 칸마다 잉크가 차례로 찍힘 */
private var born = false

private val PAD = 18.dp
private val TAB = 36.dp

/** 인쇄지 결: 잉크가 고르지 않게 묻은 얼룩을 곱해서 얹음 */
internal fun DrawScope.grain(tile: Art?, area: Size = size) {
    val pic = (tile ?: return).near(0.5f); val k = 256 * density / pic.width   // 한 장이 256dp
    scale(k, k, Offset.Zero) { drawRect(ShaderBrush(ImageShader(pic, TileMode.Repeated, TileMode.Repeated)), Offset.Zero, Size(area.width / k, area.height / k), blendMode = BlendMode.Modulate) }
}

/** 넓은 그림의 주인공(오른쪽)이 보이게 [box] 를 꽉 채워 찍음 */
private fun DrawScope.scene(art: Art, box: Rect, slip: Float = 0f, draft: Boolean = false, feed: ((Int) -> Float)? = null) {
    val k = maxOf(box.width / art.width, box.height / art.height) * 1.02f
    plates(art, Offset(minOf(box.left, box.right - (art.width - 8) * k), box.center.y - art.height * k / 2), k, slip, draft, feed)
}

/** 위쪽 파란 잉크 판: [head](제목·링크 막대) + 작업 칸. 손잡이를 내리거나 누르면 칸들이 만화책 한 쪽처럼 펼쳐짐. [top] = 상태 막대 높이 */
@Composable
internal fun JobSheet(cards: List<JobCard>, state: TrayState, onPick: (String) -> Unit, modifier: Modifier = Modifier, top: Dp = 0.dp, head: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val shelf = LocalArt.current; val ready = cards.all { shelf.plates(it.art) != null }
    val enter = remember { Animatable(if (born) 1f else 0f) }
    LaunchedEffect(ready) { if (ready && !born) { born = true; enter.animateTo(1f, tween(1500, easing = LinearEasing)) } }
    val c = press; val grain = shelf.picture("press_grain")
    Column(
        modifier.fillMaxWidth().drawWithCache {
            val w = size.width; val y = size.height - TAB.toPx() - 12.dp.toPx(); val m = w / 2
            fun d(x: Float) = x * density
            val p = Path().apply {
                moveTo(d(-9f), d(-9f)); lineTo(w + d(9f), d(-9f)); lineTo(w + d(9f), y - d(0.5f)); lineTo(m + d(72f), y - d(1f)); lineTo(m + d(63f), y + d(28f))
                quadraticBezierTo(m + d(61f), y + d(35.5f), m + d(53f), y + d(35.5f)); lineTo(m - d(54f), y + d(33.5f)); quadraticBezierTo(m - d(61f), y + d(33.5f), m - d(63f), y + d(26f))
                lineTo(m - d(71f), y + d(1f)); lineTo(d(-9f), y + d(2f)); close()
            }
            onDrawBehind { clipPath(p) { drawRect(c.sheet); grain(grain) }; pen(p, c.line, 2.8.dp.toPx()) }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(top))
        head()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val view = constraints.maxWidth
            LaunchedEffect(view) { state.view = view }
            Box(Modifier.horizontalScroll(state.scroll, enabled = !state.open)) { Cells(cards, state, { enter.value }, view, onPick) }
        }
        Canvas(Modifier.padding(top = 10.dp, bottom = 12.dp).size(64.dp, 4.dp).graphicsLayer { alpha = part(1 - state.pull.value * 3) }) {
            val max = state.scroll.maxValue
            if (max <= 0 || max == Int.MAX_VALUE) return@Canvas
            val w = size.width * state.view / (state.view + max)
            drawRect(Color.White.copy(alpha = 0.32f))
            drawRect(Color.White, Offset((size.width - w) * state.scroll.value / max, 0f), Size(w, size.height))
        }
        val drag = rememberDraggableState { dy -> scope.launch { state.pull.snapTo(part(state.pull.value + dy / state.reach)) } }
        Box(
            Modifier.size(150.dp, TAB + 12.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { scope.launch { state.open(!state.open) } }
                .draggable(drag, Orientation.Vertical, onDragStopped = { v -> state.open(if (v > 350) true else if (v < -350) false else state.pull.value > 0.4f, v / state.reach) }),
            contentAlignment = Alignment.TopCenter,
        ) {
            Row(Modifier.height(TAB - 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.open) "접기" else "전체 보기", color = Color.White, style = MaterialTheme.typography.labelLarge, fontSize = cardText(13.5f))
                Icon(PressIcons.Down, contentDescription = null, tint = Color.White, modifier = Modifier.padding(start = 5.dp).size(13.dp).graphicsLayer { rotationZ = 180 * state.pull.value })
            }
        }
    }
}

/** 칸 나누기: 한 줄로 놓을 때와 만화책 한 쪽처럼 놓을 때 칸마다 네 점(왼위·오위·오아·왼아) */
private class Board(private val view: Float, private val space: Density) {
    private fun d(x: Float) = x * space.density
    val top = d(3f); val gap = d(8f)
    val cell = ((view - d(18f)) / 3.45f - gap).coerceIn(d(84f), d(124f))
    private val wide = minOf(view, d(620f)); private val left = (view - wide) / 2 + d(14f); private val inner = wide - d(28f)
    val high = (wide * 0.334f).coerceIn(d(122f), d(178f))
    val stripWide = d(18f) * 2 + (cell + gap) * 7 - gap
    val pageHigh = top + high * 4 + gap * 3 + d(13f)

    fun strip(i: Int): FloatArray {
        fun lean(n: Int) = if (n == 0) 0f else d(3.4f) * if (n % 2 == 1) 1 else -1
        val x = d(18f) + (cell + gap) * i; val a = lean(i); val b = lean(i + 1); val t = d(0.9f) * if (i % 2 == 0) 1 else -1
        return floatArrayOf(x + a, top, x + cell + b, top + t, x + cell - b, top + cell, x - a, top + cell + t)
    }

    fun page(i: Int): FloatArray {
        val row = if (i < 2) 0 else if (i == 2) 1 else if (i < 5) 2 else 3
        val first = i != 1 && i != 4 && i != 6; val last = i != 0 && i != 3 && i != 5
        val cut = (inner - gap) * floatArrayOf(0.56f, 1f, 0.47f, 0.54f)[row]; val s = d(floatArrayOf(7f, 0f, -8f, 6f)[row]); val t = d(if (row % 2 == 0) -1.8f else 1.8f)
        val x0 = left + if (first) 0f else cut + gap; val x1 = left + if (last) inner else cut; val a = if (first) 0f else s; val b = if (last) 0f else s
        val y = top + row * (high + gap)
        return floatArrayOf(x0 + a, y + if (first) 0f else t * 0.6f, x1 + b, y + if (last) t else t * 0.6f, x1 - b, y + high - if (last) t * 0.5f else t * 0.3f, x0 - a, y + high + if (first) t * 0.4f else 0f)
    }
}

@Composable
private fun Cells(cards: List<JobCard>, state: TrayState, enter: () -> Float, view: Int, onPick: (String) -> Unit) {
    val n = cards.size; val space = LocalDensity.current
    val board = remember(view, space) { Board(view.toFloat(), space) }
    // 앞 칸부터 차례로 펼쳐짐
    fun grow(i: Int) = smooth(part(state.pull.value * 1.35f - 0.35f * i / (n - 1).coerceAtLeast(1)))
    Layout(content = {
        cards.forEachIndexed { i, card -> key(card.key) {
            Panel(card, i + 1, { state.pull.value; state.quads[i] }, { part(enter() * 1.6f - 0.6f * i / n) }, Modifier.onGloballyPositioned { state.spots[card.key] = Rect(it.positionInRoot(), it.size.toSize()) }) { onPick(card.key) }
            Text(
                card.title, style = MaterialTheme.typography.labelLarge, fontSize = cardText(13.5f), color = Color.White, maxLines = 1, softWrap = false,
                overflow = TextOverflow.Visible, textAlign = TextAlign.Center, modifier = Modifier.clearAndSetSemantics { },
            )
            Column(Modifier.clearAndSetSemantics { }.inkBox(i + 30, width = 2.5.dp, loose = 2.4.dp).padding(start = 9.dp, end = 10.dp, top = 5.dp, bottom = 6.dp)) {
                Text(card.title, style = MaterialTheme.typography.titleMedium, fontSize = cardText(15.5f), lineHeight = cardText(18.5f), maxLines = 1)
                Text(card.note, style = MaterialTheme.typography.bodySmall, fontSize = cardText(12f), lineHeight = cardText(15f), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            Sound(card.sound.takeIf { card.progress == null }) { part((grow(i) - 0.72f) / 0.28f) }
        } }
    }) { ms, _ ->
        val p = part(state.pull.value)
        val names = List(n) { ms[it * 4 + 1].measure(Constraints(maxWidth = (board.cell * 1.2f).roundToInt())) }
        val stripHigh = board.top + board.cell + 7.dp.toPx() + (names.maxOfOrNull { it.height } ?: 0)
        state.reach = (board.pageHigh - stripHigh).coerceAtLeast(1f)
        // 접혀 있을 때는 옆으로 밀어도 다시 재지 않게
        val shift = if (p > 0f) state.scroll.value.toFloat() else 0f
        layout(board.stripWide.roundToInt().coerceAtLeast(view), mix(stripHigh, board.pageHigh, p).roundToInt()) {
            for (i in 0 until n) {
                val e = grow(i); val a = board.strip(i); val b = board.page(i)
                val q = FloatArray(8) { mix(a[it], b[it] + if (it % 2 == 0) shift else 0f, e) }
                val l = floor(minOf(q[0], q[6])); val t = floor(minOf(q[1], q[3])); val r = ceil(maxOf(q[2], q[4])); val u = ceil(maxOf(q[5], q[7]))
                state.quads[i] = FloatArray(8) { q[it] - if (it % 2 == 0) l else t }
                ms[i * 4].measure(Constraints.fixed((r - l).toInt(), (u - t).toInt())).place(l.toInt(), t.toInt())
            }
            for (i in 0 until n) {
                val e = grow(i); val a = board.strip(i); val b = board.page(i)
                if (e < 0.4f) names[i].placeWithLayer(((a[6] + a[4] - names[i].width) / 2).roundToInt(), (board.top + board.cell + 7.dp.toPx()).roundToInt()) { alpha = part(1 - e * 2.5f) * part(enter() * 3) }
                if (e > 0.6f) {
                    val late = (e - 0.6f) / 0.4f
                    ms[i * 4 + 3].measure(Constraints()).place((b[0] + shift + 9.dp.toPx()).roundToInt(), (b[1] + 8.dp.toPx()).roundToInt())
                    val words = ms[i * 4 + 2].measure(Constraints(maxWidth = (b[4] - b[6] - 12.dp.toPx()).roundToInt()))
                    // 말칸은 칸 아래 선에 살짝 걸침
                    words.placeWithLayer((b[6] + shift + 6.dp.toPx()).roundToInt(), (b[7] + 11.dp.toPx() - words.height).roundToInt()) { alpha = part(late * 2); translationY = (1 - out(late)) * 16.dp.toPx() }
                }
            }
        }
    }
}

/** 손으로 쓴 효과음. [show] 0 → 1 로 튀어나옴 */
@Composable
private fun Sound(name: String?, show: () -> Float) {
    val art = name?.let { LocalArt.current.picture("sound_$it") }
    if (art == null) Spacer(Modifier.size(0.dp)) else Canvas(
        Modifier.size(70.dp, 70.dp * art.height / art.width).graphicsLayer { val t = show(); val z = if (t <= 0f) 0f else mix(0.2f, 1f, settle(t)); scaleX = z; scaleY = z; rotationZ = (1 - t) * -24; transformOrigin = TransformOrigin(0.2f, 0.9f) },
    ) { picture(art, Offset.Zero, size.width) }
}

/** 만화 칸 하나: 잉크 세 판으로 찍은 그림 + 손으로 그은 테두리. 하는 중이면 된 만큼만 색이 찍히고 나머지는 파란 밑그림 */
@Composable
private fun Panel(card: JobCard, seed: Int, quad: () -> FloatArray?, come: () -> Float, modifier: Modifier, onClick: () -> Unit) {
    val art = LocalArt.current.plates(card.art); val c = press
    val touch = remember { MutableInteractionSource() }; val slip = slipOf(touch)
    val inked by animateFloatAsState(if (card.progress == null) 1f else if (card.progress < 0) 0.4f else card.progress.coerceIn(0.08f, 1f), tween(700), label = "찍힌 만큼")
    Box(
        modifier.semantics { contentDescription = card.title + ". " + card.note + (card.badge?.let { ", $it" } ?: "") }
            .clickable(touch, indication = null, role = Role.Button, onClick = onClick)
            .drawBehind {
                val path = Path().apply { quad(quad() ?: return@drawBehind, seed, 0.9.dp.toPx()) }; val box = Rect(Offset.Zero, size); val t = come()
                clipPath(path) {
                    drawRect(c.paper)
                    if (art != null) {
                        val off = slip() * 3.2.dp.toPx()
                        // 처음 켜면 판이 하나씩 옆에서 밀려 들어와 겹쳐 찍힘
                        val feed = if (t < 1f) { i: Int -> (1 - out(part(t * 1.9f - 0.45f * i))) * size.width * 1.1f * if (i == 1) 1 else -1 } else null
                        if (card.progress == null) scene(art, box, off, feed = feed) else {
                            scene(art, box, off, draft = true)
                            val x = size.width * inked; val lean = 7.dp.toPx()
                            clipPath(Path().apply { moveTo(-9f, -9f); lineTo(x + lean, -9f); lineTo(x - lean, size.height + 9f); lineTo(-9f, size.height + 9f); close() }) { drawRect(c.paper); scene(art, box, off) }
                            if (inked < 0.99f) drawLine(c.line, Offset(x + lean, 0f), Offset(x - lean, size.height), 2.6.dp.toPx(), StrokeCap.Round)
                        }
                    }
                }
                pen(path, c.line, 2.8.dp.toPx())
            },
    ) {
        if (card.progress != null && card.progress >= 0) Text(
            "${(card.progress * 100).roundToInt()}%", style = MaterialTheme.typography.titleLarge, fontSize = cardText(15f), lineHeight = cardText(17f), maxLines = 1,
            modifier = Modifier.padding(start = 7.dp, top = 7.dp).inkBox(seed + 50, width = 2.dp, loose = 1.5.dp).padding(horizontal = 6.dp, vertical = 3.dp),
        )
        AnimatedVisibility(
            card.badge != null, Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-5).dp),
            enter = scaleIn(spring(dampingRatio = 0.45f, stiffness = 420f), initialScale = 2.2f) + fadeIn(tween(80)), exit = scaleOut() + fadeOut(),
        ) {
            val text = remember { arrayOf("") }
            if (card.badge != null) text[0] = card.badge
            Box(
                Modifier.graphicsLayer { rotationZ = 7f }.widthIn(min = 27.dp).heightIn(min = 27.dp).drawBehind {
                    val p = Path().apply { addOval(Rect(0f, 0f, size.width, size.height)) }; drawPath(p, Inks.yellow); pen(p, c.line, 2.2.dp.toPx())
                }.padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) { Text(text[0], color = PressColors.onInk, style = MaterialTheme.typography.labelLarge, fontSize = cardText(12.5f), lineHeight = cardText(15f), maxLines = 1) }
        }
    }
}

// ---- 가운데 큰 칸: 지금 작업하는 책 ----

/** 큰 칸에 찍을 쪽. [after] = 번역본(없으면 책 그대로), [before] = 같은 쪽의 원본(파란 밑그림). 둘 다 있으면 비스듬히 나눠 보임 */
internal class StagePages(val key: String, val before: Art?, val after: Art)

/** 이미 찍어 보인 쪽 (다른 탭에 갔다 와도 처음부터 다시 찍지 않게) */
private var printed: String? = null

/** 지금 작업하는 책 한 쪽. 종이가 들어와서 왼쪽부터 잉크가 찍힘. [progress] 가 있으면 전체에서 된 만큼 찍혀 있고, [done] 이면 '완' 도장 */
@Composable
internal fun Stage(pages: StagePages?, name: String, progress: Float?, done: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val latest by rememberUpdatedState(pages)
    var now by remember { mutableStateOf<StagePages?>(null) }
    var old by remember { mutableStateOf<StagePages?>(null) }
    var turning by remember { mutableStateOf(false) }
    val feed = remember { Animatable(1f) }; val inked = remember { Animatable(0f) }
    val doing by rememberUpdatedState(progress)
    fun rest(p: StagePages): Float { val d = doing; return if (p.before == null) 1f else if (d == null) 0.53f else if (d < 0) 0.3f else d.coerceIn(0.2f, 0.86f) }
    LaunchedEffect(Unit) {
        snapshotFlow { latest }.conflate().collect { next ->
            val had = now
            if (next == null || next === had) return@collect
            if (had != null && had.key == next.key) { now = next; return@collect }
            if (had == null && printed == next.key) { inked.snapTo(rest(next)); now = next; return@collect }
            turning = true
            if (had != null) feed.snapTo(0f)
            inked.snapTo(0f); old = had; now = next
            if (had != null) { feed.animateTo(1f, tween(460, easing = FastOutSlowInEasing)); old = null }
            inked.animateTo(rest(next), tween(1000, easing = FastOutSlowInEasing)); turning = false; printed = next.key
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { now?.takeIf { !turning }?.let { rest(it) } }.collectLatest { if (it != null) inked.animateTo(it, tween(700)) } }
    val sway = if (progress != null) rememberInfiniteTransition(label = "찍는 중").animateFloat(-1f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "밀대") else null
    val touch = remember { MutableInteractionSource() }; val slip = slipOf(touch); val c = press
    Box(
        modifier.fillMaxWidth().semantics { contentDescription = name }.then(if (onClick != null) Modifier.clickable(touch, indication = null, role = Role.Button, onClick = onClick) else Modifier).drawBehind {
            val path = Path().apply { quad(corners(size, 12, 3.5.dp.toPx()), 12, 1.dp.toPx()) }; val off = slip() * 3.2.dp.toPx(); val f = feed.value
            fun sheet(p: StagePages, at: Float) = translate(left = -size.width * 1.03f * (1 - at)) {
                val k = size.width / p.after.width * 1.01f
                fun leaf(art: Art, draft: Boolean) { drawRect(c.paper); plates(art, Offset(-size.width * 0.005f, 0f), k * p.after.width / art.width, off, draft) }
                val t = inked.value; val x = size.width * t + (sway?.value ?: 0f) * 3.dp.toPx(); val lean = 25.dp.toPx() * minOf(1f, t * 5, (1 - t) * 5 + if (p.before == null) 0f else 1f)
                if (t >= 0.999f) return@translate leaf(p.after, false)
                p.before?.let { leaf(it, true) } ?: drawRect(c.paper)
                clipPath(Path().apply { moveTo(-9f, -9f); lineTo(x + lean, -9f); lineTo(x - lean, size.height + 9f); lineTo(-9f, size.height + 9f); close() }) { leaf(p.after, false) }
                val g = 4.dp.toPx()
                drawLine(c.paper, Offset(x + lean, -9f), Offset(x - lean, size.height + 9f), 9.dp.toPx()); drawLine(c.line, Offset(x + lean + g, -9f), Offset(x - lean + g, size.height + 9f), 3.2.dp.toPx())
            }
            clipPath(path) {
                drawRect(c.paper)
                old?.let { o -> translate(left = size.width * 1.03f * f) { drawRect(c.paper); plates(o.after, Offset(-size.width * 0.005f, 0f), size.width / o.after.width * 1.01f) } }
                now?.let { sheet(it, if (old == null) 1f else f) }
            }
            pen(path, c.line, 3.2.dp.toPx())
        },
    ) {
        if (now?.before != null) {
            Tag("번역본", 41, Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 10.dp)); Tag("원본", 42, Modifier.align(Alignment.TopEnd).padding(end = 11.dp, top = 10.dp))
        }
        val stamp = LocalArt.current.picture("stamp_done")
        if (done && stamp != null) {
            val t = remember { Animatable(0f) }
            LaunchedEffect(Unit) { t.animateTo(1f, tween(420, delayMillis = 350, easing = LinearEasing)) }
            Canvas(Modifier.align(Alignment.CenterEnd).padding(end = 22.dp).size(108.dp).graphicsLayer { val x = out(part(t.value * 1.5f)); val z = mix(2.1f, 1f, x); scaleX = z; scaleY = z; alpha = part(t.value * 4); rotationZ = mix(-26f, -7f, x) }) { picture(stamp, Offset.Zero, size.width) }
        }
    }
}

@Composable
private fun Tag(text: String, seed: Int, modifier: Modifier) =
    Text(text, style = MaterialTheme.typography.labelLarge, fontSize = cardText(12f), lineHeight = cardText(14f), maxLines = 1, modifier = modifier.inkBox(seed, width = 2.dp, loose = 1.4.dp).padding(horizontal = 8.dp, vertical = 4.dp))

/** 큰 칸 왼쪽 아래에 걸친 글 상자: 지금 하는 일이나 다음에 할 일. 왼쪽은 몇 % 인지, 아니면 그 작업의 그림 */
@Composable
internal fun NowCard(art: String, title: String, line: String, modifier: Modifier = Modifier, progress: Float? = null, onClick: (() -> Unit)? = null) {
    val touch = remember { MutableInteractionSource() }; val slip = slipOf(touch); val c = press; val plates = LocalArt.current.plates(art)
    Row(
        modifier.widthIn(max = 306.dp).graphicsLayer { val z = 1 - slip() * 0.02f; scaleX = z; scaleY = z }.inkBox(17, loose = 3.dp).then(if (onClick != null) Modifier.clickable(touch, indication = null, role = Role.Button, onClick = onClick) else Modifier)
            .animateContentSize().padding(start = 11.dp, top = 10.dp, bottom = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (progress != null && progress >= 0) {
            val n by animateIntAsState((progress * 100).roundToInt(), tween(500), label = "숫자")
            val small = cardText(15f)
            Text(buildAnnotatedString { append("$n"); withStyle(SpanStyle(fontSize = small)) { append("%") } }, style = MaterialTheme.typography.headlineMedium, fontSize = cardText(33f), lineHeight = cardText(36f), maxLines = 1, modifier = Modifier.padding(start = 2.dp))
        } else Canvas(Modifier.size(48.dp)) {
            val path = Path().apply { quad(corners(size, 9, 2.dp.toPx()), 9, 0.6.dp.toPx()) }
            clipPath(path) { drawRect(c.paper); if (plates != null) scene(plates, Rect(Offset.Zero, size), slip() * 2.dp.toPx()) }
            pen(path, c.line, 2.2.dp.toPx())
        }
        Column(Modifier.weight(1f, fill = false).padding(start = 11.dp, end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontSize = cardText(15.5f), lineHeight = cardText(20f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodySmall, fontSize = cardText(13f), lineHeight = cardText(17f), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onClick != null) Icon(PressIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(15.dp))
    }
}

/** 손으로 자른 테두리를 두른 표지 */
@Composable
internal fun CutCover(seed: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val line = press.line; val shape = remember(seed) { Cut(seed, 2.2.dp) }
    Box(modifier.drawWithContent { drawContent(); val p = Path().apply { quad(corners(size, seed, 2.2.dp.toPx()), seed, 0.8.dp.toPx()) }; pen(p, line, 2.3.dp.toPx()) }.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)) { content() }
}

/** 최근 책 표지 한 줄 */
@Composable
internal fun RecentRow(books: List<Pair<Long, String>>, onPick: (Long) -> Unit, cover: @Composable (Long) -> Unit) {
    LazyRow(contentPadding = PaddingValues(start = PAD, end = PAD, top = 2.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(11.dp)) {
        items(books, key = { it.first }) { (id, name) ->
            Column(Modifier.width(98.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { onPick(id) }) {
                CutCover(id.toInt() % 50 + 60, Modifier.fillMaxWidth().height(134.dp)) { cover(id) }
                Text(name, style = MaterialTheme.typography.labelMedium, fontSize = cardText(13f), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp, bottom = 3.dp))
            }
        }
    }
}

// ---- 작업 화면 ----

/** 작업 화면 위쪽 그림: 넓은 장면([art]) 아니면 색([ink]) 위의 큰 아이콘([icon]) */
internal class Cover(val art: String? = null, val icon: String? = null, val ink: Color = Inks.yellow) {
    /** 바탕이 밝은지 (상태 막대의 글자 색) */
    val bright get() = if (art != null) art != "press_ai" else ink != Inks.blue
}

/** 내용을 올리면 위쪽 그림이 먼저 접히고, 맨 위까지 내리면 다시 펴짐 */
private class Fold(val room: Float) : NestedScrollConnection {
    var at by mutableFloatStateOf(0f)
    val part get() = at / room
    private fun take(dy: Float): Offset { val was = at; at = (at - dy).coerceIn(0f, room); return Offset(0f, was - at) }
    override fun onPreScroll(available: Offset, source: NestedScrollSource) = if (available.y < 0) take(available.y) else Offset.Zero
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (available.y > 0) take(available.y) else Offset.Zero
}

/** 제목 + 한 줄 설명 상자. 접히면([f] 0 → 1) 제목만 남음 */
@Composable
private fun TitleBox(title: String, note: String?, f: () -> Float, modifier: Modifier) = Layout(
    content = {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontSize = cardText(28f), lineHeight = cardText(33f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, fontSize = cardText(13f), lineHeight = cardText(18f), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, modifier = Modifier.graphicsLayer { alpha = part(1 - f() * 3) })
    },
    modifier = modifier.inkBox(21, loose = 3.dp).padding(start = 14.dp, end = 16.dp, top = 8.dp, bottom = 9.dp),
) { ms, limit ->
    val name = ms[0].measure(limit.copy(minWidth = 0, minHeight = 0)); val more = ms.getOrNull(1)?.measure(limit.copy(minWidth = 0, minHeight = 0)); val t = part(f() * 1.3f)
    layout(mix(maxOf(name.width, more?.width ?: 0).toFloat(), name.width.toFloat(), t).roundToInt(), mix(name.height.toFloat() + (more?.height ?: 0), name.height.toFloat(), t).roundToInt()) { name.place(0, 0); more?.place(0, name.height) }
}

/**
 * 누른 칸([from], 화면 기준)이 그대로 커져서 작업 화면이 됨. 닫으면 그 칸으로 돌아감. [grow] = 0(칸) ~ 1(화면).
 * 위쪽 그림은 칸에 있던 그 그림. [top] = 상태 막대 높이(그림이 그 뒤까지 깔림), [tight] = 키보드가 떠서 자리가 좁음
 */
@Composable
internal fun ToolPage(
    grow: Animatable<Float, AnimationVector1D>, open: Boolean, from: () -> Rect?, cover: Cover, title: String, note: String?, top: Dp,
    onBack: () -> Unit, onClosed: () -> Unit, tight: Boolean = false, content: @Composable () -> Unit,
) {
    // 커지는 도중에 자리가 바뀌어 튀지 않게, 열고 닫기 시작할 때의 자리만 씀
    val spot = remember(open) { from()?.takeIf { it.width > 1 && it.height > 1 } }
    LaunchedEffect(open) {
        grow.animateTo(if (open) 1f else 0f, if (open) spring(dampingRatio = 0.9f, stiffness = 300f) else tween(260, easing = FastOutSlowInEasing))
        if (!open) onClosed()
    }
    val c = press; val back = MaterialTheme.colorScheme.background; val night = nightLook; val shelf = LocalArt.current
    val art = cover.art?.let { shelf.plates(it) }; val icon = cover.icon?.let { shelf.picture(it) }; val grain = shelf.picture("press_grain")
    val space = LocalDensity.current
    val full = with(space) { (top + 168.dp).toPx() }; val small = with(space) { (top + 64.dp).toPx() }
    val fold = remember(full, small) { Fold(full - small) }
    LaunchedEffect(tight) { if (tight) animate(fold.at, fold.room) { v, _ -> fold.at = v } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    /** 커지는 중인 종이 (이 화면의 왼쪽 위 기준) */
    fun sheet(size: Size): Rect {
        val e = part(grow.value); val s = spot?.translate(-origin) ?: Rect(Offset(size.width / 2, size.height / 2), 1f)
        return Rect(mix(s.left, 0f, e), mix(s.top, 0f, e), mix(s.right, size.width, e), mix(s.bottom, size.height, e))
    }
    val late = Modifier.graphicsLayer { alpha = part((grow.value - 0.45f) * 2.6f) }
    Layout(
        content = {
            Box(Modifier.graphicsLayer { val q = out(part((grow.value - 0.3f) / 0.7f)); translationY = (1 - q) * 120.dp.toPx(); alpha = part((grow.value - 0.3f) * 2.4f) }.background(back)) { content() }
            Canvas(Modifier.fillMaxSize()) {
                val e = part(grow.value); val w = sheet(size).width; val h = mix(spot?.height ?: 1f, full - fold.at, e); val slant = 11.dp.toPx() * e; val over = 8.dp.toPx()
                val path = Path().apply { moveTo(-over, -over); lineTo(w + over, -over); lineTo(w + over, h - slant * (1 + over / w)); lineTo(-over, h + slant * over / w); close() }
                clipPath(path) {
                    if (cover.art != null) { drawRect(c.paper); if (art != null) scene(art, Rect(0f, 0f, w, h)) } else {
                        drawRect(if (night) lerp(cover.ink, Color(0xFF151029), 0.14f) else cover.ink); grain(grain)
                        if (icon != null) {
                            val z = mix(minOf(w, h), 172.dp.toPx(), e); val x = mix(w / 2, w - 92.dp.toPx(), e); val y = mix(h / 2, top.toPx() + 88.dp.toPx() - fold.at * 0.5f, e)
                            picture(icon, Offset(x - z / 2, y - z / 2), z)
                        }
                    }
                }
                pen(path, c.line, 3.dp.toPx())
            }
            Box(
                late.size(48.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onBack).padding(2.dp).inkBox(8, loose = 2.4.dp),
                contentAlignment = Alignment.Center,
            ) { Icon(PressIcons.Back, contentDescription = "뒤로", tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(20.dp)) }
            TitleBox(title, note, { fold.part }, late)
        },
        modifier = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.nestedScroll(fold).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .drawWithContent {
                val e = part(grow.value)
                if (e <= 0f) return@drawWithContent
                if (e >= 0.999f) { drawRect(back); drawContent(); return@drawWithContent }
                // 종이 한 장이 커지며 떠오름: 내용도 종이를 따라 움직이고 테두리 선이 둘러짐
                val s = sheet(size); val o = 5.dp.toPx() * e; val q = corners(s.size, 5, 7.dp.toPx() * (1 - e))
                val path = Path().apply { quad(FloatArray(8) { q[it] + if (it % 2 == 0) s.left + (if (it == 2 || it == 4) o else -o) else s.top + if (it > 4) o else -o }, 5, 2.dp.toPx() * (1 - e)) }
                clipPath(path) { drawRect(back); translate(s.left, s.top) { this@drawWithContent.drawContent() } }
                pen(path, c.line, 3.dp.toPx())
            },
    ) { ms, limit ->
        val w = limit.maxWidth; val h = limit.maxHeight; val f = fold.part; val head = (full - fold.at).roundToInt(); val lap = 11.dp.roundToPx()
        val body = ms[0].measure(Constraints.fixed(w, (h - head + lap).coerceAtLeast(0))); val sky = ms[1].measure(Constraints.fixed(w, h))
        val arrow = ms[2].measure(Constraints()); val name = ms[3].measure(Constraints(maxWidth = (w * 0.7f).roundToInt()))
        layout(w, h) {
            body.place(0, head - lap); sky.place(0, 0)
            val bar = top.toPx() + 31.dp.toPx(); val z = mix(1f, 0.74f, f)
            arrow.place(13.dp.roundToPx(), mix(top.toPx() + 10.dp.toPx(), bar - arrow.height / 2f, f).roundToInt())
            name.placeWithLayer(mix(15.dp.toPx(), 15.dp.toPx() + arrow.width + 7.dp.toPx(), f).roundToInt(), mix(head - name.height - 16.dp.toPx(), bar - name.height * z / 2, f).roundToInt()) { scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0f, 0f) }
        }
    }
}

/**
 * 상태 막대 뒤: 화면을 올려 내용이 지나가도 시계와 겹치지 않게 덮음. 파란 판이 남아 있으면 판 색으로, 지나갔으면 바탕색으로.
 * [moved] = 올린 만큼(px), [edge] = 지금 파란 판의 아래 끝(px)
 */
@Composable
internal fun TopStrip(high: Dp, moved: () -> Int, edge: () -> Float) {
    val c = press; val back = MaterialTheme.colorScheme.background; val grain = LocalArt.current.picture("press_grain")
    Canvas(Modifier.fillMaxWidth().height(high)) {
        val up = moved(); if (up <= 0) return@Canvas
        val y = edge().coerceIn(0f, size.height)
        if (y < size.height) drawRect(back, Offset(0f, y), Size(size.width, size.height - y))
        if (y > 0) clipRect(bottom = y) { drawRect(c.sheet); val tile = 256 * density; translate(top = -(up % tile)) { clipRect(bottom = size.height + tile) { grain(grain, Size(size.width, size.height + tile)) } } }
        if (y < size.height) drawLine(c.line, Offset(0f, y), Offset(size.width, y), 2.8.dp.toPx())
    }
}

/** 링크를 붙여넣는 막대. 비어 있으면 단추가 [붙여넣기] */
@Composable
internal fun LinkBar(text: String, onText: (String) -> Unit, onGo: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme; val touch = remember { MutableInteractionSource() }
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).inkBox(5).padding(start = 15.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(PressIcons.Link, contentDescription = null, tint = c.onBackground, modifier = Modifier.size(23.dp))
        Box(Modifier.weight(1f).padding(horizontal = 11.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text("링크를 넣으세요", style = MaterialTheme.typography.bodyLarge, fontSize = 15.sp, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { })
            androidx.compose.foundation.text.BasicTextField(
                text, onText, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onBackground, fontSize = 15.sp), cursorBrush = SolidColor(c.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, imeAction = androidx.compose.ui.text.input.ImeAction.Go),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { onGo() }),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { contentDescription = "받을 링크" },
            )
        }
        Box(
            Modifier.clickable(touch, indication = null, role = Role.Button, onClick = onGo).padding(vertical = 2.dp).heightIn(min = 44.dp).inkBox(9, press.action, width = 2.4.dp, slip = slipOf(touch)).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Text(if (text.isBlank()) "붙여넣기" else "받기", style = MaterialTheme.typography.labelLarge, fontSize = 15.sp, color = PressColors.onInk, maxLines = 1) }
    }
}

@Composable
internal fun SectionHead(title: String, more: String, onMore: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontSize = 21.sp, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f).semantics { heading() })
    Text(more, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable(role = Role.Button, onClick = onMore).padding(horizontal = 12.dp, vertical = 14.dp))
}
