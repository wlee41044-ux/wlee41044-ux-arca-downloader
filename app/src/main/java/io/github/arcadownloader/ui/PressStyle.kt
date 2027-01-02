package io.github.arcadownloader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.currentCompositeKeyHash
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 인쇄물의 색. 밤(어두운 화면)에는 같은 인쇄물을 어두운 방에서 보는 느낌으로 */
internal class PressColors(
    /** 작업 칸이 놓인 파란 잉크 판 */ val sheet: Color,
    /** 칸·상자의 선 */ val line: Color,
    /** 그림이 찍힌 종이 */ val paper: Color,
    /** 글 상자 */ val box: Color,
    /** 으뜸 단추 */ val action: Color,
    /** 손봐야 할 것 */ val alert: Color,
    /** 줄 사이 가는 선 */ val hair: Color,
    /** 아이콘 뒤 색종이의 진하기 */ val scrap: Float,
) {
    companion object {
        val day = PressColors(Inks.blue, Inks.line, Color.White, Color.White, Inks.pink, Color(0xFFCE1F62), Color(0xFFE4E0F0), 0.30f)
        val night = PressColors(Color(0xFF23348F), Color(0xFF0C0820), Color(0xFFE8E4F5), Color(0xFF2A2354), Color(0xFFFF6B9D), Color(0xFFFF86AE), Color(0xFF342C5E), 0.38f)
        /** 분홍·노랑 위의 글자 */
        val onInk = Color(0xFF24155C)
    }
}

internal object Press {
    val light = lightColorScheme(
        primary = Inks.blue, onPrimary = Color.White, primaryContainer = Color(0xFFDDE6FC), onPrimaryContainer = Color(0xFF1B2F7A),
        secondary = Color(0xFF55498A), onSecondary = Color.White, secondaryContainer = Color(0xFFFFE9F1), onSecondaryContainer = Inks.line,
        tertiary = Color(0xFFB3164F), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFF0B3), onTertiaryContainer = Inks.line,
        background = Color.White, onBackground = Inks.line, surface = Color.White, onSurface = Inks.line,
        surfaceVariant = Color(0xFFF1EFF9), onSurfaceVariant = Color(0xFF5B5284), outline = Color(0xFF7B72A3), outlineVariant = Color(0xFFE4E0F0),
        error = Color(0xFFC81E4A), surfaceTint = Color.White, inverseSurface = Inks.line, inverseOnSurface = Color.White,
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8F7FC), surfaceContainer = Color(0xFFF5F3FB),
        surfaceContainerHigh = Color.White, surfaceBright = Color.White, surfaceDim = Color(0xFFE8E5F2),
        // surfaceVariant 와 똑같으면 카드 안 글자가 흐린 색이 되어서 조금 다르게
        surfaceContainerHighest = Color(0xFFF2F0FA),
    )
    val dark = darkColorScheme(
        primary = Color(0xFF8FB0FF), onPrimary = Color(0xFF111A4A), primaryContainer = Color(0xFF2B3A7E), onPrimaryContainer = Color(0xFFDCE5FF),
        secondary = Color(0xFFC4B9F0), onSecondary = Color(0xFF241A57), secondaryContainer = Color(0xFF3E2450), onSecondaryContainer = Color(0xFFFFE3EE),
        tertiary = Color(0xFFFFDC3C), onTertiary = Color(0xFF2B1B6B), tertiaryContainer = Color(0xFF453A2B), onTertiaryContainer = Color(0xFFFFF0B3),
        background = Color(0xFF151029), onBackground = Color(0xFFF3EFFF), surface = Color(0xFF151029), onSurface = Color(0xFFF3EFFF),
        surfaceVariant = Color(0xFF221B42), onSurfaceVariant = Color(0xFFB3A9DC), outline = Color(0xFF857BB3), outlineVariant = Color(0xFF342C5E),
        error = Color(0xFFFF7D97), onError = Color(0xFF3D0516), surfaceTint = Color(0xFF151029), inverseSurface = Color(0xFFF3EFFF), inverseOnSurface = Color(0xFF241A57),
        surfaceContainerLowest = Color(0xFF0F0B1F), surfaceContainerLow = Color(0xFF1B1536), surfaceContainer = Color(0xFF1E183A),
        surfaceContainerHigh = Color(0xFF2A2354), surfaceContainerHighest = Color(0xFF231C45), surfaceBright = Color(0xFF392F6B), surfaceDim = Color(0xFF151029),
    )
}

/** 지금 어두운 화면인지 */
internal val nightLook @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f

internal val press @Composable get() = if (nightLook) PressColors.night else PressColors.day

/** 이 그림체 안인지. 같은 창을 독서실에서 열면 그쪽 모습(보통 단추) 그대로 */
internal val LocalPress = staticCompositionLocalOf { false }

