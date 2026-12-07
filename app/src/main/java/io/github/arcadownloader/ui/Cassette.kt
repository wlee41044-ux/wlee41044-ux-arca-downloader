package io.github.arcadownloader.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import kotlin.math.abs

/**
 * 카세트테이프 그림 (영상 글을 서재에 꽂을 때). 실제 카세트(100×64mm) 비율과 배치:
 * 몸통 + 나사 5개, 위쪽 라벨(제목), 가운데 띠와 창, 창 안에 릴 두 개, 아래 사다리꼴 부분과 구멍.
 */
object Cassette {
    const val ASPECT = 100f / 64f

    /** 창 (몸통 비율): 왼쪽, 위, 오른쪽, 아래. 영상 재생 화면이 여기서 커져 나옴 */
    const val WIN_L = 0.27f
    const val WIN_T = 0.36f
    const val WIN_R = 0.73f
    const val WIN_B = 0.60f

    /** 릴 중심 */
    const val REEL_Y = 0.48f
    const val REEL_LX = 0.355f
    const val REEL_RX = 0.645f

    private val BODIES = listOf(
        Color(0xFF2A2A2D), // 검정
        Color(0xFFE9E6DF), // 흰색
        Color(0xFF8E959C), // 투명 회색
        Color(0xFFB43C3C), // 빨강
        Color(0xFF2F5C88), // 파랑
    )
    private val STRIPES = listOf(Color(0xFFE5733A), Color(0xFF3B8C7A), Color(0xFFD9A62E), Color(0xFF5E6AD2), Color(0xFFCC4B6C))

    fun body(seed: Long) = BODIES[abs(seed.toInt()) % BODIES.size]
    fun stripe(seed: Long) = STRIPES[abs((seed / 3).toInt()) % STRIPES.size]
}

/** 릴이 도는 각도 (spinning=false 면 멈춤) */
@Composable
fun rememberReelSpin(spinning: Boolean): State<Float> {
    if (!spinning) return remember { mutableFloatStateOf(0f) }
    val t = rememberInfiniteTransition(label = "reel")
    return t.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "spin")
}

/**
 * 카세트테이프. [spin] 은 릴 각도, [wound] 는 왼쪽 릴에 감긴 정도(0~1, 오른쪽은 반대로).
 */
@Composable
fun CassetteArt(
    title: String,
    seed: Long,
    modifier: Modifier = Modifier,
    spin: Float = 0f,
    wound: Float = 0.65f,
    titleSize: TextUnit = 7.sp,
    /** 영상 썸네일 (라벨 가운데 띠에 인쇄된 그림처럼) */
    thumb: String? = null,
) {
    val body = Cassette.body(seed)
    val stripe = Cassette.stripe(seed)
    BoxWithConstraints(modifier.aspectRatio(Cassette.ASPECT)) {
        val w = maxWidth
        val h = maxHeight
        Canvas(Modifier.fillMaxSize()) { drawCassette(body, stripe) }
        if (thumb != null) {
            AsyncImage(
                model = java.io.File(thumb), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.offset(x = w * 0.065f, y = h * 0.33f).size(w * 0.87f, h * 0.30f),
            )
        }
        Canvas(Modifier.fillMaxSize()) { drawWindow(spin, wound) }
        // 라벨에 쓴 제목 (위쪽 흰 부분)
        Box(
            Modifier.offset(x = w * 0.10f, y = h * 0.085f).size(w * 0.80f, h * 0.22f),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                title, color = Color(0xFF2B2622), fontSize = titleSize, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = titleSize * 1.1f,
            )
        }
    }
}

