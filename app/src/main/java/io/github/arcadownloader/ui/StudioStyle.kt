package io.github.arcadownloader.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 기능마다 다른 색: 연한 바탕 + 같은 계열의 진한 그림 (어두운 화면에서는 거꾸로) */
internal enum class Tone(private val tile: Long, private val ink: Long, private val tileDark: Long, private val inkDark: Long) {
    LILAC(0xFFE8E2FF, 0xFF4B2FC9, 0xFF2A2640, 0xFFB9A8FF),
    SKY(0xFFDCEAFF, 0xFF1D50BE, 0xFF1E2B42, 0xFF8FBEFF),
    HONEY(0xFFFFE9B2, 0xFF5F2F29, 0xFF3A3020, 0xFFFFD777),
    PINK(0xFFFFE0EC, 0xFFA81C5F, 0xFF3C2231, 0xFFFF9AC4),
    MINT(0xFFDAF3E2, 0xFF146B41, 0xFF1D3528, 0xFF82E3A9),
    AQUA(0xFFD6F1F6, 0xFF0A5F70, 0xFF1B3338, 0xFF7BDCEC),
    CORAL(0xFFFFE3D4, 0xFFA53D13, 0xFF3D2A20, 0xFFFFAC85),
    ;
    fun tile(dark: Boolean) = Color(if (dark) tileDark else tile)
    fun ink(dark: Boolean) = Color(if (dark) inkDark else ink)
}

internal object Studio {
    val blue = Color(0xFF2D5BD7)
    val light = lightColorScheme(
        primary = blue, onPrimary = Color.White, primaryContainer = Color(0xFFE3EAFB), onPrimaryContainer = Color(0xFF16357F),
        secondary = Color(0xFF4A5470), onSecondary = Color.White, secondaryContainer = Color(0xFFE3EAFB), onSecondaryContainer = Color(0xFF16357F),
        tertiary = Color(0xFFA53D13), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFE3D4), onTertiaryContainer = Color(0xFF5E230B),
        background = Color.White, onBackground = Color(0xFF15161A), surface = Color.White, onSurface = Color(0xFF15161A),
        surfaceVariant = Color(0xFFF3F4F7), onSurfaceVariant = Color(0xFF636672), outline = Color(0xFF8A8D99), outlineVariant = Color(0xFFE4E6EC),
        error = Color(0xFFD5402B), surfaceTint = Color.White, inverseSurface = Color(0xFF26282D), inverseOnSurface = Color(0xFFF4F5F7),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F8FA), surfaceContainer = Color(0xFFF5F6F9),
        surfaceContainerHigh = Color.White, surfaceBright = Color.White, surfaceDim = Color(0xFFE6E8EE),
        // surfaceVariant 와 똑같으면 카드 안 글자가 흐린 색이 되어서 조금 다르게
        surfaceContainerHighest = Color(0xFFF4F5F8),
    )
    val dark = darkColorScheme(
        primary = Color(0xFF8DB0FF), onPrimary = Color(0xFF0E1D45), primaryContainer = Color(0xFF26345A), onPrimaryContainer = Color(0xFFD5E0FF),
        secondary = Color(0xFFB9C3DD), onSecondary = Color(0xFF1B2338), secondaryContainer = Color(0xFF26345A), onSecondaryContainer = Color(0xFFD5E0FF),
        tertiary = Color(0xFFFFAC85), onTertiary = Color(0xFF45200E), tertiaryContainer = Color(0xFF3D2A20), onTertiaryContainer = Color(0xFFFFD9C7),
        background = Color(0xFF121316), onBackground = Color(0xFFF4F5F7), surface = Color(0xFF121316), onSurface = Color(0xFFF4F5F7),
        surfaceVariant = Color(0xFF1F2125), onSurfaceVariant = Color(0xFFA3A6B1), outline = Color(0xFF7C808C), outlineVariant = Color(0xFF2C2F35),
        error = Color(0xFFFF7A66), onError = Color(0xFF3D0B03), surfaceTint = Color(0xFF121316), inverseSurface = Color(0xFFF4F5F7), inverseOnSurface = Color(0xFF15161A),
        surfaceContainerLowest = Color(0xFF0D0E10), surfaceContainerLow = Color(0xFF191B1F), surfaceContainer = Color(0xFF1C1E22),
        surfaceContainerHigh = Color(0xFF26282D), surfaceContainerHighest = Color(0xFF202227), surfaceBright = Color(0xFF34373D), surfaceDim = Color(0xFF121316),
    )
}