/** [font] = 본문, [title] = 큰 제목 */
@Composable
internal fun PressTheme(font: FontFamily, title: FontFamily, dark: Boolean = isSystemInDarkTheme(), wrap: LineBreak = LineBreak.Simple, content: @Composable () -> Unit) {
    val type = remember(font, title, wrap) {
        val d = Typography()
        fun TextStyle.f(w: FontWeight, tight: Float = -0.01f) = copy(fontFamily = font, fontWeight = w, letterSpacing = (tight * fontSize.value).sp, lineBreak = wrap)
        fun TextStyle.big() = copy(fontFamily = title, fontWeight = FontWeight.Normal, letterSpacing = 0.sp, lineBreak = wrap)
        Typography(
            d.displayLarge.big(), d.displayMedium.big(), d.displaySmall.big(), d.headlineLarge.big(), d.headlineMedium.big(), d.headlineSmall.big(), d.titleLarge.big(),
            d.titleMedium.f(FontWeight.ExtraBold, -0.02f), d.titleSmall.f(FontWeight.ExtraBold, -0.02f),
            d.bodyLarge.f(FontWeight.Medium), d.bodyMedium.f(FontWeight.Medium), d.bodySmall.f(FontWeight.Medium),
            d.labelLarge.f(FontWeight.ExtraBold), d.labelMedium.f(FontWeight.SemiBold), d.labelSmall.f(FontWeight.SemiBold),
        )
    }
    MaterialTheme(
        colorScheme = if (dark) Press.dark else Press.light, typography = type,
        shapes = Shapes(RoundedCornerShape(3.dp), RoundedCornerShape(4.dp), RoundedCornerShape(5.dp), RoundedCornerShape(6.dp), RoundedCornerShape(8.dp)),
    ) { CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, LocalPress provides true, content = content) }
}

/** 좁은 칸 안의 글자: 폰 글씨를 크게 해도 칸에서 잘리지 않을 만큼만 커짐 */
@Composable
internal fun cardText(size: Float) = (size / maxOf(1f, LocalDensity.current.fontScale / 1.08f)).sp

/** 파란 판 위의 큰 제목: 분홍 판이 살짝 어긋나게 찍힌 듯 */
@Composable
internal fun printedTitle(size: Float = 30f) = MaterialTheme.typography.headlineMedium.copy(
    fontSize = size.sp, lineHeight = (size * 1.2f).sp, color = Color.White, shadow = with(LocalDensity.current) { Shadow(Inks.pink, Offset(1.9.dp.toPx(), 1.7.dp.toPx()), 0f) },
)

// ---- 손으로 그은 네모 ----

/** 늘 같은 자리에 같은 값이 나오는 -1 ~ 1 */
internal fun wobble(seed: Int, i: Int): Float { val x = sin(seed * 12.9898 + i * 78.233) * 43758.5453; return ((x - kotlin.math.floor(x)) * 2 - 1).toFloat() }

/** 네 점(왼위·오위·오아·왼아)을 잇는 칸. 자로 댄 듯 곧지 않게 변이 [bow] 만큼 휨 */
internal fun Path.quad(q: FloatArray, seed: Int, bow: Float) {
    moveTo(q[0], q[1])
    for (i in 0..3) {
        val x0 = q[i * 2]; val y0 = q[i * 2 + 1]; val x1 = q[(i * 2 + 2) % 8]; val y1 = q[(i * 2 + 3) % 8]; val b = wobble(seed, 20 + i) * bow
        val long = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0)).coerceAtLeast(1f)
        quadraticBezierTo((x0 + x1) / 2 - (y1 - y0) / long * b, (y0 + y1) / 2 + (x1 - x0) / long * b, x1, y1)
    }
    close()
}

/** 귀퉁이가 안쪽으로 조금씩 어긋난 네모의 네 점 */
internal fun corners(size: Size, seed: Int, loose: Float): FloatArray {
    fun j(i: Int) = (wobble(seed, i) + 1) / 2 * loose
    return floatArrayOf(j(0), j(1), size.width - j(2), j(3), size.width - j(4), size.height - j(5), j(6), size.height - j(7))
}

/** 손으로 자른 듯한 네모 */
internal class Cut(private val seed: Int, private val loose: Dp = 2.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) { Outline.Generic(Path().apply { quad(corners(size, seed, loose.toPx()), seed, 0.8.dp.toPx()) }) }
}

/** 펜으로 그은 선: 오른쪽·아래가 조금 더 굵음 */
internal fun DrawScope.pen(path: Path, color: Color, width: Float) {
    val st = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path, color, style = st)
    translate(width * 0.26f, width * 0.32f) { drawPath(path, color, style = st) }
}

