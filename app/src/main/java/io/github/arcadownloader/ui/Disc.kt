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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlin.math.abs

/**
 * 영상 글 = 디스크 케이스 (서재에 세워 둠). 열면 왼쪽은 표지 안쪽(첫 영상 썸네일 + 제목),
 * 오른쪽은 영상마다 디스크 한 장씩 (한 면에 6장).
 */
object Disc {
    /** 케이스 앞면 (DVD 케이스 135×190mm) */
    const val CASE_ASPECT = 135f / 190f
    /** 왼쪽 등 부분 폭 */
    const val SPINE = 0.06f
    /** 한 면에 꽂는 디스크 수 (2열 × 3줄) */
    const val PER_PAGE = 6

    private val PRINTS = listOf(
        Color(0xFF2F5C88), Color(0xFFB43C3C), Color(0xFF3B8C7A), Color(0xFFD9A62E), Color(0xFF5E6AD2), Color(0xFF2A2A2D),
    )
    fun print(seed: Long) = PRINTS[abs(seed.toInt()) % PRINTS.size]
}

/** 디스크가 도는 각도 (spinning=false 면 멈춤) */
@Composable
fun rememberDiscSpin(spinning: Boolean): State<Float> {
    if (!spinning) return remember { mutableFloatStateOf(0f) }
    val t = rememberInfiniteTransition(label = "disc")
    return t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "spin")
}

/**
 * 디스크 한 장 (정사각형). 윗면에 영상 썸네일이 인쇄돼 있고(없으면 색 + 번호),
 * 가운데 구멍, 바깥 은색 테두리. [spin] 각도로 돎.
 */
@Composable
fun DiscArt(
    thumb: String?,
    seed: Long,
    modifier: Modifier = Modifier,
    label: String? = null,
    spin: Float = 0f,
) {
    BoxWithConstraints(modifier.aspectRatio(1f).graphicsLayer { rotationZ = spin }, contentAlignment = Alignment.Center) {
        val d = maxWidth
        // 은색 면 (무지개 반사)
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(
                Brush.sweepGradient(
                    listOf(
                        Color(0xFFD9DDE2), Color(0xFFF6F7F9), Color(0xFFB9D3E8), Color(0xFFE8D6F0),
                        Color(0xFFD9DDE2), Color(0xFFF6F7F9), Color(0xFFE9E3C8), Color(0xFFD9DDE2),
                    ),
                ),
                radius = r,
            )
            drawCircle(Color.Black.copy(alpha = 0.25f), radius = r, style = Stroke(width = r * 0.02f))
        }
        // 인쇄면
        Box(Modifier.size(d * 0.9f).clip(CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) { drawRect(Brush.linearGradient(listOf(Disc.print(seed), Disc.print(seed + 2)))) }
            if (thumb != null) {
                AsyncImage(model = java.io.File(thumb), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else if (label != null) {
                Text(
                    label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (d.value * 0.16f).sp,
                    modifier = Modifier.offset(y = d * 0.22f),
                )
            }
        }
        // 가운데 투명 고리 + 구멍, 반사
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            val c = center
            drawCircle(Color(0xFFE4E7EA), radius = r * 0.26f, center = c)
            drawCircle(Color(0xFFBFC5CB), radius = r * 0.26f, center = c, style = Stroke(width = r * 0.012f))
            drawCircle(Color(0xFFF5F6F7), radius = r * 0.18f, center = c)
            drawCircle(Color(0xFF6B6F73).copy(alpha = 0.5f), radius = r * 0.08f, center = c)
            drawCircle(Color(0xFF1C1D20), radius = r * 0.075f, center = c)
            drawCircle(
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.28f), 0.35f to Color.Transparent, 0.65f to Color.Transparent, 1f to Color.White.copy(alpha = 0.14f),
                    start = Offset(0f, 0f), end = Offset(size.width, size.height),
                ),
                radius = r,
            )
        }
    }
}

/**
 * 닫힌 디스크 케이스 앞면. 투명 비닐 밑에 표지(첫 영상 썸네일, 없으면 색 + 디스크 그림),
 * 아래 띠에 제목, 왼쪽에 등, 위에 비닐 반사.
 */
@Composable
fun DiscCaseArt(
    title: String,
    seed: Long,
    modifier: Modifier = Modifier,
    thumb: String? = null,
    titleSize: TextUnit = 6.sp,
) {
    val print = Disc.print(seed)
    BoxWithConstraints(modifier.aspectRatio(Disc.CASE_ASPECT)) {
        val w = maxWidth
        val h = maxHeight
        val spine = w * Disc.SPINE
        val cardX = spine + w * 0.03f
        val cardY = h * 0.02f
        val cardW = w - cardX - w * 0.03f
        val cardH = h - cardY * 2
        val band = cardH * 0.17f
        Canvas(Modifier.fillMaxSize()) { drawRoundRect(Color(0xFF151619), cornerRadius = CornerRadius(size.width * 0.03f)) }
        // 표지 그림
        Box(Modifier.offset(cardX, cardY).size(cardW, cardH - band)) {
            Canvas(Modifier.fillMaxSize()) { drawRect(Brush.verticalGradient(listOf(print, Color(0xFF15161A)))) }
            if (thumb != null) {
                AsyncImage(model = java.io.File(thumb), contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                DiscArt(null, seed, Modifier.align(Alignment.Center).padding(w * 0.1f))
            }
        }
        // 제목 띠
        Box(Modifier.offset(cardX, cardY + cardH - band).size(cardW, band), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color(0xFF15161A))
                drawRect(print, size = Size(size.width, size.height * 0.1f))
            }
            Text(
                title, color = Color.White, fontSize = titleSize, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = titleSize * 1.1f,
                modifier = Modifier.padding(horizontal = w * 0.04f),
            )
        }
        // 등, 비닐 반사, 테두리
        Canvas(Modifier.fillMaxSize()) {
            val sw = size.width
            val sh = size.height
            val sp = sw * Disc.SPINE
            drawRect(Brush.horizontalGradient(listOf(Color(0xFF2E3035), Color(0xFF101114))), size = Size(sp, sh))
            drawLine(Color.White.copy(alpha = 0.3f), Offset(sp, 0f), Offset(sp, sh), strokeWidth = sw * 0.006f)
            drawRect(
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.2f), 0.3f to Color.White.copy(alpha = 0.03f),
                    0.45f to Color.Transparent, 0.62f to Color.White.copy(alpha = 0.08f), 0.7f to Color.Transparent,
                    start = Offset(0f, 0f), end = Offset(sw, sh),
                ),
            )
            drawRoundRect(Color.White.copy(alpha = 0.35f), cornerRadius = CornerRadius(sw * 0.03f), style = Stroke(width = sw * 0.01f))
        }
    }
}