/** 지금 어두운 화면인지 */
internal val nightLook @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** 떠 있는 작은 카드의 바탕 */
internal val floatCard @Composable get() = if (nightLook) Color(0xFF282A30) else Color.White

@Composable
internal fun StudioTheme(font: FontFamily, dark: Boolean = isSystemInDarkTheme(), wrap: LineBreak = LineBreak.Simple, content: @Composable () -> Unit) {
    val type = remember(font, wrap) {
        val d = Typography()
        fun TextStyle.f(w: FontWeight, tight: Float = -0.01f) = copy(fontFamily = font, fontWeight = w, letterSpacing = (tight * fontSize.value).sp, lineBreak = wrap)
        Typography(
            d.displayLarge.f(FontWeight.ExtraBold, -0.03f), d.displayMedium.f(FontWeight.ExtraBold, -0.03f), d.displaySmall.f(FontWeight.ExtraBold, -0.03f),
            d.headlineLarge.f(FontWeight.ExtraBold, -0.03f), d.headlineMedium.f(FontWeight.ExtraBold, -0.03f), d.headlineSmall.f(FontWeight.ExtraBold, -0.03f),
            d.titleLarge.f(FontWeight.ExtraBold, -0.03f), d.titleMedium.f(FontWeight.SemiBold, -0.02f), d.titleSmall.f(FontWeight.SemiBold, -0.02f),
            d.bodyLarge.f(FontWeight.Medium), d.bodyMedium.f(FontWeight.Medium), d.bodySmall.f(FontWeight.Medium),
            d.labelLarge.f(FontWeight.SemiBold), d.labelMedium.f(FontWeight.SemiBold), d.labelSmall.f(FontWeight.SemiBold),
        )
    }
    MaterialTheme(
        colorScheme = if (dark) Studio.dark else Studio.light, typography = type,
        shapes = Shapes(RoundedCornerShape(10.dp), RoundedCornerShape(12.dp), RoundedCornerShape(18.dp), RoundedCornerShape(24.dp), RoundedCornerShape(28.dp)),
    ) { CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content) }
}

/** 좁은 칸 안의 글자: 폰 글씨를 크게 해도 칸에서 잘리지 않을 만큼만 커짐 */
@Composable
internal fun cardText(size: Float) = (size / maxOf(1f, LocalDensity.current.fontScale / 1.08f)).sp

// ---- 아이콘 ----

/** 그림 한 겹. [cut] = 바탕색으로 파냄, [line] = 테두리 굵기(보통 바탕색, [lineInk] 면 그림 색), [turn] = 각도·중심 */
internal class Ink(d: String, val cut: Boolean = false, val fill: Boolean = true, val alpha: Float = 1f, val line: Float = 0f, val lineInk: Boolean = false, val turn: FloatArray? = null) {
    val path: Path by lazy { PathParser().parsePathString(d).toPath() }
}