/** 잉크 선을 두른 종이 상자. [slip] 만큼 색이 선에서 어긋남 (누를 때) */
@Composable
internal fun Modifier.inkBox(seed: Int, fill: Color = press.box, line: Color = press.line, width: Dp = 2.8.dp, loose: Dp = 2.dp, slip: () -> Float = { 0f }): Modifier {
    val under = press.box
    return drawWithCache {
        val p = Path().apply { quad(corners(size, seed, loose.toPx()), seed, 0.9.dp.toPx()) }; val w = width.toPx()
        onDrawBehind {
            val s = slip()
            if (s != 0f) { drawPath(p, under); translate(-3.4.dp.toPx() * s, 2.6.dp.toPx() * s) { drawPath(p, fill) } } else drawPath(p, fill)
            pen(p, line, w)
        }
    }
}

/** 누르면 잉크 판이 어긋났다가(1) 떼면 제자리로(0) 튕겨 돌아옴 */
@Composable
internal fun slipOf(touch: InteractionSource): () -> Float {
    val a = remember { Animatable(0f) }
    LaunchedEffect(touch) { touch.interactions.collect { if (it is PressInteraction.Press) a.animateTo(1f, tween(60)) else if (it is PressInteraction.Release || it is PressInteraction.Cancel) a.animateTo(0f, spring(0.38f, 520f)) } }
    return { a.value }
}

// ---- 단추·막대 ----

@Composable
private fun InkPressable(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, fill: Color, ink: Color, line: Color, content: @Composable RowScope.() -> Unit) {
    val touch = remember { MutableInteractionSource() }; val seed = currentCompositeKeyHash; val off = MaterialTheme.colorScheme
    Row(
        modifier.heightIn(min = 50.dp).inkBox(seed, if (enabled) fill else off.surfaceVariant, if (enabled) line else off.outlineVariant, slip = slipOf(touch))
            .clickable(touch, indication = null, enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (enabled) ink else off.onSurfaceVariant.copy(alpha = 0.72f)) { ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, textAlign = TextAlign.Center)) { content() } }
    }
}

/** 으뜸 단추 (분홍) */
@Composable
internal fun InkButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    if (LocalPress.current) InkPressable(onClick, modifier, enabled, press.action, PressColors.onInk, press.line, content) else Button(onClick, modifier, enabled, content = content)

/** 버금 단추 (종이 색) */
@Composable
internal fun InkOutlined(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    if (LocalPress.current) InkPressable(onClick, modifier, enabled, press.box, MaterialTheme.colorScheme.onBackground, thinLine, content) else OutlinedButton(onClick, modifier, enabled, content = content)

/** 바탕 위에 바로 그은 선: 밤에는 남색이 안 보여서 밝게 */
private val thinLine @Composable get() = if (nightLook) MaterialTheme.colorScheme.onSurfaceVariant else press.line

/** 고르는 칩: 고르면 노란 잉크가 찍힘 */
@Composable
internal fun InkChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) {
    if (!LocalPress.current) return FilterChip(selected, onClick, label, modifier)
    val touch = remember { MutableInteractionSource() }; val t by animateFloatAsState(if (selected) 1f else 0f, tween(160), label = "찍힘"); val c = MaterialTheme.colorScheme
    Row(
        modifier.semantics { this.selected = selected }.clickable(touch, indication = null, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp).heightIn(min = 40.dp)
            .inkBox(currentCompositeKeyHash, lerp(press.box, Inks.yellow, t), if (selected) press.line else thinLine.copy(alpha = 0.62f), width = if (selected) 2.4.dp else 1.6.dp, slip = slipOf(touch)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { CompositionLocalProvider(LocalContentColor provides if (selected) PressColors.onInk else c.onBackground) { ProvideTextStyle(if (selected) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) { label() } } }
}

/** 켜고 끄기: 켜면 파란 잉크가 찍히고 네모가 오른쪽으로 */
@Composable
internal fun InkSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    if (!LocalPress.current) return Switch(checked, onCheckedChange, modifier)
    val t by animateFloatAsState(if (checked) 1f else 0f, spring(0.55f, 500f), label = "켜짐"); val c = press; val line = thinLine; val off = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier.size(60.dp, 48.dp).toggleable(checked, remember { MutableInteractionSource() }, indication = null, role = Role.Switch, onValueChange = onCheckedChange)) {
        val h = 30.dp.toPx(); val w = 54.dp.toPx(); val g = 4.5.dp.toPx(); val k = h - g * 2
        translate((size.width - w) / 2, (size.height - h) / 2) {
            val p = Path().apply { quad(corners(Size(w, h), 5, 2.dp.toPx()), 5, 0.7.dp.toPx()) }
            drawPath(p, lerp(off, Inks.blue, t.coerceIn(0f, 1f))); pen(p, line, 2.2.dp.toPx())
            translate(g + (w - g * 2 - k) * t, g) { val q = Path().apply { quad(corners(Size(k, k), 9, 1.5.dp.toPx()), 9, 0.5.dp.toPx()) }; drawPath(q, Color.White); pen(q, c.line, 2.dp.toPx()) }
        }
    }
}

