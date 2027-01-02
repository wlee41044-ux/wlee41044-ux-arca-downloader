package io.github.arcadownloader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 위 서랍에 놓이는 작업 카드 한 장 */
internal data class JobCard(val key: String, val title: String, val icon: ImageVector, val color: Color, val badge: String? = null, val progress: Float? = null)

/** 위쪽 서랍: 작업 카드를 옆으로 넘기며 고름. 아래 손잡이(⌄)로 접고 펼침 */
@Composable
internal fun JobDrawer(cards: List<JobCard>, selected: String?, open: Boolean, onToggle: () -> Unit, onPick: (String) -> Unit, scroll: ScrollState = rememberScrollState()) {
    val dark = MaterialTheme.colorScheme.surface == Game.dark.surface
    val wood = woodColor()
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "손잡이")
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth().woodPlank(wood)) {
            AnimatedVisibility(open, enter = expandVertically(), exit = shrinkVertically()) {
                Column(Modifier.padding(top = 6.dp)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (c in cards) OptionCard(c.title, c.icon, c.color, c.key == selected, { onPick(c.key) }, c.badge, c.progress)
                    }
                    CardScrollBar(scroll, lerp(wood, Color.Black, 0.28f), Modifier.padding(horizontal = 34.dp, vertical = 9.dp).fillMaxWidth().height(10.dp))
                }
            }
            if (!open) Box(Modifier.height(8.dp))
        }
        Box(
            Modifier.offset(y = (-3).dp).width(92.dp).height(30.dp).cardPlate(wood, 11.dp, 3.dp)
                .clickable(onClickLabel = if (open) "작업 카드 접기" else "작업 카드 펼치기", role = Role.Button, onClick = onToggle)
                .semantics { contentDescription = if (open) "작업 카드 접기" else "작업 카드 펼치기" },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(22.dp).rotate(turn)) {
                val p = Path().apply { moveTo(size.width * 0.16f, size.height * 0.34f); lineTo(size.width * 0.5f, size.height * 0.68f); lineTo(size.width * 0.84f, size.height * 0.34f) }
                drawPath(p, if (dark) Color(0xFFFFF3D6) else Game.ink, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
internal fun woodColor() = Game.wood(MaterialTheme.colorScheme.surface == Game.dark.surface)

/** 나무 판자: 결 몇 줄 + 아래 굵은 선 */
private fun Modifier.woodPlank(wood: Color) = drawBehind {
    drawRect(wood)
    val grain = lerp(wood, Color.Black, 0.10f)
    for (i in 0..5) {
        val y = size.height * (0.08f + i * 0.17f)
        val p = Path().apply { moveTo(0f, y); cubicTo(size.width * 0.3f, y + (if (i % 2 == 0) 7 else -5).dp.toPx(), size.width * 0.6f, y - (if (i % 3 == 0) 6 else -4).dp.toPx(), size.width, y + 2.dp.toPx()) }
        drawPath(p, grain, style = Stroke(1.5.dp.toPx()))
    }
    val line = 2.5.dp.toPx()
    drawRect(Color.Black.copy(alpha = 0.18f), Offset(0f, size.height), Size(size.width, 5.dp.toPx()))
    drawRect(Game.ink, Offset(0f, size.height - line), Size(size.width, line))
}

/** 아래 탭이 놓이는 선반 */
@Composable
internal fun Modifier.woodPlankTop(): Modifier {
    val wood = woodColor()
    return drawBehind {
        drawRect(wood)
        for (i in 1..3) drawLine(lerp(wood, Color.Black, 0.10f), Offset(0f, size.height * i * 0.27f), Offset(size.width, size.height * i * 0.27f + 3.dp.toPx()), 1.5.dp.toPx())
        drawRect(Game.ink, size = Size(size.width, 2.5.dp.toPx()))
    }
}

@Composable
private fun CardScrollBar(scroll: ScrollState, groove: Color, modifier: Modifier) {
    Canvas(modifier) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(groove, size = size, cornerRadius = r)
        val max = scroll.maxValue
        if (max <= 0 || max == Int.MAX_VALUE) return@Canvas
        val view = size.width + 68.dp.toPx()
        val pad = 2.dp.toPx()
        val thumb = ((size.width - pad * 2) * view / (view + max)).coerceAtLeast(28.dp.toPx())
        val x = pad + (size.width - pad * 2 - thumb) * scroll.value / max
        drawRoundRect(Color(0xFFFFF3D6), Offset(x, pad), Size(thumb, size.height - pad * 2), r)
    }
}

/** 지금 몇 시쯤인지 (창밖 풍경) */
internal enum class Sky { MORNING, DAY, EVENING, NIGHT;
    companion object { fun at(hour: Int) = when (hour) { in 5..9 -> MORNING; in 10..16 -> DAY; in 17..19 -> EVENING; else -> NIGHT } }
}

/** 아무 작업도 안 골랐을 때의 탁자: 큰 그림 카드 + 왼쪽 아래 겹친 작은 카드(지금 하는 일) */
@Composable
internal fun MoodTable(sky: Sky, busy: Boolean, caption: String, statusTitle: String, status: String, progress: Float?, onStatus: (() -> Unit)?, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // 안내 카드가 자리를 다 쓰면 그림은 뺌
        if (maxHeight < 170.dp) return@BoxWithConstraints
        val w = minOf(maxWidth * 0.80f, maxHeight * 0.72f, 380.dp)
        Box(Modifier.width(w * 1.16f).height(w * 1.14f)) {
            // 밑에 깔린 카드 뒷면
            Box(Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = 2.dp).size(w * 0.86f, w * 0.84f).rotate(6f).cardPlate(Game.teal, 18.dp, 4.dp))
            Column(Modifier.align(Alignment.TopEnd).padding(top = w * 0.04f).size(w, w * 0.92f).rotate(1.5f).cardPlate(MaterialTheme.colorScheme.surface, 18.dp, 6.dp)) {
                Box(Modifier.fillMaxWidth().height(34.dp).background(Game.yellow), contentAlignment = Alignment.Center) {
                    Text(caption, color = Game.ink, style = MaterialTheme.typography.titleMedium, fontSize = cardText(18f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.fillMaxWidth().height(2.5.dp).background(Game.ink))
                DeskScene(sky, busy, Modifier.fillMaxSize())
            }
            StatusCard(
                statusTitle, status, progress, busy, onStatus,
                Modifier.align(Alignment.BottomStart).size(w * 0.44f, w * 0.52f).rotate(-5f),
            )
        }
    }
}

@Composable
private fun StatusCard(title: String, status: String, progress: Float?, busy: Boolean, onClick: (() -> Unit)?, modifier: Modifier) {
    val color = if (busy) Game.orange else Game.green
    Column(
        modifier.cardPlate(MaterialTheme.colorScheme.surface, 14.dp, 5.dp).then(if (onClick != null) Modifier.clickable(onClickLabel = "보기", onClick = onClick) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().background(color).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text(title, color = Game.ink, style = MaterialTheme.typography.titleSmall, fontSize = cardText(15f), lineHeight = cardText(18f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().height(2.5.dp).background(Game.ink))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(if (busy) GameIcons.Spark else GameIcons.Cup, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f, fill = false).size(34.dp))
            Text(status, style = MaterialTheme.typography.bodySmall, fontSize = cardText(12f), lineHeight = cardText(15f), maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
        if (progress != null) CardProgress(progress, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 9.dp).fillMaxWidth())
    }
}

/** 창가 책상 그림: 창밖은 시간에 따라 바뀌고, 고양이는 일이 있으면 깨어 있고 없으면 잠 */
@Composable
private fun DeskScene(sky: Sky, busy: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "책상")
    val breath by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1900), RepeatMode.Reverse), label = "숨")
    val steam by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3200)), label = "김")
    Canvas(modifier) { desk(sky, busy, breath, steam) }
}