private fun DrawScope.drawCassette(body: Color, stripe: Color) {
    val w = size.width
    val h = size.height
    val r = w * 0.035f
    val dark = body.copy(red = body.red * 0.7f, green = body.green * 0.7f, blue = body.blue * 0.7f)

    // 몸통 + 플라스틱 광택
    drawRoundRect(body, cornerRadius = CornerRadius(r))
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent, Color.Black.copy(alpha = 0.18f))),
        cornerRadius = CornerRadius(r),
    )
    drawRoundRect(
        dark, topLeft = Offset(w * 0.015f, h * 0.02f), size = Size(w * 0.97f, h * 0.96f),
        cornerRadius = CornerRadius(r * 0.8f), style = Stroke(width = w * 0.004f),
    )

    // 라벨: 크림색 종이 + 가운데 색 띠
    val lx = w * 0.065f
    val ly = h * 0.07f
    val lw = w * 0.87f
    val lh = h * 0.62f
    drawRoundRect(Color(0xFFF4EFE3), topLeft = Offset(lx, ly), size = Size(lw, lh), cornerRadius = CornerRadius(w * 0.015f))
    drawRect(stripe, topLeft = Offset(lx, h * 0.33f), size = Size(lw, h * 0.30f))
    drawRect(Color.White.copy(alpha = 0.25f), topLeft = Offset(lx, h * 0.33f), size = Size(lw, h * 0.012f))
    // 글씨 줄
    drawLine(Color(0xFFCBC3B3), Offset(lx + w * 0.04f, h * 0.29f), Offset(lx + lw - w * 0.04f, h * 0.29f), strokeWidth = h * 0.006f)
    // A면 표시
    drawCircle(Color(0xFF2B2622), radius = h * 0.035f, center = Offset(lx + w * 0.045f, h * 0.48f))
    drawCircle(Color(0xFFF4EFE3), radius = h * 0.022f, center = Offset(lx + w * 0.045f, h * 0.48f))

    // 아래 사다리꼴 (테이프가 지나가는 곳)
    val trap = Path().apply {
        moveTo(w * 0.17f, h)
        lineTo(w * 0.23f, h * 0.76f)
        lineTo(w * 0.77f, h * 0.76f)
        lineTo(w * 0.83f, h)
        close()
    }
    drawPath(trap, dark)
    drawPath(trap, Color.Black.copy(alpha = 0.35f), style = Stroke(width = h * 0.008f))
    for (fx in listOf(0.33f, 0.67f)) drawCircle(Color(0xFF0E0C0A), radius = h * 0.032f, center = Offset(w * fx, h * 0.88f))
    for (fx in listOf(0.43f, 0.57f)) {
        drawRect(Color(0xFF0E0C0A), topLeft = Offset(w * fx - h * 0.025f, h * 0.85f), size = Size(h * 0.05f, h * 0.05f))
    }

    // 나사 5개
    val screws = listOf(Offset(0.035f, 0.055f), Offset(0.965f, 0.055f), Offset(0.035f, 0.945f), Offset(0.965f, 0.945f), Offset(0.5f, 0.705f))
    for (s in screws) {
        val c = Offset(w * s.x, h * s.y)
        drawCircle(Color(0xFFBFC3C7), radius = h * 0.022f, center = c)
        drawLine(Color(0xFF6B6F73), Offset(c.x - h * 0.014f, c.y), Offset(c.x + h * 0.014f, c.y), strokeWidth = h * 0.006f)
        drawLine(Color(0xFF6B6F73), Offset(c.x, c.y - h * 0.014f), Offset(c.x, c.y + h * 0.014f), strokeWidth = h * 0.006f)
    }
}

/** 창과 릴 (라벨 그림 위에 그림) */
private fun DrawScope.drawWindow(spin: Float, wound: Float) {
    val w = size.width
    val h = size.height
    // 창 (연기색 투명 플라스틱)
    val wl = w * Cassette.WIN_L
    val wt = h * Cassette.WIN_T
    val ww = w * (Cassette.WIN_R - Cassette.WIN_L)
    val wh = h * (Cassette.WIN_B - Cassette.WIN_T)
    drawRoundRect(Color(0xFF16130F), topLeft = Offset(wl, wt), size = Size(ww, wh), cornerRadius = CornerRadius(h * 0.05f))
    clipRect(wl, wt, wl + ww, wt + wh) {
        // 감긴 테이프 (갈색 원) — 양쪽 합이 일정하게
        val maxR = h * 0.17f
        val minR = h * 0.075f
        val left = minR + (maxR - minR) * wound
        val right = minR + (maxR - minR) * (1f - wound)
        val cy = h * Cassette.REEL_Y
        drawCircle(Color(0xFF4A2E1E), radius = left, center = Offset(w * Cassette.REEL_LX, cy))
        drawCircle(Color(0xFF4A2E1E), radius = right, center = Offset(w * Cassette.REEL_RX, cy))
        // 테이프 줄 (아래쪽으로 이어짐)
        drawLine(Color(0xFF3A2418), Offset(w * Cassette.REEL_LX, cy + left), Offset(w * Cassette.REEL_RX, cy + right), strokeWidth = h * 0.01f)
        for (cx in listOf(w * Cassette.REEL_LX, w * Cassette.REEL_RX)) {
            val hub = h * 0.06f
            drawCircle(Color(0xFFF2F0EB), radius = hub, center = Offset(cx, cy))
            drawCircle(Color(0xFF16130F), radius = hub * 0.55f, center = Offset(cx, cy))
            rotate(spin, pivot = Offset(cx, cy)) {
                for (k in 0 until 6) {
                    rotate(k * 60f, pivot = Offset(cx, cy)) {
                        drawRect(Color(0xFFF2F0EB), topLeft = Offset(cx - hub * 0.09f, cy - hub * 0.55f), size = Size(hub * 0.18f, hub * 0.22f))
                    }
                }
            }
        }
        // 창 유리 반사
        drawRect(
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.16f), Color.Transparent, Color.White.copy(alpha = 0.06f)),
                start = Offset(wl, wt), end = Offset(wl + ww, wt + wh),
            ),
            topLeft = Offset(wl, wt), size = Size(ww, wh),
        )
    }
    drawRoundRect(
        Color.Black.copy(alpha = 0.5f), topLeft = Offset(wl, wt), size = Size(ww, wh),
        cornerRadius = CornerRadius(h * 0.05f), style = Stroke(width = h * 0.008f),
    )
}