/** 지금 자리에서 [size] 크기로 */
internal fun DrawScope.glyph(g: Glyph, ink: Color, tile: Color, at: Offset, size: Float) {
    val k = size / 48f
    withTransform({ translate(at.x, at.y); scale(k, k, Offset.Zero) }) {
        for (i in g.inks) withTransform({ i.turn?.let { rotate(it[0], Offset(it[1], it[2])) } }) {
            if (i.fill) drawPath(i.path, if (i.cut) tile else ink, i.alpha)
            if (i.line > 0) drawPath(i.path, if (i.lineInk) ink else tile, i.alpha, Stroke(i.line, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** 색 칸 안에 든 아이콘 */
@Composable
internal fun GlyphTile(g: Glyph, tone: Tone, size: Dp, modifier: Modifier = Modifier, corner: Dp = size * 0.32f) {
    val dark = nightLook
    Canvas(modifier.size(size)) {
        drawRoundRect(tone.tile(dark), cornerRadius = CornerRadius(corner.toPx()))
        val s = this.size.width * 0.58f; val o = (this.size.width - s) / 2
        glyph(g, tone.ink(dark), tone.tile(dark), Offset(o, o), s)
    }
}

/** 얼마나 됐는지 보이는 동그라미. 모르면(음수) 살짝만 채움 */
@Composable
internal fun ProgressRing(progress: Float, size: Dp, label: @Composable () -> Unit = {}) {
    val p by animateFloatAsState(if (progress < 0) 0.12f else progress.coerceIn(0f, 1f), label = "진행")
    val c = MaterialTheme.colorScheme.primary; val rail = MaterialTheme.colorScheme.primaryContainer
    Box(
        Modifier.size(size).drawBehind {
            val w = this.size.width * 0.115f; val st = Stroke(w, cap = StrokeCap.Round); val o = Offset(w / 2, w / 2); val s = Size(this.size.width - w, this.size.height - w)
            drawArc(rail, 0f, 360f, false, o, s, style = st)
            drawArc(c, -90f, 360 * p, false, o, s, style = st)
        },
        contentAlignment = Alignment.Center,
    ) { label() }
}

/** 가는 진행 막대. 모르면(음수) 살짝만 채움 */
@Composable
internal fun CardProgress(progress: Float, modifier: Modifier = Modifier) {
    val p by animateFloatAsState(if (progress < 0) 0.15f else progress.coerceIn(0f, 1f), label = "진행")
    val c = MaterialTheme.colorScheme.primary; val rail = MaterialTheme.colorScheme.primaryContainer
    Canvas(modifier.size(width = 40.dp, height = 6.dp).clip(RoundedCornerShape(3.dp))) { drawRect(rail); drawRect(c, size = Size(size.width * p, size.height)) }
}

/** 선·탭 그림 (24×24) */
internal object StudioIcons {
    private fun icon(name: String, d: String, line: Float = 0f, evenOdd: Boolean = false, dy: Float = 0f): Lazy<ImageVector> = lazy {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addGroup(translationY = dy)
            addPath(
                PathParser().parsePathString(d).toNodes(), fill = if (line == 0f) SolidColor(Color.Black) else null, stroke = if (line > 0) SolidColor(Color.Black) else null,
                strokeLineWidth = line, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                pathFillType = if (evenOdd) androidx.compose.ui.graphics.PathFillType.EvenOdd else androidx.compose.ui.graphics.PathFillType.NonZero,
            )
            clearGroup()
        }.build()
    }
    val Pencil by icon("작업실", "M4 16.8V20h3.2L17.3 9.9l-3.2-3.2zM20 7.2a1.2 1.2 0 0 0 0-1.7L18.5 4a1.2 1.2 0 0 0-1.7 0l-1.5 1.5 3.2 3.2z")
    val Book by icon("독서실", "M12 6.8C10.2 5.3 7.7 4.8 4.6 5A1.1 1.1 0 0 0 3.5 6.1v11.2c0 .6.5 1.1 1.1 1.1 2.8-.1 5 .3 6.6 1.7V7.6zM12.8 7.6v12.5c1.6-1.4 3.8-1.8 6.6-1.7.6 0 1.1-.5 1.1-1.1V6.1A1.1 1.1 0 0 0 19.4 5c-3.1-.2-5.6.3-7.4 1.8z")
    val Gear by icon("설정", "M10.3 3.4a1 1 0 0 1 1-.8h1.4a1 1 0 0 1 1 .8l.3 1.7c.5.2 1 .5 1.5.8l1.6-.6a1 1 0 0 1 1.2.4l.7 1.2a1 1 0 0 1-.2 1.3l-1.3 1.1a7 7 0 0 1 0 1.7l1.3 1.1a1 1 0 0 1 .2 1.3l-.7 1.2a1 1 0 0 1-1.2.4l-1.6-.6c-.5.3-1 .6-1.5.8l-.3 1.7a1 1 0 0 1-1 .8h-1.4a1 1 0 0 1-1-.8l-.3-1.7c-.5-.2-1-.5-1.5-.8l-1.6.6a1 1 0 0 1-1.2-.4L5 13.4a1 1 0 0 1 .2-1.3l1.3-1.1a7 7 0 0 1 0-1.7L5.2 8.2A1 1 0 0 1 5 6.9l.7-1.2a1 1 0 0 1 1.2-.4l1.6.6c.5-.3 1-.6 1.5-.8zM12 13.2a2.9 2.9 0 1 0 0-5.8 2.9 2.9 0 0 0 0 5.8z", evenOdd = true, dy = 1.7f)
    val Link by icon("링크", "M10 14a4.5 4.5 0 0 0 6.4 0l3-3A4.5 4.5 0 0 0 13 4.6l-1 1M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1-1", 2.2f)
    val Down by icon("펼치기", "M6 9l6 6 6-6", 2.6f)
    val Next by icon("열기", "M9 5l7 7-7 7", 2.4f)
    val Back by icon("뒤로", "M15 5l-7 7 7 7", 2.4f)
    val Check by icon("끝", "M6 12.5l4 4L18.5 8", 3f)
}