/** 300×232 칸에 그린 그림을 카드에 꽉 차게 */
private fun DrawScope.desk(sky: Sky, busy: Boolean, breath: Float, steam: Float) {
    val k = maxOf(size.width / 300f, size.height / 232f)
    val ink = Game.ink
    val line = Stroke(3f, join = StrokeJoin.Round, cap = StrokeCap.Round)
    clipRect { translate((size.width - 300 * k) / 2, size.height - 232 * k) { scale(k, k, Offset.Zero) {
        fun box(c: Color, x: Float, y: Float, w: Float, h: Float, r: Float = 4f) {
            drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r)); drawRoundRect(ink, Offset(x, y), Size(w, h), CornerRadius(r), style = line)
        }
        fun shape(c: Color, p: Path) { drawPath(p, c); drawPath(p, ink, style = line) }
        val night = sky == Sky.NIGHT
        // 벽
        drawRect(if (night) Color(0xFF6D6A93) else Color(0xFFF3D9B1), Offset(-60f, -200f), Size(420f, 440f))
        for (x in -50..350 step 26) drawRect(Color.White.copy(alpha = if (night) 0.05f else 0.20f), Offset(x.toFloat(), -200f), Size(10f, 440f))
        // 창
        val (top, low) = when (sky) {
            Sky.MORNING -> Color(0xFFFFD9B0) to Color(0xFFBFE3EE)
            Sky.DAY -> Color(0xFF9AD4F0) to Color(0xFFD5F0F5)
            Sky.EVENING -> Color(0xFFF0926B) to Color(0xFFFBCF7E)
            Sky.NIGHT -> Color(0xFF2B3160) to Color(0xFF4C5590)
        }
        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(top, low), 26f, 128f), Offset(92f, 26f), Size(150f, 104f))
        when (sky) {
            Sky.NIGHT -> {
                drawCircle(Color(0xFFFFF2C4), 12f, Offset(206f, 52f)); drawCircle(Color(0xFF343B6E), 11f, Offset(200f, 48f))
                for ((x, y) in listOf(112f to 44f, 134f to 62f, 156f to 40f, 178f to 72f, 222f to 84f, 118f to 82f)) drawCircle(Color(0xFFFFF2C4), 1.8f, Offset(x, y))
            }
            Sky.EVENING -> drawCircle(Color(0xFFFFE9A8), 17f, Offset(196f, 98f))
            else -> {
                drawCircle(Color(0xFFFFE07A), 13f, Offset(if (sky == Sky.DAY) 210f else 122f, if (sky == Sky.DAY) 50f else 84f))
                for ((x, y) in listOf(122f to 52f, 186f to 74f)) { drawCircle(Color.White, 8f, Offset(x, y)); drawCircle(Color.White, 10f, Offset(x + 11, y - 3)); drawCircle(Color.White, 7f, Offset(x + 22, y + 1)) }
            }
        }
        val hill = if (night) Color(0xFF3B5650) else Color(0xFF8CC084)
        clipRect(92f, 26f, 242f, 130f) {
            drawOval(lerp(hill, Color.Black, 0.10f), Offset(150f, 100f), Size(140f, 70f)); drawOval(hill, Offset(60f, 106f), Size(150f, 70f))
        }
        val frame = Color(0xFFB9814C)
        drawLine(ink, Offset(167f, 28f), Offset(167f, 128f), 9f); drawLine(frame, Offset(167f, 28f), Offset(167f, 128f), 4f)
        drawRoundRect(ink, Offset(89f, 23f), Size(156f, 110f), CornerRadius(5f), style = Stroke(11f)); drawRoundRect(frame, Offset(89f, 23f), Size(156f, 110f), CornerRadius(5f), style = Stroke(5.5f))
        // 커튼
        for (left in listOf(true, false)) shape(Color(0xFFE58A7B), Path().apply {
            val x = if (left) 74f else 260f; val d = if (left) 1f else -1f
            moveTo(x, 12f); lineTo(x + 36 * d, 12f); cubicTo(x + 38 * d, 50f, x + 26 * d, 72f, x + 12 * d, 84f); cubicTo(x + 22 * d, 104f, x + 20 * d, 122f, x + 18 * d, 140f); lineTo(x, 140f); close()
        })
        drawLine(ink, Offset(62f, 11f), Offset(272f, 11f), 8f, StrokeCap.Round); drawLine(Color(0xFFB9814C), Offset(63f, 11f), Offset(271f, 11f), 3.5f, StrokeCap.Round)
        // 책상
        drawRect(Color(0xFFC58B54), Offset(-60f, 172f), Size(420f, 90f)); drawRect(Color(0xFFDDA56C), Offset(-60f, 172f), Size(420f, 12f))
        drawLine(ink, Offset(-60f, 172f), Offset(360f, 172f), 3f); drawLine(Color(0xFF9C693A), Offset(-60f, 206f), Offset(360f, 209f), 1.6f); drawLine(Color(0xFF9C693A), Offset(60f, 196f), Offset(230f, 197f), 1.6f)
        // 스탠드 (저녁·밤이나 일할 때 켜짐)
        val lit = busy || night || sky == Sky.EVENING
        if (lit) drawPath(Path().apply { moveTo(28f, 104f); lineTo(70f, 104f); lineTo(104f, 190f); lineTo(0f, 190f); close() }, Color(0xFFFFF0A8).copy(alpha = 0.42f))
        drawLine(ink, Offset(49f, 180f), Offset(49f, 96f), 8f, StrokeCap.Round); drawLine(Color(0xFF7CC4BC), Offset(49f, 180f), Offset(49f, 96f), 3f, StrokeCap.Round)
        drawOval(Color(0xFF7CC4BC), Offset(32f, 174f), Size(34f, 12f)); drawOval(ink, Offset(32f, 174f), Size(34f, 12f), style = line)
        shape(if (lit) Color(0xFFFFE07A) else Color(0xFFF2C85B), Path().apply { moveTo(38f, 74f); lineTo(60f, 74f); lineTo(74f, 104f); lineTo(24f, 104f); close() })
        // 쌓인 책
        box(Color(0xFF86B6DE), 206f, 176f, 74f, 16f); box(Color(0xFFE8A0BC), 212f, 160f, 64f, 16f); box(Color(0xFF8CC084), 208f, 145f, 60f, 15f)
        for ((x, y, h) in listOf(Triple(218f, 176f, 16f), Triple(223f, 160f, 16f), Triple(219f, 145f, 15f))) drawLine(ink, Offset(x, y), Offset(x, y + h), 2.4f)
        // 화분
        shape(Color(0xFF6DAA66), Path().apply { moveTo(240f, 130f); cubicTo(222f, 126f, 216f, 110f, 220f, 102f); cubicTo(234f, 104f, 241f, 116f, 240f, 130f); close() })
        shape(Color(0xFF8CC084), Path().apply { moveTo(240f, 130f); cubicTo(258f, 126f, 264f, 112f, 260f, 100f); cubicTo(246f, 104f, 238f, 116f, 240f, 130f); close() })
        shape(Color(0xFFE08D5B), Path().apply { moveTo(226f, 127f); lineTo(254f, 127f); lineTo(250f, 145f); lineTo(230f, 145f); close() })
        // 고양이
        val up = breath * 2.2f
        val fur = Color(0xFFF6EAD7); val patch = Color(0xFFEFAA68)
        shape(patch, Path().apply { moveTo(184f, 190f); cubicTo(206f, 196f, 208f, 176f, 196f, 174f); cubicTo(202f, 180f, 196f, 186f, 184f, 180f); close() })
        shape(fur, Path().apply { moveTo(104f, 194f); cubicTo(98f, 160f - up, 128f, 150f - up, 152f, 152f - up); cubicTo(184f, 154f - up, 196f, 176f, 190f, 194f); close() })
        drawPath(Path().apply { moveTo(150f, 153f - up); cubicTo(170f, 152f - up, 180f, 160f - up, 184f, 168f - up); cubicTo(170f, 174f, 154f, 168f, 150f, 153f - up); close() }, patch)
        val hy = (if (busy) 0f else 12f) + up * 0.5f
        shape(patch, Path().apply { moveTo(96f, 152f + hy); lineTo(94f, 128f + hy); lineTo(112f, 138f + hy); close() })
        shape(fur, Path().apply { moveTo(140f, 152f + hy); lineTo(143f, 128f + hy); lineTo(125f, 138f + hy); close() })
        drawOval(fur, Offset(92f, 134f + hy), Size(54f, 42f)); drawOval(ink, Offset(92f, 134f + hy), Size(54f, 42f), style = line)
        clipRect(92f, 130f + hy, 117f, 150f + hy) { drawOval(patch, Offset(93.5f, 135.5f + hy), Size(51f, 39f)) }
        if (busy) { drawCircle(ink, 3.4f, Offset(109f, 154f + hy)); drawCircle(ink, 3.4f, Offset(130f, 154f + hy)); drawCircle(Color.White, 1.2f, Offset(110.2f, 152.8f + hy)); drawCircle(Color.White, 1.2f, Offset(131.2f, 152.8f + hy)) }
        else for (x in listOf(109f, 130f)) drawArc(ink, 20f, 140f, false, Offset(x - 5, 149f + hy), Size(10f, 8f), style = Stroke(2.6f, cap = StrokeCap.Round))
        drawCircle(Color(0xFFE58A7B), 2.4f, Offset(119.5f, 160f + hy))
        drawArc(ink, 10f, 150f, false, Offset(112f, 158f + hy), Size(7.5f, 7f), style = Stroke(2f, cap = StrokeCap.Round)); drawArc(ink, 20f, 150f, false, Offset(119.5f, 158f + hy), Size(7.5f, 7f), style = Stroke(2f, cap = StrokeCap.Round))
        for (x in listOf(101f, 138f)) drawCircle(Color(0xFFE8A0BC).copy(alpha = 0.7f), 3.6f, Offset(x, 161f + hy))
        for (x in listOf(112f, 128f)) { drawOval(fur, Offset(x - 8, 185f), Size(17f, 11f)); drawOval(ink, Offset(x - 8, 185f), Size(17f, 11f), style = line) }
        // 머그잔 + 김
        box(Color(0xFF86B6DE), 162f, 196f, 24f, 24f, 5f); drawArc(ink, -90f, 180f, false, Offset(180f, 201f), Size(13f, 13f), style = line)
        for (i in 0..1) {
            val s = (steam + i * 0.5f) % 1f
            drawPath(Path().apply { val x = 169f + i * 9; val y = 192f - s * 14; moveTo(x, y); cubicTo(x - 4, y - 4, x + 4, y - 8, x, y - 12) }, Color.White.copy(alpha = 0.85f * (1 - s)), style = Stroke(2.6f, cap = StrokeCap.Round))
        }
        if (!busy) for (i in 0..1) {
            val s = (steam + i * 0.5f) % 1f
            val x = 150f + s * 12 + i * 4; val y = 140f - s * 26; val z = 5f + i * 2
            drawPath(Path().apply { moveTo(x, y); lineTo(x + z, y); lineTo(x, y + z); lineTo(x + z, y + z) }, ink.copy(alpha = 1 - s), style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    } } }
}