/** 기다리는 중: 잉크 세 방울이 돌며 겹쳐짐 */
@Composable
internal fun InkSpinner(modifier: Modifier = Modifier) {
    if (!LocalPress.current) return CircularProgressIndicator(modifier)
    val turn by rememberInfiniteTransition(label = "도는 중").animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "도는 중"); val night = nightLook
    Canvas(modifier.size(30.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val r = size.minDimension * 0.27f
        listOf(Inks.blue, Inks.pink, Inks.yellow).forEachIndexed { i, ink ->
            val a = (turn + i / 3f) * 2 * PI; val out = size.minDimension * (0.16f + 0.07f * sin(turn * 2 * PI).toFloat())
            drawCircle(ink, r, Offset(center.x + out * cos(a).toFloat(), center.y + out * sin(a).toFloat()), blendMode = if (night) BlendMode.Screen else BlendMode.Multiply)
        }
    }
}

/** 얼마나 됐는지: 잉크가 왼쪽부터 차고, 끝은 망점으로 옅어짐. 모르면(음수) 망점이 지나감 */
@Composable
internal fun CardProgress(progress: Float, modifier: Modifier = Modifier) {
    if (!LocalPress.current) return if (progress < 0) LinearProgressIndicator(modifier) else LinearProgressIndicator({ progress }, modifier)
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), tween(450), label = "진행")
    val run = if (progress < 0) rememberInfiniteTransition(label = "모름").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart), label = "지나감") else null
    val ink = MaterialTheme.colorScheme.primary; val line = thinLine; val paper = press.box
    Canvas(modifier.size(width = 40.dp, height = 14.dp).semantics { progressBarRangeInfo = if (progress < 0) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f) }) {
        val path = Path().apply { quad(corners(size, 3, 1.dp.toPx()), 3, 0.5.dp.toPx()) }
        clipPath(path) { drawRect(paper); val r = run; if (r == null) dots(ink) { x -> (p * (size.width + FADE.toPx()) - x) / FADE.toPx() } else dots(ink) { x -> 0.55f * (sin((x / (70.dp.toPx()) - r.value * 2) * PI).toFloat() + 0.25f) } }
        pen(path, line, 2.dp.toPx())
    }
}

private val FADE = 46.dp

/** 가로 자리마다 정한 진하기([tone] 0~1)로 망점을 찍음 */
internal fun DrawScope.dots(ink: Color, pitch: Float = 4.6.dp.toPx(), tone: (Float) -> Float) {
    val step = pitch * 0.7071f
    for (i in 0..ceil(size.width / step).toInt()) {
        val x = i * step; val t = tone(x)
        if (t >= 1f) { drawRect(ink, Offset(x - step / 2, 0f), Size(step + 0.5f, size.height)); continue }
        if (t <= 0.02f) continue
        // 넓이가 진하기에 맞는 둥근 점
        val r = pitch * sqrt(t / PI.toFloat()); var y = if (i % 2 == 0) 0f else step
        while (y < size.height + r) { drawCircle(ink, r, Offset(x, y)); y += step * 2 }
    }
}

// ---- 선 그림 (24×24) ----

internal object PressIcons {
    private fun icon(name: String, d: String, line: Float): Lazy<ImageVector> = lazy {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(PathParser().parsePathString(d).toNodes(), stroke = SolidColor(Color.Black), strokeLineWidth = line, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }.build()
    }
    val Link by icon("링크", "M10 14a4.5 4.5 0 0 0 6.4 0l3-3A4.5 4.5 0 0 0 13 4.6l-1 1M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1-1", 2.6f)
    val Down by icon("펼치기", "M5.5 9l6.6 6.4L18.5 8.800", 3.4f)
    val Next by icon("열기", "M9.2 5l6.6 7.1L9 19", 3f)
    val Back by icon("뒤로", "M15.200 4.800L7.800 12.100l7.200 7.100", 3.2f)
    val Trash by icon("지우기", "M4.500 7.200L19.700 6.800M9.300 6.800l.5-2.700 4.500-.1.6 2.600M6.300 7.300l1 12.500 9.500.2 1-12.900M10.200 10.800l.3 5.700M13.900 10.700l-.2 5.800", 2.1f)
}