/** 카세트테이프 케이스 (세워 둔 앞면: J카드가 보이는 투명 플라스틱 집) */
object CassetteCase {
    /** 실제 케이스 앞면(약 70×109mm) */
    const val ASPECT = 70f / 109f
    /** 왼쪽 경첩 부분 폭 */
    const val HINGE = 0.075f
}

/**
 * 카세트 케이스. 안쪽 J카드에 영상 썸네일(없으면 색 + 제목)이 인쇄돼 있고,
 * 아래 띠에 제목, 왼쪽에 경첩, 위에 플라스틱 반사.
 */
@Composable
fun CassetteCaseArt(
    title: String,
    seed: Long,
    modifier: Modifier = Modifier,
    thumb: String? = null,
    titleSize: TextUnit = 6.sp,
) {
    val stripe = Cassette.stripe(seed)
    val body = Cassette.body(seed)
    BoxWithConstraints(modifier.aspectRatio(CassetteCase.ASPECT)) {
        val w = maxWidth
        val h = maxHeight
        val hinge = w * CassetteCase.HINGE
        val cardX = hinge + w * 0.035f
        val cardY = h * 0.025f
        val cardW = w - cardX - w * 0.035f
        val cardH = h - cardY * 2
        val band = cardH * 0.2f
        // 케이스 바닥 (진한 플라스틱)
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(Color(0xFF1C1D20), cornerRadius = CornerRadius(size.width * 0.03f))
        }
        // J카드: 그림 부분
        Box(Modifier.offset(cardX, cardY).size(cardW, cardH - band)) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.verticalGradient(listOf(stripe, body)))
            }
            if (thumb != null) {
                AsyncImage(
                    model = java.io.File(thumb), contentDescription = title, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // 썸네일이 없으면 작은 카세트 그림
                CassetteArt("", seed, Modifier.align(Alignment.Center).fillMaxSize(0.8f))
            }
        }
        // J카드: 아래 제목 띠
        Box(
            Modifier.offset(cardX, cardY + cardH - band).size(cardW, band),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color(0xFFF4EFE3))
                drawRect(stripe, size = Size(size.width, size.height * 0.12f))
            }
            Text(
                title, color = Color(0xFF2B2622), fontSize = titleSize, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = titleSize * 1.1f,
                modifier = Modifier.padding(horizontal = w * 0.04f),
            )
        }
        // 경첩, 테두리, 플라스틱 반사
        Canvas(Modifier.fillMaxSize()) {
            val sw = size.width
            val sh = size.height
            val hw = sw * CassetteCase.HINGE
            drawRect(Brush.horizontalGradient(listOf(Color(0xFF3A3C41), Color(0xFF15161A))), size = Size(hw, sh))
            for (k in 1..7) {
                val y = sh * k / 8f
                drawLine(Color.White.copy(alpha = 0.18f), Offset(hw * 0.2f, y), Offset(hw * 0.8f, y), strokeWidth = sh * 0.004f)
            }
            drawLine(Color.White.copy(alpha = 0.35f), Offset(hw, 0f), Offset(hw, sh), strokeWidth = sw * 0.008f)
            // 사선 광택
            drawRect(
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.22f), 0.28f to Color.White.copy(alpha = 0.04f),
                    0.42f to Color.Transparent, 0.62f to Color.White.copy(alpha = 0.10f), 0.7f to Color.Transparent,
                    start = Offset(0f, 0f), end = Offset(sw, sh),
                ),
            )
            drawRoundRect(
                Color.White.copy(alpha = 0.55f), cornerRadius = CornerRadius(sw * 0.03f),
                style = Stroke(width = sw * 0.012f),
            )
        }
    }
}
